package rocks.konrath.weatherhub;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

class SensorServiceTest {

	/** Clock that tests can move forward. */
	static final class MutableClock extends Clock {
		Instant now = Instant.parse("2026-01-01T12:00:00Z");

		@Override
		public ZoneId getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(ZoneId zone) {
			return this;
		}

		@Override
		public Instant instant() {
			return now;
		}

		void advance(Duration duration) {
			now = now.plus(duration);
		}
	}

	/** Portal stub that counts calls and can be switched to failing. */
	static final class FakeClient extends WeatherhubClient {
		final AtomicInteger overviewCalls = new AtomicInteger();
		final AtomicInteger historyCalls = new AtomicInteger();
		RuntimeException failure;

		@Override
		public String fetchOverviewPage(String phoneId) {
			overviewCalls.incrementAndGet();
			if (failure != null) {
				throw failure;
			}
			return TestResources.read("overview.html");
		}

		@Override
		public String fetchHistoryPage(String phoneId, String sensorId) {
			historyCalls.incrementAndGet();
			if (failure != null) {
				throw failure;
			}
			return TestResources.read("history.html");
		}

		@Override
		public String fetchHistoryPage(String phoneId, String sensorId, LocalDate from, LocalDate toExclusive) {
			return fetchHistoryPage(phoneId, sensorId);
		}
	}

	/** REST API stub based on a real response; can be switched to failing. */
	static final class FakeApiClient extends MobileAlertsApiClient {
		final AtomicInteger calls = new AtomicInteger();
		RuntimeException failure;
		Collection<String> lastIds;

		@Override
		public Map<String, ApiResponse.Device> fetchLastMeasurements(Collection<String> deviceIds) {
			calls.incrementAndGet();
			lastIds = deviceIds;
			if (failure != null) {
				throw failure;
			}
			try {
				ApiResponse response = new ObjectMapper().readValue(TestResources.read("api-lastmeasurement.json"), ApiResponse.class);
				return response.devices().stream()
						.collect(Collectors.toMap(ApiResponse.Device::deviceid, Function.identity(), (a, b) -> a, LinkedHashMap::new));
			} catch (Exception e) {
				throw new IllegalStateException(e);
			}
		}
	}

	private final MutableClock clock = new MutableClock();
	private final FakeApiClient apiClient = new FakeApiClient();
	private final FakeClient client = new FakeClient();
	private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
	private SensorService service;

	@BeforeEach
	void setUp() {
		service = new SensorService();
		service.client = client;
		service.parser = new SensorParser(registry);
		service.registry = registry;
		service.ttl = Duration.ofSeconds(60);
		service.staleMaxAge = Duration.ofHours(1);
		service.clock = clock;
		service.apiClient = apiClient;
		service.apiEnabled = false;
		service.directoryTtl = Duration.ofHours(1);
		service.zone = "Europe/Berlin";
	}

	private Map<String, Sensor> byId(Collection<Sensor> sensors) {
		return sensors.stream().collect(Collectors.toMap(Sensor::getId, Function.identity()));
	}

	@Test
	void valuesComeFromRestApiWithLabelsFromPortal() {
		service.apiEnabled = true;
		SensorService.Result<java.util.Set<Sensor>> result = service.loadSensors("1");
		Map<String, Sensor> sensors = byId(result.value());

		assertEquals(4, sensors.size());
		assertEquals(1, client.overviewCalls.get());
		assertEquals(1, apiClient.calls.get());
		assertEquals(java.util.Set.of("0305E29CC32E", "0320B7FB6650", "085148DB8CA0", "115CCE323FAD"),
				new java.util.HashSet<>(apiClient.lastIds));

		ThermalSensor outside = (ThermalSensor) sensors.get("0305E29CC32E");
		assertEquals(Sensor.SOURCE_API, outside.getSource());
		assertEquals("Außen", outside.getLabel());
		assertEquals(-0.6f, outside.getTemperature());
		assertEquals(Boolean.FALSE, outside.getLowBattery());
		RainSensor rain = (RainSensor) sensors.get("085148DB8CA0");
		assertEquals(Sensor.SOURCE_API, rain.getSource());
		assertEquals(28.122f, rain.getRainTotal());
		assertEquals(0.5f, rain.getRainfall(), "rainfall keeps the meaning of the portal value");
		// The multi sensor has no measurement in the API: portal values
		ThermalMultiSensor multi = (ThermalMultiSensor) sensors.get("115CCE323FAD");
		assertEquals(Sensor.SOURCE_PORTAL, multi.getSource());
		assertEquals(22.8f, multi.getTemperature());

		assertFalse(result.stale());
		assertEquals(clock.instant(), result.fetchedAt());
		assertEquals(3, registry.get("weatherhub.sensor.values").tags("source", "api").counter().count());
		assertEquals(1, registry.get("weatherhub.sensor.values").tags("source", "portal").counter().count());
	}

	@Test
	void portalValuesAreRefreshedForSensorsWithoutApiValues() {
		service.apiEnabled = true;
		service.loadSensors("1");
		clock.advance(Duration.ofMinutes(2));
		service.loadSensors("1");
		assertEquals(2, apiClient.calls.get());
		// The multi sensor needs portal values older than the TTL: the portal is asked again
		assertEquals(2, client.overviewCalls.get());
	}

	@Test
	void sensorListIsRefreshedAfterDirectoryTtl() {
		service.apiEnabled = true;
		service.ttl = Duration.ofSeconds(60);
		service.loadSensors("1");
		clock.advance(Duration.ofSeconds(30));
		service.loadSensors("1");
		assertEquals(1, client.overviewCalls.get(), "cached");
		assertEquals(1, apiClient.calls.get(), "cached");
		clock.advance(Duration.ofHours(1));
		service.loadSensors("1");
		assertEquals(2, client.overviewCalls.get());
	}

	@Test
	void fallsBackToPortalWhenRestApiFails() {
		service.apiEnabled = true;
		apiClient.failure = new WeatherhubException("HTTP 429");
		Map<String, Sensor> sensors = byId(service.loadSensors("1").value());
		assertEquals(4, sensors.size());
		sensors.values().forEach(s -> assertEquals(Sensor.SOURCE_PORTAL, s.getSource(), s.getId()));
		assertEquals(-6.5f, ((ThermalSensor) sensors.get("0305E29CC32E")).getTemperature());
	}

	@Test
	void restApiKeepsWorkingWhilePortalIsDown() {
		service.apiEnabled = true;
		service.loadSensors("1");
		client.failure = new WeatherhubTransientException("portal down");
		clock.advance(Duration.ofHours(2));

		SensorService.Result<java.util.Set<Sensor>> result = service.loadSensors("1");
		Map<String, Sensor> sensors = byId(result.value());
		assertEquals(4, sensors.size());
		assertEquals(Sensor.SOURCE_API, sensors.get("0305E29CC32E").getSource());
		// The multi sensor only has (too old) portal values
		assertTrue(result.stale());
	}

	@Test
	void failsWhenNeitherSourceDeliversUsableData() {
		service.apiEnabled = true;
		service.loadSensors("1");
		client.failure = new WeatherhubTransientException("portal down");
		apiClient.failure = new WeatherhubTransientException("api down");
		clock.advance(Duration.ofHours(2));
		assertThrows(WeatherhubException.class, () -> service.loadSensors("1"));
	}

	@Test
	void failsWithoutSensorList() {
		service.apiEnabled = true;
		client.failure = new WeatherhubException("portal down");
		assertThrows(WeatherhubException.class, () -> service.loadSensors("1"));
		assertEquals(0, apiClient.calls.get());
	}

	@Test
	void doesNotCallRestApiWithoutSensors() {
		service.apiEnabled = true;
		service.client = new WeatherhubClient() {
			@Override
			public String fetchOverviewPage(String phoneId) {
				return "<html></html>";
			}
		};
		assertTrue(service.loadSensors("1").value().isEmpty());
		assertEquals(0, apiClient.calls.get());
	}

	private double cacheCount(String cache, String result) {
		var counter = registry.find("weatherhub.cache.requests").tags("cache", cache, "result", result).counter();
		return counter == null ? 0 : counter.count();
	}

	@Test
	void servesFromCacheWithinTtl() {
		assertEquals(4, service.getSensors("1").size());
		clock.advance(Duration.ofSeconds(59));
		assertEquals(4, service.getSensors("1").size());

		assertEquals(1, client.overviewCalls.get());
		assertEquals(1, cacheCount(SensorService.CACHE_OVERVIEW, "miss"));
		assertEquals(1, cacheCount(SensorService.CACHE_OVERVIEW, "hit"));
	}

	@Test
	void refetchesAfterTtl() {
		service.getSensors("1");
		clock.advance(Duration.ofSeconds(60));
		service.getSensors("1");
		assertEquals(2, client.overviewCalls.get());
	}

	@Test
	void cachesPerPhoneId() {
		service.getSensors("1");
		service.getSensors("2");
		assertEquals(2, client.overviewCalls.get());
	}

	@Test
	void servesStaleDataWhilePortalIsDown() {
		service.getSensors("1");
		client.failure = new WeatherhubTransientException("down");
		clock.advance(Duration.ofMinutes(30));

		assertEquals(4, service.getSensors("1").size());
		assertEquals(1, cacheCount(SensorService.CACHE_OVERVIEW, "stale"));
	}

	@Test
	void returnsEmptyResultWhenStaleDataIsTooOld() {
		service.getSensors("1");
		client.failure = new WeatherhubException("down");
		clock.advance(Duration.ofHours(1));

		assertTrue(service.getSensors("1").isEmpty());
		assertEquals(1, cacheCount(SensorService.CACHE_OVERVIEW, "error"));
	}

	@Test
	void returnsEmptyResultWithoutCachedData() {
		client.failure = new WeatherhubException("down");
		assertTrue(service.getSensors("1").isEmpty());

		SensorHistory history = service.getSensorHistory("1", "0305E29CC32E");
		assertEquals("0305E29CC32E", history.getId());
		assertTrue(history.getDataPointStreams().isEmpty());
	}

	@Test
	void cachesHistoryPerSensor() {
		assertEquals("Außen", service.getSensorHistory("1", "A").getLabel());
		service.getSensorHistory("1", "A");
		service.getSensorHistory("1", "B");
		assertEquals(2, client.historyCalls.get());
	}

	@Test
	void zeroTtlDisablesCaching() {
		service.ttl = Duration.ZERO;
		service.getSensors("1");
		service.getSensors("1");
		assertEquals(2, client.overviewCalls.get());
	}

	@Test
	void loadReportsFetchTimeAndStaleness() {
		Instant first = clock.instant();
		SensorService.Result<?> fresh = service.loadSensors("1");
		assertEquals(first, fresh.fetchedAt());
		assertFalse(fresh.stale());

		client.failure = new WeatherhubTransientException("down");
		clock.advance(Duration.ofMinutes(5));
		SensorService.Result<?> stale = service.loadSensors("1");
		assertEquals(first, stale.fetchedAt());
		assertTrue(stale.stale());
	}

	@Test
	void loadThrowsWithoutUsableCachedData() {
		client.failure = new WeatherhubException("down");
		assertThrows(WeatherhubException.class, () -> service.loadSensors("1"));
		LocalDate day = LocalDate.of(2022, 9, 23);
		assertThrows(WeatherhubException.class, () -> service.loadSensorHistory("1", "A", day, day.plusDays(1)));
	}

	@Test
	void cachesHistoryPerPeriod() {
		LocalDate day = LocalDate.of(2022, 9, 23);
		service.loadSensorHistory("1", "A", day, day.plusDays(1));
		service.loadSensorHistory("1", "A", day, day.plusDays(1));
		service.loadSensorHistory("1", "A", day.minusDays(1), day.plusDays(1));
		assertEquals(2, client.historyCalls.get());
	}

	@Test
	void limitsNumberOfCachedKeys() {
		for (int i = 0; i <= SensorService.MAX_ENTRIES; i++) {
			service.getSensors(String.valueOf(i));
		}
		// The cache was cleared when it was full, so the first key is fetched again.
		service.getSensors("0");
		assertEquals(SensorService.MAX_ENTRIES + 2, client.overviewCalls.get());
	}
}
