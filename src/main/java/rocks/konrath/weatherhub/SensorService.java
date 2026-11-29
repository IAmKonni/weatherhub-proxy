package rocks.konrath.weatherhub;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.eclipse.microprofile.faulttolerance.exceptions.FaultToleranceException;
import org.jboss.logging.Logger;

import io.micrometer.core.instrument.MeterRegistry;

/**
 * Reads sensors through a small in-memory cache.
 * <p>
 * <b>Data sources:</b> The list of sensors and their labels only come from the portal, which is therefore
 * asked at most every {@code weatherhub.directory.ttl}. The current values are taken from the official REST
 * API first ({@code weatherhub.api.enabled}); for sensors the API delivers nothing for, and if the API fails,
 * the values of the portal are used (refreshed if older than {@code weatherhub.cache.ttl}).
 * <p>
 * The sensors only transmit every few minutes, so results are cached per phone id (and sensor id and
 * period for the history) for {@code weatherhub.cache.ttl}. If the portal fails, the last good result
 * is served as long as it is younger than {@code weatherhub.cache.stale-max-age}.
 * <p>
 * The {@code load…} methods report the age of the data and throw if the portal is unavailable and no
 * usable cached result exists (used by API v2). The {@code get…} methods keep the v1 behaviour and
 * return an empty result instead.
 * <p>
 * Metrics: {@code weatherhub_cache_requests_total{cache,result=hit|miss|stale|error}} and
 * {@code weatherhub_sensor_values_total{source=api|portal}}.
 */
@ApplicationScoped
public class SensorService {

	private static final Logger LOG = Logger.getLogger(SensorService.class);

	/** Upper bound of cached keys, protects against requests with many random ids. */
	static final int MAX_ENTRIES = 1000;

	static final String CACHE_OVERVIEW = "overview";
	static final String CACHE_HISTORY = "history";
	static final String CACHE_PORTAL = "portal";

	/**
	 * A result together with the time it was fetched from the portal.
	 *
	 * @param stale {@code true} if the portal is currently unavailable and an older result is served
	 */
	public record Result<T>(T value, Instant fetchedAt, boolean stale) {
	}

	@Inject
	WeatherhubClient client;

	@Inject
	SensorParser parser;

	@Inject
	MobileAlertsApiClient apiClient;

	@Inject
	MeterRegistry registry;

	@ConfigProperty(name = "weatherhub.api.enabled", defaultValue = "true")
	boolean apiEnabled;

	@ConfigProperty(name = "weatherhub.directory.ttl", defaultValue = "PT1H")
	Duration directoryTtl;

	@ConfigProperty(name = "weatherhub.zone", defaultValue = "Europe/Berlin")
	String zone;

	@ConfigProperty(name = "weatherhub.cache.ttl", defaultValue = "PT60S")
	Duration ttl;

	@ConfigProperty(name = "weatherhub.cache.stale-max-age", defaultValue = "PT1H")
	Duration staleMaxAge;

	Clock clock = Clock.systemUTC();

	private final Map<String, Result<Set<Sensor>>> overviewCache = new ConcurrentHashMap<>();
	private final Map<String, Result<SensorHistory>> historyCache = new ConcurrentHashMap<>();
	/** Parsed portal overview per phone id: sensor list, labels and fallback values. */
	private final Map<String, Result<Set<Sensor>>> portalCache = new ConcurrentHashMap<>();

	/**
	 * All sensors of the given phone id.
	 *
	 * @throws WeatherhubException    if the portal fails and no usable cached result exists
	 * @throws FaultToleranceException if the circuit breaker is open and no usable cached result exists
	 */
	public Result<Set<Sensor>> loadSensors(String phoneId) {
		if (!apiEnabled) {
			return cached(CACHE_OVERVIEW, overviewCache, phoneId, () -> fetchPortal(phoneId));
		}
		Instant now = clock.instant();
		Result<Set<Sensor>> entry = overviewCache.get(phoneId);
		if (entry != null && isYoungerThan(entry, ttl, now)) {
			count(CACHE_OVERVIEW, "hit");
			return entry;
		}
		try {
			Result<Set<Sensor>> result = combine(phoneId, now);
			if (!result.stale()) {
				put(overviewCache, phoneId, result, now);
			}
			count(CACHE_OVERVIEW, result.stale() ? "stale" : "miss");
			return result;
		} catch (WeatherhubException | FaultToleranceException e) {
			count(CACHE_OVERVIEW, "error");
			throw e;
		}
	}

	/** State of the portal data for one request. */
	private record PortalState(Result<Set<Sensor>> data, RuntimeException failure) {
	}

	/** Sensors of the portal list with values from the REST API where possible, otherwise from the portal. */
	private record Combined(Set<Sensor> sensors, int fromApi, int fromPortal, boolean needsPortalValues) {
	}

	private Result<Set<Sensor>> combine(String phoneId, Instant now) {
		PortalState portal = portalDirectory(phoneId, now);

		Map<String, ApiResponse.Device> measurements = Map.of();
		Set<String> ids = new LinkedHashSet<>();
		portal.data().value().forEach(sensor -> ids.add(sensor.getId().toUpperCase(Locale.ROOT)));
		if (!ids.isEmpty()) {
			try {
				measurements = apiClient.fetchLastMeasurements(ids);
			} catch (WeatherhubException | FaultToleranceException e) {
				LOG.warnf("REST API unavailable (%s), using the portal values", e.getMessage());
			}
		}

		Combined combined = merge(portal.data().value(), measurements);
		if (combined.needsPortalValues() && !isYoungerThan(portal.data(), ttl, now)) {
			// Portal values are needed but older than the TTL: refresh them (unless that just failed).
			RuntimeException failure = portal.failure();
			if (failure == null) {
				try {
					portal = new PortalState(refreshPortal(phoneId, now), null);
					combined = merge(portal.data().value(), measurements);
				} catch (WeatherhubException | FaultToleranceException e) {
					failure = e;
				}
			}
			if (failure != null) {
				if (combined.fromApi() == 0 && !isYoungerThan(portal.data(), staleMaxAge, now)) {
					throw failure;
				}
				LOG.warnf("Portal unavailable (%s), serving portal values of %s from %s", failure.getMessage(), phoneId,
						portal.data().fetchedAt());
				countSources(combined);
				return new Result<>(combined.sensors(), portal.data().fetchedAt(), true);
			}
		}
		countSources(combined);
		return new Result<>(combined.sensors(), combined.needsPortalValues() ? portal.data().fetchedAt() : now, false);
	}

	/** Portal data no older than {@code directoryTtl}; an older one if the portal fails. */
	private PortalState portalDirectory(String phoneId, Instant now) {
		Result<Set<Sensor>> entry = portalCache.get(phoneId);
		if (entry != null && isYoungerThan(entry, directoryTtl, now)) {
			count(CACHE_PORTAL, "hit");
			return new PortalState(entry, null);
		}
		try {
			return new PortalState(refreshPortal(phoneId, now), null);
		} catch (WeatherhubException | FaultToleranceException e) {
			if (entry == null) {
				throw e;
			}
			LOG.warnf("Portal unavailable (%s), using the sensor list of %s from %s", e.getMessage(), phoneId,
					entry.fetchedAt());
			return new PortalState(entry, e);
		}
	}

	private Result<Set<Sensor>> refreshPortal(String phoneId, Instant now) {
		try {
			Result<Set<Sensor>> result = new Result<>(fetchPortal(phoneId), now, false);
			put(portalCache, phoneId, result, now);
			count(CACHE_PORTAL, "miss");
			return result;
		} catch (WeatherhubException | FaultToleranceException e) {
			count(CACHE_PORTAL, "error");
			throw e;
		}
	}

	private Set<Sensor> fetchPortal(String phoneId) {
		return Collections.unmodifiableSet(parser.parseAllSensorData(client.fetchOverviewPage(phoneId)));
	}

	private Combined merge(Set<Sensor> portalSensors, Map<String, ApiResponse.Device> measurements) {
		ZoneId zoneId = ZoneId.of(zone);
		Set<Sensor> result = new LinkedHashSet<>();
		int fromApi = 0;
		int fromPortal = 0;
		boolean needsPortalValues = false;
		for (Sensor sensor : portalSensors) {
			ApiResponse.Device device = measurements.get(sensor.getId().toUpperCase(Locale.ROOT));
			Optional<Sensor> fromRestApi = device == null ? Optional.empty()
					: ApiSensorMapper.toSensor(device, sensor.getLabel(), zoneId);
			if (fromRestApi.isPresent()) {
				if (fromRestApi.get() instanceof RainSensor rain) {
					// The REST API only knows the total; "rainfall" keeps the meaning of the portal value.
					rain.setRainfall(sensor instanceof RainSensor portalRain ? portalRain.getRainfall() : null);
					needsPortalValues = true;
				}
				result.add(fromRestApi.get());
				fromApi++;
			} else {
				result.add(sensor);
				fromPortal++;
				needsPortalValues = true;
			}
		}
		return new Combined(Collections.unmodifiableSet(result), fromApi, fromPortal, needsPortalValues);
	}

	private void countSources(Combined combined) {
		registry.counter("weatherhub.sensor.values", "source", Sensor.SOURCE_API).increment(combined.fromApi());
		registry.counter("weatherhub.sensor.values", "source", Sensor.SOURCE_PORTAL).increment(combined.fromPortal());
	}

	/**
	 * Measurement history of one sensor for the days {@code [from, toExclusive)} (portal time zone).
	 *
	 * @throws WeatherhubException    if the portal fails and no usable cached result exists
	 * @throws FaultToleranceException if the circuit breaker is open and no usable cached result exists
	 */
	public Result<SensorHistory> loadSensorHistory(String phoneId, String sensorId, LocalDate from, LocalDate toExclusive) {
		return cached(CACHE_HISTORY, historyCache, phoneId + "/" + sensorId + "/" + from + "/" + toExclusive,
				() -> parser.parseSensorHistoryData(client.fetchHistoryPage(phoneId, sensorId, from, toExclusive),
						new SensorHistory(sensorId)));
	}

	/** All sensors of the given phone id; empty if the portal is unavailable (API v1). */
	public Set<Sensor> getSensors(String phoneId) {
		try {
			return loadSensors(phoneId).value();
		} catch (WeatherhubException | FaultToleranceException e) {
			return Collections.unmodifiableSet(new LinkedHashSet<>());
		}
	}

	/** History of the last days; empty if the portal is unavailable (API v1). */
	public SensorHistory getSensorHistory(String phoneId, String sensorId) {
		try {
			return cached(CACHE_HISTORY, historyCache, phoneId + "/" + sensorId,
					() -> parser.parseSensorHistoryData(client.fetchHistoryPage(phoneId, sensorId),
							new SensorHistory(sensorId)))
					.value();
		} catch (WeatherhubException | FaultToleranceException e) {
			return new SensorHistory(sensorId);
		}
	}

	private <T> Result<T> cached(String cache, Map<String, Result<T>> entries, String key, Supplier<T> loader) {
		Instant now = clock.instant();
		Result<T> entry = entries.get(key);
		if (entry != null && isYoungerThan(entry, ttl, now)) {
			count(cache, "hit");
			return entry;
		}

		try {
			Result<T> result = new Result<>(loader.get(), now, false);
			put(entries, key, result, now);
			count(cache, "miss");
			return result;
		} catch (WeatherhubException | FaultToleranceException e) {
			if (entry != null && isYoungerThan(entry, staleMaxAge, now)) {
				LOG.warnf("Portal unavailable (%s), serving %s data of %s from %s", e.getMessage(), cache, key,
						entry.fetchedAt());
				count(cache, "stale");
				return new Result<>(entry.value(), entry.fetchedAt(), true);
			}
			LOG.warnf("Portal unavailable (%s), no cached %s data for %s", e.getMessage(), cache, key);
			count(cache, "error");
			throw e;
		}
	}

	private <T> void put(Map<String, Result<T>> entries, String key, Result<T> result, Instant now) {
		if (entries.size() >= MAX_ENTRIES && !entries.containsKey(key)) {
			entries.values().removeIf(e -> !isYoungerThan(e, staleMaxAge, now));
			if (entries.size() >= MAX_ENTRIES) {
				entries.clear();
			}
		}
		entries.put(key, result);
	}

	private static boolean isYoungerThan(Result<?> entry, Duration maxAge, Instant now) {
		return entry.fetchedAt().plus(maxAge).isAfter(now);
	}

	private void count(String cache, String result) {
		registry.counter("weatherhub.cache.requests", "cache", cache, "result", result).increment();
	}
}
