package rocks.konrath.weatherhub.api.v2;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.startsWith;

import java.time.LocalDate;

import org.eclipse.microprofile.faulttolerance.exceptions.CircuitBreakerOpenException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import io.quarkus.test.junit.QuarkusMock;
import io.quarkus.test.junit.QuarkusTest;
import rocks.konrath.weatherhub.TestResources;
import rocks.konrath.weatherhub.WeatherhubClient;
import rocks.konrath.weatherhub.WeatherhubException;
import rocks.konrath.weatherhub.WeatherhubTimeoutException;

@QuarkusTest
class SensorResourceV2Test {

	private static final String SENSORS = "/api/v2/phones/{phoneId}/sensors";

	/** Portal stub; with a failure set, every request fails. */
	static class StubClient extends WeatherhubClient {
		private final RuntimeException failure;

		StubClient(RuntimeException failure) {
			this.failure = failure;
		}

		@Override
		public String fetchOverviewPage(String phoneId) {
			if (failure != null) {
				throw failure;
			}
			return TestResources.read("overview.html");
		}

		@Override
		public String fetchHistoryPage(String phoneId, String sensorId) {
			return fetchHistoryPage(phoneId, sensorId, null, null);
		}

		@Override
		public String fetchHistoryPage(String phoneId, String sensorId, LocalDate from, LocalDate toExclusive) {
			if (failure != null) {
				throw failure;
			}
			return TestResources.read("history.html");
		}
	}

	@BeforeEach
	void stubPortal() {
		QuarkusMock.installMockForType(new StubClient(null), WeatherhubClient.class);
	}

	@Test
	void listsSensorsWithTypeAndOffsetTimestamps() {
		given()
				.when().get(SENSORS, "100000000001")
				.then()
				.statusCode(200)
				.header("Age", notNullValue())
				.header(SensorResourceV2.STALE_HEADER, nullValue())
				.body("$", hasSize(4))
				.body("id", containsInAnyOrder("0305E29CC32E", "0320B7FB6650", "085148DB8CA0", "115CCE323FAD"))
				.body("find { it.id == '0305E29CC32E' }.type", is("thermal"))
				.body("find { it.id == '0305E29CC32E' }.time", is("2022-09-23T09:24:26+02:00"))
				.body("find { it.id == '0305E29CC32E' }.temperature", is(-6.5f))
				.body("find { it.id == '0305E29CC32E' }.humidity", is(87))
				.body("find { it.id == '0305E29CC32E' }.sensorClass", nullValue())
				.body("find { it.id == '0320B7FB6650' }.temperature", nullValue())
				.body("find { it.id == '085148DB8CA0' }.type", is("rain"))
				.body("find { it.id == '085148DB8CA0' }.rainfall", is(0.5f))
				.body("find { it.id == '115CCE323FAD' }.type", is("thermal-multi"))
				.body("find { it.id == '115CCE323FAD' }.temperature", is(22.8f))
				.body("find { it.id == '115CCE323FAD' }.channels.channel", contains(1, 2, 3))
				.body("find { it.id == '115CCE323FAD' }.channels[2].temperature", is(21.7f))
				.body("find { it.id == '115CCE323FAD' }.channels[2].humidity", is(49));
	}

	@Test
	void returnsSingleSensor() {
		given()
				.when().get(SENSORS + "/{sensorId}", "100000000001", "085148DB8CA0")
				.then()
				.statusCode(200)
				.body("type", is("rain"))
				.body("label", is("Regensensor"));
	}

	@Test
	void unknownSensorIsNotFound() {
		given()
				.when().get(SENSORS + "/{sensorId}", "100000000001", "AAAAAAAAAAAA")
				.then()
				.statusCode(404)
				.contentType(startsWith(Problem.MEDIA_TYPE))
				.body("status", is(404))
				.body("title", is("Not Found"))
				.body("instance", is("/api/v2/phones/100000000001/sensors/AAAAAAAAAAAA"));
	}

	@Test
	void invalidIdIsBadRequest() {
		given()
				.when().get(SENSORS, "abc-def")
				.then()
				.statusCode(400)
				.contentType(startsWith(Problem.MEDIA_TYPE))
				.body("status", is(400));
	}

	@Test
	void returnsNormalizedHistoryOfPeriod() {
		given()
				.queryParam("from", "2022-09-19")
				.queryParam("to", "2022-09-23")
				.when().get(SENSORS + "/{sensorId}/history", "100000000001", "0305E29CC32E")
				.then()
				.statusCode(200)
				.body("id", is("0305E29CC32E"))
				.body("label", is("Außen"))
				.body("from", is("2022-09-19"))
				.body("to", is("2022-09-23"))
				.body("series.measurement", contains("temperature", "humidity"))
				.body("series.name", contains("Temperatur", "Luftfeuchte"))
				.body("series.unit", contains("°C", "%"))
				.body("series[0].values", hasSize(2))
				.body("series[0].values[0].time", is("2022-09-23T09:24:26+02:00"))
				.body("series[0].values[0].value", is(-6.5f))
				.body("series[1].values", hasSize(1));
	}

	@Test
	void historyOutsideOfPeriodIsFiltered() {
		given()
				.queryParam("from", "2022-09-24")
				.queryParam("to", "2022-09-25")
				.when().get(SENSORS + "/{sensorId}/history", "100000000001", "0305E29CC32E")
				.then()
				.statusCode(200)
				.body("series[0].values", hasSize(0));
	}

	@Test
	void rejectsInvalidPeriods() {
		String path = SENSORS + "/{sensorId}/history";
		given().queryParam("from", "2022-09-24").queryParam("to", "2022-09-23")
				.when().get(path, "100000000001", "0305E29CC32E").then().statusCode(400);
		given().queryParam("from", "2022-08-01").queryParam("to", "2022-09-23")
				.when().get(path, "100000000001", "0305E29CC32E").then().statusCode(400);
		given().queryParam("from", "23.09.2022")
				.when().get(path, "100000000001", "0305E29CC32E").then().statusCode(400)
				.contentType(startsWith(Problem.MEDIA_TYPE));
	}

	@Test
	void portalErrorIsBadGateway() {
		QuarkusMock.installMockForType(new StubClient(new WeatherhubException("HTTP 500")), WeatherhubClient.class);
		given()
				.when().get(SENSORS, "100000000502")
				.then()
				.statusCode(502)
				.contentType(startsWith(Problem.MEDIA_TYPE))
				.body("status", is(502))
				.body("title", is("Bad Gateway"));
	}

	@Test
	void portalTimeoutIsGatewayTimeout() {
		QuarkusMock.installMockForType(new StubClient(new WeatherhubTimeoutException("timeout", null)), WeatherhubClient.class);
		given()
				.when().get(SENSORS, "100000000504")
				.then()
				.statusCode(504)
				.body("status", is(504));
	}

	@Test
	void openCircuitBreakerIsServiceUnavailable() {
		QuarkusMock.installMockForType(new StubClient(new CircuitBreakerOpenException("open")), WeatherhubClient.class);
		given()
				.when().get(SENSORS + "/{sensorId}/history", "100000000503", "0305E29CC32E")
				.then()
				.statusCode(503)
				.header("Retry-After", is("60"))
				.body("status", is(503));
	}

	@Test
	void apiV1IsUnchanged() {
		given()
				.when().get("/sensor/all/100000000001")
				.then()
				.statusCode(200)
				.body("find { it.id == '0305E29CC32E' }.time", is("2022-09-23T09:24:26"))
				.body("find { it.id == '0305E29CC32E' }.sensorClass", is("rocks.konrath.weatherhub.ThermalSensor"));
	}
}
