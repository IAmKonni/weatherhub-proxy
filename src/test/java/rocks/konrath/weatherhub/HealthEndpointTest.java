package rocks.konrath.weatherhub;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import org.junit.jupiter.api.Test;

import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;

/** The health check of the Docker image against the real health endpoint of the application. */
@QuarkusTest
class HealthEndpointTest {

	@TestHTTPResource(HealthCheckCommand.DEFAULT_PATH)
	URL health;

	@Test
	void applicationIsHealthy() throws URISyntaxException {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		ByteArrayOutputStream err = new ByteArrayOutputStream();

		int exitCode = HealthCheckCommand.check(health.toURI(), Duration.ofSeconds(5),
				new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(err, true, StandardCharsets.UTF_8));

		assertEquals(0, exitCode, err.toString(StandardCharsets.UTF_8));
	}
}
