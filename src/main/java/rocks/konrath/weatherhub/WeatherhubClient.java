package rocks.konrath.weatherhub;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.eclipse.microprofile.faulttolerance.CircuitBreaker;
import org.eclipse.microprofile.faulttolerance.Retry;
import org.jboss.logging.Logger;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

/**
 * Fetches the raw HTML pages from the Mobile Alerts web portal.
 * <p>
 * Failures are reported as {@link WeatherhubException}; temporary ones (network errors, timeouts,
 * HTTP 5xx) as {@link WeatherhubTransientException}, which are retried once. If most of the recent
 * requests fail, a circuit breaker stops calling the portal for a minute and fails fast with a
 * {@code CircuitBreakerOpenException}.
 * <p>
 * Metrics: {@code weatherhub_upstream_requests_seconds{page,outcome}} and
 * {@code weatherhub_upstream_last_success_seconds} (epoch seconds of the last successful request).
 */
@ApplicationScoped
public class WeatherhubClient {

	private static final Logger LOG = Logger.getLogger(WeatherhubClient.class);

	private static final String USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/142.0.0.0 Safari/537.36";
	private static final String VENDOR_ID = "1af98e8c-2265-4887-b211-3c04623d27c7";
	private static final String APP_BUNDLE = "eu.mobile_alerts.weatherhub";
	private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("dd.MM.yyyy");
	private static final int HISTORY_DAYS = 5;

	static final String PAGE_OVERVIEW = "overview";
	static final String PAGE_HISTORY = "history";

	@ConfigProperty(name = "weatherhub.base-url", defaultValue = "https://measurements.mobile-alerts.eu/")
	URI baseUrl;

	@ConfigProperty(name = "weatherhub.timeout", defaultValue = "PT15S")
	Duration timeout;

	@Inject
	MeterRegistry registry;

	Clock clock = Clock.systemDefaultZone();

	private final AtomicLong lastSuccessEpochSeconds = new AtomicLong();

	private HttpClient httpClient;

	@PostConstruct
	void init() {
		httpClient = HttpClient.newBuilder()
				.connectTimeout(timeout)
				.followRedirects(HttpClient.Redirect.NORMAL)
				.build();
		registry.gauge("weatherhub.upstream.last.success.seconds", lastSuccessEpochSeconds);
	}

	/** HTML of the overview page listing all sensors of the given phone id. */
	@Retry(maxRetries = 1, delay = 1, delayUnit = ChronoUnit.SECONDS, retryOn = WeatherhubTransientException.class)
	@CircuitBreaker(requestVolumeThreshold = 4, failureRatio = 0.75, delay = 60, delayUnit = ChronoUnit.SECONDS)
	public String fetchOverviewPage(String phoneId) {
		return post(PAGE_OVERVIEW, baseUrl, phoneId, Map.of("phoneid", phoneId));
	}

	/** HTML of the measurement detail page of one sensor, covering the last days. */
	@Retry(maxRetries = 1, delay = 1, delayUnit = ChronoUnit.SECONDS, retryOn = WeatherhubTransientException.class)
	@CircuitBreaker(requestVolumeThreshold = 4, failureRatio = 0.75, delay = 60, delayUnit = ChronoUnit.SECONDS)
	public String fetchHistoryPage(String phoneId, String sensorId) {
		ZonedDateTime to = LocalDate.now(clock).plusDays(1).atStartOfDay(clock.getZone());
		ZonedDateTime from = to.minusDays(HISTORY_DAYS);

		Map<String, String> form = new LinkedHashMap<>();
		form.put("deviceid", sensorId);
		form.put("vendorid", VENDOR_ID);
		form.put("appbundle", APP_BUNDLE);
		form.put("fromepoch", String.valueOf(from.toEpochSecond()));
		form.put("toepoch", String.valueOf(to.toEpochSecond()));
		form.put("from", DATE_FORMAT.format(from) + " 00:00");
		form.put("to", DATE_FORMAT.format(to) + " 00:00");
		form.put("area", "week");

		return post(PAGE_HISTORY, baseUrl.resolve("Home/MeasurementDetails"), phoneId, form);
	}

	private String post(String page, URI uri, String phoneId, Map<String, String> form) {
		HttpRequest request = HttpRequest.newBuilder(uri)
				.timeout(timeout)
				.header("Accept", "text/html")
				.header("Cache-Control", "max-age=0")
				.header("Content-Type", "application/x-www-form-urlencoded")
				.header("User-Agent", USER_AGENT)
				.header("Cookie", "PhoneID=" + encode(phoneId))
				.POST(HttpRequest.BodyPublishers.ofString(formEncode(form)))
				.build();

		Timer.Sample sample = Timer.start(registry);
		String outcome = "io_error";
		try {
			HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
			int status = response.statusCode();
			if (status / 100 == 2) {
				outcome = "success";
				lastSuccessEpochSeconds.set(clock.instant().getEpochSecond());
				return response.body();
			}
			outcome = "http_" + (status / 100) + "xx";
			String message = "Weatherhub portal answered HTTP " + status + " for " + uri;
			LOG.error(message);
			throw status >= 500 ? new WeatherhubTransientException(message) : new WeatherhubException(message);
		} catch (IOException e) {
			LOG.errorf("Request to %s failed: %s", uri, e.toString());
			throw new WeatherhubTransientException("Request to " + uri + " failed", e);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			outcome = "interrupted";
			throw new WeatherhubException("Request to " + uri + " was interrupted", e);
		} finally {
			sample.stop(registry.timer("weatherhub.upstream.requests", "page", page, "outcome", outcome));
		}
	}

	private static String formEncode(Map<String, String> form) {
		return form.entrySet().stream()
				.map(e -> encode(e.getKey()) + "=" + encode(e.getValue()))
				.collect(Collectors.joining("&"));
	}

	private static String encode(String value) {
		return URLEncoder.encode(value, StandardCharsets.UTF_8);
	}
}
