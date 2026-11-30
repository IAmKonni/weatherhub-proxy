package rocks.konrath.weatherhub;

import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * Health check for the Docker {@code HEALTHCHECK} of the image: {@code /application --healthcheck}.
 * <p>
 * The images contain neither a shell nor curl or wget, so the application binary itself asks the health
 * endpoint of the running instance in the same container. Exit code 0 means healthy, 1 unhealthy, as Docker
 * expects. The response is printed, so Docker (and tools such as Portainer or Arcane) show it in the health log.
 * <p>
 * The port follows {@code QUARKUS_HTTP_PORT} (default 8080); {@code WEATHERHUB_HEALTHCHECK_PATH} selects
 * another endpoint (default {@code /q/health}, e.g. {@code /q/health/live}).
 */
final class HealthCheckCommand {

	static final String ARGUMENT = "--healthcheck";

	static final String DEFAULT_PATH = "/q/health";

	private static final Duration TIMEOUT = Duration.ofSeconds(3);

	private static final int MAX_OUTPUT = 1024;

	private HealthCheckCommand() {
	}

	static int run() {
		String port = env("QUARKUS_HTTP_PORT", "8080");
		String path = env("WEATHERHUB_HEALTHCHECK_PATH", DEFAULT_PATH);
		if (!path.startsWith("/")) {
			path = "/" + path;
		}
		URI uri;
		try {
			uri = URI.create("http://127.0.0.1:" + Integer.parseInt(port.trim()) + path);
		} catch (IllegalArgumentException e) {
			System.err.println("UNHEALTHY: invalid health check configuration: " + e.getMessage());
			return 1;
		}
		return check(uri, TIMEOUT, System.out, System.err);
	}

	/** Asks {@code uri}; returns 0 for HTTP 200, otherwise 1. */
	static int check(URI uri, Duration timeout, PrintStream out, PrintStream err) {
		HttpURLConnection connection = null;
		try {
			connection = (HttpURLConnection) uri.toURL().openConnection();
			connection.setConnectTimeout((int) timeout.toMillis());
			connection.setReadTimeout((int) timeout.toMillis());
			connection.setRequestProperty("Accept", "application/json");
			int status = connection.getResponseCode();
			String body = readBody(status < 400 ? connection.getInputStream() : connection.getErrorStream());
			if (status == HttpURLConnection.HTTP_OK) {
				out.println(body.isEmpty() ? "UP" : body);
				return 0;
			}
			err.println("UNHEALTHY: HTTP " + status + " from " + uri + (body.isEmpty() ? "" : ": " + body));
			return 1;
		} catch (IOException | RuntimeException e) {
			err.println("UNHEALTHY: " + uri + " not reachable: " + e);
			return 1;
		} finally {
			if (connection != null) {
				connection.disconnect();
			}
		}
	}

	private static String readBody(InputStream stream) throws IOException {
		if (stream == null) {
			return "";
		}
		try (stream) {
			String body = new String(stream.readNBytes(MAX_OUTPUT), StandardCharsets.UTF_8);
			// one line, so that the Docker health log stays readable
			return body.replaceAll("\\s+", " ").trim();
		}
	}

	private static String env(String name, String defaultValue) {
		String value = System.getenv(name);
		return value == null || value.isBlank() ? defaultValue : value;
	}
}
