package rocks.konrath.weatherhub;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

class HealthCheckCommandTest {

	private static final Duration TIMEOUT = Duration.ofSeconds(2);

	private final ByteArrayOutputStream out = new ByteArrayOutputStream();
	private final ByteArrayOutputStream err = new ByteArrayOutputStream();

	private HttpServer server;

	@AfterEach
	void stopServer() {
		if (server != null) {
			server.stop(0);
		}
	}

	@Test
	void healthyOnHttp200() throws IOException {
		URI uri = serve(200, "{\n  \"status\": \"UP\",\n  \"checks\": []\n}");

		assertEquals(0, check(uri));
		assertEquals("{ \"status\": \"UP\", \"checks\": [] }", out.toString(StandardCharsets.UTF_8).trim());
	}

	@Test
	void unhealthyOnHttp503() throws IOException {
		URI uri = serve(503, "{\"status\": \"DOWN\"}");

		assertEquals(1, check(uri));
		String message = err.toString(StandardCharsets.UTF_8);
		assertTrue(message.contains("HTTP 503"), message);
		assertTrue(message.contains("DOWN"), message);
	}

	@Test
	void unhealthyWhenNothingListens() throws IOException {
		int freePort;
		try (ServerSocket socket = new ServerSocket(0)) {
			freePort = socket.getLocalPort();
		}

		assertEquals(1, check(URI.create("http://127.0.0.1:" + freePort + "/q/health")));
		assertTrue(err.toString(StandardCharsets.UTF_8).contains("not reachable"));
	}

	private int check(URI uri) {
		return HealthCheckCommand.check(uri, TIMEOUT, new PrintStream(out, true, StandardCharsets.UTF_8),
				new PrintStream(err, true, StandardCharsets.UTF_8));
	}

	private URI serve(int status, String body) throws IOException {
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/q/health", exchange -> {
			byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
			exchange.getResponseHeaders().add("Content-Type", "application/json");
			exchange.sendResponseHeaders(status, bytes.length);
			exchange.getResponseBody().write(bytes);
			exchange.close();
		});
		server.start();
		return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/q/health");
	}
}
