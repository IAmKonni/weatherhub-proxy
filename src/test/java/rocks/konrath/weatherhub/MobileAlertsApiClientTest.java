package rocks.konrath.weatherhub;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

/** Tests the REST API client against a local HTTP server (no CDI, so no retries / circuit breaker). */
class MobileAlertsApiClientTest {

	private HttpServer server;
	private final AtomicReference<Integer> status = new AtomicReference<>(200);
	private final AtomicReference<String> responseBody = new AtomicReference<>();
	private final List<String> requestBodies = new ArrayList<>();
	private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
	private MobileAlertsApiClient client;

	@BeforeEach
	void start() throws IOException {
		responseBody.set(TestResources.read("api-lastmeasurement.json"));
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/", this::handle);
		server.start();

		client = new MobileAlertsApiClient();
		client.url = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/api/pv1/device/lastmeasurement");
		client.timeout = Duration.ofSeconds(5);
		client.registry = registry;
		client.objectMapper = new ObjectMapper();
		client.init();
	}

	@AfterEach
	void stop() {
		server.stop(0);
	}

	private void handle(HttpExchange exchange) throws IOException {
		synchronized (requestBodies) {
			requestBodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
		}
		byte[] body = responseBody.get().getBytes(StandardCharsets.UTF_8);
		exchange.getResponseHeaders().add("Content-Type", "application/json");
		exchange.sendResponseHeaders(status.get(), body.length);
		exchange.getResponseBody().write(body);
		exchange.close();
	}

	private double timerCount(String outcome) {
		var timer = registry.find("weatherhub.upstream.requests").tags("page", "api", "outcome", outcome).timer();
		return timer == null ? 0 : timer.count();
	}

	@Test
	void postsIdsAndParsesDevices() {
		Map<String, ApiResponse.Device> devices = client.fetchLastMeasurements(List.of("0305E29CC32E", "085148DB8CA0"));
		assertEquals(List.of("deviceids=0305E29CC32E%2C085148DB8CA0"), requestBodies);
		assertEquals(6, devices.size());
		assertEquals(89.0, ((Number) devices.get("0305E29CC32E").measurement().get("h")).doubleValue());
		assertEquals(1, timerCount("success"));
	}

	@Test
	void splitsLargeRequests() {
		List<String> ids = new ArrayList<>();
		for (int i = 0; i < MobileAlertsApiClient.MAX_IDS_PER_REQUEST + 1; i++) {
			ids.add(String.format("03%010X", i));
		}
		client.fetchLastMeasurements(ids);
		assertEquals(2, requestBodies.size());
	}

	@Test
	void apiErrorIsReported() {
		responseBody.set("{\"success\": false, \"errorcode\": 1, \"errormessage\": \"invalid device id\"}");
		WeatherhubException e = assertThrows(WeatherhubException.class, () -> client.fetchLastMeasurements(List.of("X")));
		assertTrue(e.getMessage().contains("invalid device id"), e.getMessage());
		assertEquals(1, timerCount("api_error"));
	}

	@Test
	void rateLimitIsNotRetried() {
		status.set(429);
		WeatherhubException e = assertThrows(WeatherhubException.class, () -> client.fetchLastMeasurements(List.of("X")));
		assertFalse(e instanceof WeatherhubTransientException);
		assertTrue(e.getMessage().contains("rate limit"), e.getMessage());
	}

	@Test
	void serverErrorIsTransient() {
		status.set(502);
		assertThrows(WeatherhubTransientException.class, () -> client.fetchLastMeasurements(List.of("X")));
	}

	@Test
	void unreadableResponseIsReported() {
		responseBody.set("<html>maintenance</html>");
		assertThrows(WeatherhubException.class, () -> client.fetchLastMeasurements(List.of("X")));
		assertEquals(1, timerCount("invalid_response"));
	}
}
