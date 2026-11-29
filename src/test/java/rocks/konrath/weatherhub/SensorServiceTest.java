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
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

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

	private final MutableClock clock = new MutableClock();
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
