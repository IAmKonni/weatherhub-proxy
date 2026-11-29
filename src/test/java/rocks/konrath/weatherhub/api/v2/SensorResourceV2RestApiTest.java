package rocks.konrath.weatherhub.api.v2;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.hasKey;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.quarkus.test.junit.QuarkusMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import rocks.konrath.weatherhub.ApiResponse;
import rocks.konrath.weatherhub.MobileAlertsApiClient;
import rocks.konrath.weatherhub.TestResources;
import rocks.konrath.weatherhub.WeatherhubClient;

/** Values from the (mocked) REST API, sensor list and fallback values from the (mocked) portal. */
@QuarkusTest
@TestProfile(SensorResourceV2RestApiTest.RestApiEnabled.class)
class SensorResourceV2RestApiTest {

	public static class RestApiEnabled implements QuarkusTestProfile {
		@Override
		public Map<String, String> getConfigOverrides() {
			return Map.of("weatherhub.api.enabled", "true");
		}
	}

	@BeforeEach
	void stub() {
		QuarkusMock.installMockForType(new WeatherhubClient() {
			@Override
			public String fetchOverviewPage(String phoneId) {
				return TestResources.read("overview.html");
			}
		}, WeatherhubClient.class);
		QuarkusMock.installMockForType(new MobileAlertsApiClient() {
			@Override
			public Map<String, ApiResponse.Device> fetchLastMeasurements(Collection<String> deviceIds) {
				try {
					return new ObjectMapper().readValue(TestResources.read("api-lastmeasurement.json"), ApiResponse.class)
							.devices().stream()
							.collect(Collectors.toMap(ApiResponse.Device::deviceid, Function.identity(), (a, b) -> a, LinkedHashMap::new));
				} catch (Exception e) {
					throw new IllegalStateException(e);
				}
			}
		}, MobileAlertsApiClient.class);
	}

	@Test
	void v2CombinesRestApiAndPortal() {
		given()
				.when().get("/api/v2/phones/{phoneId}/sensors", "200000000001")
				.then()
				.statusCode(200)
				.body("$", hasSize(4))
				.body("find { it.id == '0305E29CC32E' }.label", is("Außen"))
				.body("find { it.id == '0305E29CC32E' }.temperature", is(-0.6f))
				.body("find { it.id == '0305E29CC32E' }.time", is("2026-11-29T16:13:38+01:00"))
				.body("find { it.id == '0305E29CC32E' }.lastSeen", is("2026-11-29T16:13:41+01:00"))
				.body("find { it.id == '0305E29CC32E' }.lowBattery", is(false))
				.body("find { it.id == '0320B7FB6650' }.lowBattery", is(true))
				.body("find { it.id == '0320B7FB6650' }.temperature", nullValue())
				.body("find { it.id == '085148DB8CA0' }.rainfall", is(0.5f))
				.body("find { it.id == '085148DB8CA0' }.rainTotal", is(28.122f))
				// no measurement in the REST API: portal values
				.body("find { it.id == '115CCE323FAD' }.temperature", is(22.8f))
				.body("find { it.id == '115CCE323FAD' }.lowBattery", nullValue());
	}

	@Test
	void v1KeepsItsFields() {
		given()
				.when().get("/sensor/all/200000000002")
				.then()
				.statusCode(200)
				.body("find { it.id == '0305E29CC32E' }.temperature", is(-0.6f))
				.body("find { it.id == '0305E29CC32E' }.time", is("2026-11-29T16:13:38"))
				.body("find { it.id == '0305E29CC32E' }", not(hasKey("lowBattery")))
				.body("find { it.id == '0305E29CC32E' }", not(hasKey("source")))
				.body("find { it.id == '085148DB8CA0' }.rainfall", is(0.5f))
				.body("find { it.id == '085148DB8CA0' }", not(hasKey("rainTotal")));
	}
}
