package rocks.konrath.weatherhub;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.eclipse.microprofile.faulttolerance.CircuitBreaker;
import org.eclipse.microprofile.faulttolerance.Retry;
import org.jboss.logging.Logger;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

/**
 * Client of the official Mobile Alerts REST API, which delivers the latest measurement of given sensor ids.
 * <p>
 * Limits of the API: at most 3 calls per sensor and minute (otherwise HTTP 429 and the sensor is blocked for
 * 7 minutes) and at most 5 invalid calls per IP within 15 minutes (otherwise HTTP 403). Therefore only
 * network errors, timeouts and HTTP 5xx are retried (once), never 4xx.
 * <p>
 * Metrics: {@code weatherhub_upstream_requests_seconds{page="api",outcome}}.
 */
@ApplicationScoped
public class MobileAlertsApiClient {

	private static final Logger LOG = Logger.getLogger(MobileAlertsApiClient.class);

	static final String PAGE_API = "api";

	/** Sensor ids per request; the API documents no limit, this keeps requests small. */
	static final int MAX_IDS_PER_REQUEST = 50;

	@ConfigProperty(name = "weatherhub.api.url", defaultValue = "https://www.data199.com/api/pv1/device/lastmeasurement")
	URI url;

	@ConfigProperty(name = "weatherhub.timeout", defaultValue = "PT15S")
	Duration timeout;

	@Inject
	MeterRegistry registry;

	@Inject
	ObjectMapper objectMapper;

	private HttpClient httpClient;

	@PostConstruct
	void init() {
		httpClient = HttpClient.newBuilder()
				.connectTimeout(timeout)
				.followRedirects(HttpClient.Redirect.NORMAL)
				.build();
	}

	/**
	 * Latest measurements of the given sensors, keyed by upper-case sensor id. Sensors unknown to the API
	 * may be missing or come without measurement.
	 */
	@Retry(maxRetries = 1, delay = 1, delayUnit = ChronoUnit.SECONDS, retryOn = WeatherhubTransientException.class)
	@CircuitBreaker(requestVolumeThreshold = 4, failureRatio = 0.75, delay = 60, delayUnit = ChronoUnit.SECONDS)
	public Map<String, ApiResponse.Device> fetchLastMeasurements(Collection<String> deviceIds) {
		Map<String, ApiResponse.Device> result = new LinkedHashMap<>();
		List<String> ids = new ArrayList<>(deviceIds);
		for (int i = 0; i < ids.size(); i += MAX_IDS_PER_REQUEST) {
			List<String> chunk = ids.subList(i, Math.min(ids.size(), i + MAX_IDS_PER_REQUEST));
			ApiResponse response = post(chunk);
			if (response.devices() != null) {
				for (ApiResponse.Device device : response.devices()) {
					if (device != null && device.deviceid() != null) {
						result.put(device.deviceid().toUpperCase(Locale.ROOT), device);
					}
				}
			}
		}
		return result;
	}

	private ApiResponse post(List<String> ids) {
		String body = "deviceids=" + URLEncoder.encode(String.join(",", ids), StandardCharsets.UTF_8);
		HttpRequest request = HttpRequest.newBuilder(url)
				.timeout(timeout)
				.header("Accept", "application/json")
				.header("Content-Type", "application/x-www-form-urlencoded")
				.POST(HttpRequest.BodyPublishers.ofString(body))
				.build();

		Timer.Sample sample = Timer.start(registry);
		String outcome = "io_error";
		try {
			HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
			int status = response.statusCode();
			if (status / 100 != 2) {
				outcome = "http_" + (status / 100) + "xx";
				String message = "Mobile Alerts API answered HTTP " + status
						+ (status == 429 ? " (rate limit: at most 3 calls per sensor and minute)" : "")
						+ (status == 403 ? " (blocked after invalid calls)" : "");
				LOG.error(message);
				throw status >= 500 ? new WeatherhubTransientException(message) : new WeatherhubException(message);
			}
			ApiResponse parsed;
			try {
				parsed = objectMapper.readValue(response.body(), ApiResponse.class);
			} catch (JsonProcessingException e) {
				outcome = "invalid_response";
				throw new WeatherhubException("Mobile Alerts API returned an unreadable response", e);
			}
			if (!parsed.success()) {
				outcome = "api_error";
				String message = "Mobile Alerts API error " + parsed.errorcode() + ": " + parsed.errormessage();
				LOG.error(message);
				throw new WeatherhubException(message);
			}
			outcome = "success";
			return parsed;
		} catch (HttpTimeoutException e) {
			outcome = "timeout";
			LOG.errorf("Request to %s timed out", url);
			throw new WeatherhubTimeoutException("Request to " + url + " timed out", e);
		} catch (IOException e) {
			LOG.errorf("Request to %s failed: %s", url, e.toString());
			throw new WeatherhubTransientException("Request to " + url + " failed", e);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			outcome = "interrupted";
			throw new WeatherhubException("Request to " + url + " was interrupted", e);
		} finally {
			sample.stop(registry.timer("weatherhub.upstream.requests", "page", PAGE_API, "outcome", outcome));
		}
	}
}
