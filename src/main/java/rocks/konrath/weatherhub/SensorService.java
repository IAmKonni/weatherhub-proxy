package rocks.konrath.weatherhub;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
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
 * The sensors only transmit every few minutes, so results are cached per phone id (and sensor id for
 * the history) for {@code weatherhub.cache.ttl}. If the portal fails, the last good result is served
 * as long as it is younger than {@code weatherhub.cache.stale-max-age}; without such a result the
 * response is empty, as before.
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

	private final Map<String, Entry<Set<Sensor>>> overviewCache = new ConcurrentHashMap<>();
	private final Map<String, Entry<SensorHistory>> historyCache = new ConcurrentHashMap<>();

	private record Entry<T>(T value, Instant fetchedAt) {
	}

	/** All sensors of the given phone id. */
	public Set<Sensor> getSensors(String phoneId) {
		return cached(CACHE_OVERVIEW, overviewCache, phoneId,
				() -> Collections.unmodifiableSet(parser.parseAllSensorData(client.fetchOverviewPage(phoneId))),
				() -> Collections.unmodifiableSet(new LinkedHashSet<>()));
	}

	/** Measurement history of one sensor. */
	public SensorHistory getSensorHistory(String phoneId, String sensorId) {
		return cached(CACHE_HISTORY, historyCache, phoneId + "/" + sensorId,
				() -> parser.parseSensorHistoryData(client.fetchHistoryPage(phoneId, sensorId), new SensorHistory(sensorId)),
				() -> new SensorHistory(sensorId));
	}

	private <T> T cached(String cache, Map<String, Entry<T>> entries, String key, Supplier<T> loader, Supplier<T> empty) {
		Instant now = clock.instant();
		Entry<T> entry = entries.get(key);
		if (entry != null && isYoungerThan(entry, ttl, now)) {
			count(cache, "hit");
			return entry.value();
		}

		try {
			T value = loader.get();
			put(entries, key, new Entry<>(value, now), now);
			count(cache, "miss");
			return value;
		} catch (WeatherhubException | FaultToleranceException e) {
			if (entry != null && isYoungerThan(entry, staleMaxAge, now)) {
				LOG.warnf("Portal unavailable (%s), serving %s data of %s from %s", e.getMessage(), cache, key,
						entry.fetchedAt());
				count(cache, "stale");
				return entry.value();
			}
			LOG.warnf("Portal unavailable (%s), no cached %s data for %s", e.getMessage(), cache, key);
			count(cache, "error");
			return empty.get();
		}
	}

	private <T> void put(Map<String, Entry<T>> entries, String key, Entry<T> entry, Instant now) {
		if (entries.size() >= MAX_ENTRIES && !entries.containsKey(key)) {
			entries.values().removeIf(e -> !isYoungerThan(e, staleMaxAge, now));
			if (entries.size() >= MAX_ENTRIES) {
				entries.clear();
			}
		}
		entries.put(key, entry);
	}

	private static boolean isYoungerThan(Entry<?> entry, Duration maxAge, Instant now) {
		return entry.fetchedAt().plus(maxAge).isAfter(now);
	}

	private void count(String cache, String result) {
		registry.counter("weatherhub.cache.requests", "cache", cache, "result", result).increment();
	}
}
