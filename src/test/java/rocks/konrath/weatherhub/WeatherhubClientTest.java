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
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

/**
 * Tests the client against a local HTTP server. Fault tolerance annotations are not active here
 * (no CDI), so every call goes to the server exactly once.
 */
class WeatherhubClientTest {

	private HttpServer server;
	private final AtomicReference<Integer> status = new AtomicReference<>(200);
	private final AtomicReference<String> lastPath = new AtomicReference<>();
	private final AtomicReference<String> lastCookie = new AtomicReference<>();
	private final AtomicReference<String> lastBody = new AtomicReference<>();
	private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
	private WeatherhubClient client;

	@BeforeEach
	void start() throws IOException {
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/", this::handle);
		server.start();

		client = new WeatherhubClient();
		client.baseUrl = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/");
		client.timeout = Duration.ofSeconds(5);
		client.registry = registry;
		client.init();
	}

	@AfterEach
	void stop() {
		server.stop(0);
	}

	private void handle(HttpExchange exchange) throws IOException {
		lastPath.set(exchange.getRequestURI().getPath());
		lastCookie.set(exchange.getRequestHeaders().getFirst("Cookie"));
		lastBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
		byte[] body = "<html>ok</html>".getBytes(StandardCharsets.UTF_8);
		exchange.sendResponseHeaders(status.get(), body.length);
		exchange.getResponseBody().write(body);
		exchange.close();
	}

	private double timerCount(String page, String outcome) {
		var timer = registry.find("weatherhub.upstream.requests").tags("page", page, "outcome", outcome).timer();
		return timer == null ? 0 : timer.count();
	}

	@Test
	void postsPhoneIdAndReturnsBody() {
		assertEquals("<html>ok</html>", client.fetchOverviewPage("123456789012"));
		assertEquals("/", lastPath.get());
		assertEquals("PhoneID=123456789012", lastCookie.get());
		assertEquals("phoneid=123456789012", lastBody.get());
		assertEquals(1, timerCount(WeatherhubClient.PAGE_OVERVIEW, "success"));
		assertTrue(registry.get("weatherhub.upstream.last.success.seconds").gauge().value() > 0);
	}

	@Test
	void postsHistoryForm() {
		client.fetchHistoryPage("123456789012", "0305E29CC32E");
		assertEquals("/Home/MeasurementDetails", lastPath.get());
		assertTrue(lastBody.get().startsWith("deviceid=0305E29CC32E&vendorid="), lastBody.get());
		assertTrue(lastBody.get().contains("&area=week"), lastBody.get());
		assertEquals(1, timerCount(WeatherhubClient.PAGE_HISTORY, "success"));
	}

	@Test
	void serverErrorIsTransient() {
		status.set(503);
		assertThrows(WeatherhubTransientException.class, () -> client.fetchOverviewPage("1"));
		assertEquals(1, timerCount(WeatherhubClient.PAGE_OVERVIEW, "http_5xx"));
	}

	@Test
	void clientErrorIsNotTransient() {
		status.set(404);
		WeatherhubException e = assertThrows(WeatherhubException.class, () -> client.fetchOverviewPage("1"));
		assertFalse(e instanceof WeatherhubTransientException);
		assertEquals(1, timerCount(WeatherhubClient.PAGE_OVERVIEW, "http_4xx"));
	}

	@Test
	void unreachablePortalIsTransient() {
		server.stop(0);
		assertThrows(WeatherhubTransientException.class, () -> client.fetchOverviewPage("1"));
		assertEquals(1, timerCount(WeatherhubClient.PAGE_OVERVIEW, "io_error"));
	}
}
