package rocks.konrath.weatherhub;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Based on a real API response (api-lastmeasurement.json); sensor 0320B7FB6650 was modified to report a
 * low battery and an unconnected temperature sensor.
 */
class ApiSensorMapperTest {

	private static final ZoneId ZONE = ZoneId.of("Europe/Berlin");

	private static Map<String, ApiResponse.Device> devices() throws Exception {
		ApiResponse response = new ObjectMapper().readValue(TestResources.read("api-lastmeasurement.json"), ApiResponse.class);
		assertTrue(response.success());
		Map<String, ApiResponse.Device> devices = new java.util.LinkedHashMap<>();
		response.devices().forEach(d -> devices.put(d.deviceid(), d));
		return devices;
	}

	private static Optional<Sensor> map(String id) throws Exception {
		return ApiSensorMapper.toSensor(devices().get(id), "Label", ZONE);
	}

	@Test
	void mapsTemperatureHumiditySensor() throws Exception {
		ThermalSensor sensor = assertInstanceOf(ThermalSensor.class, map("0305E29CC32E").orElseThrow());
		assertEquals("0305E29CC32E", sensor.getId());
		assertEquals("Label", sensor.getLabel());
		assertEquals(-0.6f, sensor.getTemperature());
		assertEquals(89, sensor.getHumidity());
		assertEquals(LocalDateTime.of(2026, 11, 29, 16, 13, 38), sensor.getTime());
		assertEquals(LocalDateTime.of(2026, 11, 29, 16, 13, 41), sensor.getLastSeen());
		assertFalse(sensor.getLowBattery());
		assertEquals(Sensor.SOURCE_API, sensor.getSource());
		assertEquals("rocks.konrath.weatherhub.ThermalSensor", sensor.getSensorClass());
	}

	@Test
	void specialValuesBecomeNull() throws Exception {
		ThermalSensor sensor = assertInstanceOf(ThermalSensor.class, map("0320B7FB6650").orElseThrow());
		assertNull(sensor.getTemperature());
		assertEquals(66, sensor.getHumidity());
		assertTrue(sensor.getLowBattery());
	}

	@Test
	void mapsCableSensorAsTemperatureHumidity() throws Exception {
		ThermalSensor sensor = assertInstanceOf(ThermalSensor.class, map("042167F6D4AB").orElseThrow());
		assertEquals(22.2f, sensor.getTemperature());
		assertEquals(39, sensor.getHumidity());
	}

	@Test
	void mapsRainSensor() throws Exception {
		RainSensor sensor = assertInstanceOf(RainSensor.class, map("085148DB8CA0").orElseThrow());
		assertEquals(28.122f, sensor.getRainTotal());
		assertNull(sensor.getRainfall(), "the recent rainfall comes from the portal");
		assertEquals(LocalDateTime.of(2026, 11, 24, 10, 43, 32), sensor.getTime());
		assertEquals(LocalDateTime.of(2026, 11, 29, 15, 21, 54), sensor.getLastSeen());
	}

	@Test
	void mapsId12AsTemperatureHumidity() throws Exception {
		ThermalSensor sensor = assertInstanceOf(ThermalSensor.class, map("1236FB3D35A1").orElseThrow());
		assertEquals(26.3f, sensor.getTemperature());
		assertEquals(53, sensor.getHumidity());
	}

	@Test
	void sensorWithoutMeasurementIsNotMapped() throws Exception {
		assertTrue(map("115CCE323FAD").isEmpty());
	}

	@Test
	void mapsMultiSensorChannels() {
		Map<String, Object> m = new java.util.HashMap<>(Map.of("ts", 1795965218, "t1", 22.8, "h1", 60.0, "t2", 23.1, "h2", 46.0,
				"t3", 43530, "h3", 43530, "t4", 21.7));
		m.put("h4", 49.0);
		ThermalMultiSensor sensor = assertInstanceOf(ThermalMultiSensor.class,
				ApiSensorMapper.toSensor(new ApiResponse.Device("115CCE323FAD", 1795965221L, null, m), "Wohnen", ZONE).orElseThrow());
		assertEquals(22.8f, sensor.getTemperature());
		assertEquals(60, sensor.getHumidity());
		assertEquals(23.1f, sensor.getTemperature2());
		assertNull(sensor.getTemperature3());
		assertNull(sensor.getHumidity3());
		assertEquals(49, sensor.getHumidity4());
		assertNull(sensor.getLowBattery());
	}

	@Test
	void unsupportedTypesAreNotMapped() {
		Map<String, Object> wind = Map.of("ts", 1795965218, "ws", 1.2, "wg", 3.4, "wd", 5);
		for (String id : List.of("0B1234567890", "101234567890", "151234567890")) {
			assertTrue(ApiSensorMapper.toSensor(new ApiResponse.Device(id, 1L, false, wind), "x", ZONE).isEmpty(), id);
		}
	}

	@Test
	void measurementWithoutExpectedValuesIsNotMapped() {
		Map<String, Object> m = Map.of("ts", 1795965218, "t1", 20.0);
		assertTrue(ApiSensorMapper.toSensor(new ApiResponse.Device("031234567890", 1L, false, m), "x", ZONE).isEmpty());
		assertTrue(ApiSensorMapper.toSensor(new ApiResponse.Device("031234567890", 1L, false, Map.of("t1", 1.0, "h", 2.0)), "x", ZONE)
				.isEmpty(), "no timestamp");
	}
}
