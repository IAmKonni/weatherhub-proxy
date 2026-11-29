package rocks.konrath.weatherhub;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

import io.quarkus.test.junit.QuarkusTest;

/**
 * Contract test: the generated OpenAPI document must match the versioned {@code openapi/openapi.yaml}.
 * <p>
 * After an intended API change, copy {@code target/openapi-actual.yaml} to {@code openapi/openapi.yaml}
 * (the test writes it on every run) and commit it together with the change.
 */
@QuarkusTest
class OpenApiContractTest {

	private static final Path CONTRACT = Path.of("openapi", "openapi.yaml");
	private static final Path ACTUAL = Path.of("target", "openapi-actual.yaml");

	@Test
	void generatedDocumentMatchesContract() throws IOException {
		String actual = normalize(given().accept("application/yaml").when().get("/q/openapi")
				.then().statusCode(200).extract().asString());
		Files.createDirectories(ACTUAL.getParent());
		Files.writeString(ACTUAL, actual, StandardCharsets.UTF_8);

		assertTrue(actual.contains("/api/v2/phones/{phoneId}/sensors/{sensorId}/history:"), "v2 history path missing");

		if (!Files.exists(CONTRACT)) {
			System.out.println("----- BEGIN GENERATED OPENAPI -----");
			System.out.println(actual);
			System.out.println("----- END GENERATED OPENAPI -----");
			fail(CONTRACT + " does not exist; copy " + ACTUAL + " there and commit it");
		}
		String expected = normalize(Files.readString(CONTRACT, StandardCharsets.UTF_8));
		if (!expected.equals(actual)) {
			System.out.println("----- BEGIN GENERATED OPENAPI -----");
			System.out.println(actual);
			System.out.println("----- END GENERATED OPENAPI -----");
		}
		assertEquals(expected, actual, "The API changed. If intended, copy " + ACTUAL + " to " + CONTRACT + " and commit it.");
	}

	private static String normalize(String yaml) {
		return yaml.replace("\r\n", "\n").strip() + "\n";
	}
}
