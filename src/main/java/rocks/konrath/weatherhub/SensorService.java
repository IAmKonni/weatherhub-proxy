package rocks.konrath.weatherhub;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Map;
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
 * The sensors only transmit every few minutes, so results are cached per phone id (and sensor id and
 * period for the history) for {@code weatherhub.cache.ttl}. If the portal fails, the last good result
 * is served as long as it is younger than {@code weatherhub.cache.stale-max-age}.
 * <p>
 * The {@code load…} methods report the age of the data and throw if the portal is unavailable and no
 * usable cached result exists (used by API v2). The {@code get…} methods keep the v1 behaviour and
 * return an empty result instead.
 * <p>
 * Metrics: {@code weatherhub_cache_requests_total{cache,result=hit|miss|stale|error}}.
 */
@ApplicationScoped
public class SensorService {

	private static final Logger LOG = Logger.getLogger(SensorService.class);

	/** Upper bound of cached keys, protects against requests with many random ids. */
	static final int MAX_ENTRIES = 1000;

	static final String CACHE_OVERVIEW = "overview";
	static final String CACHE_HISTORY = "history";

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
	MeterRegistry registry;

	@ConfigProperty(name = "weatherhub.cache.ttl", defaultValue = "PT60S")
	Duration ttl;

	@ConfigProperty(name = "weatherhub.cache.stale-max-age", defaultValue = "PT1H")
	Duration staleMaxAge;

	Clock clock = Clock.systemUTC();

	private final Map<String, Result<Set<Sensor>>> overviewCache = new ConcurrentHashMap<>();
	private final Map<String, Result<SensorHistory>> historyCache = new ConcurrentHashMap<>();

	/**
	 * All sensors of the given phone id.
	 *
	 * @throws WeatherhubException    if the portal fails and no usable cached result exists
	 * @throws FaultToleranceException if the circuit breaker is open and no usable cached result exists
	 */
	public Result<Set<Sensor>> loadSensors(String phoneId) {
		return cached(CACHE_OVERVIEW, overviewCache, phoneId,
				() -> Collections.unmodifiableSet(parser.parseAllSensorData(client.fetchOverviewPage(phoneId))));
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
