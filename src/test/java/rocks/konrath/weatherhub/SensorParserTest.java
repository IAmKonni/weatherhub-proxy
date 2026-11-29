package rocks.konrath.weatherhub;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

class SensorParserTest {

	private final SensorParser parser = new SensorParser();

	private Map<String, Sensor> parseOverview() {
		return parser.parseAllSensorData(TestResources.read("overview.html")).stream()
				.collect(Collectors.toMap(Sensor::getId, Function.identity()));
	}

	@Test
	void parsesAllSupportedSensorsAndSkipsUnknownOnes() {
		Map<String, Sensor> sensors = parseOverview();
		assertEquals(4, sensors.size());
		assertTrue(sensors.keySet().containsAll(List.of("0305E29CC32E", "0320B7FB6650", "085148DB8CA0", "115CCE323FAD")));
	}

	@Test
	void parsesThermalSensorIncludingNegativeTemperature() {
		ThermalSensor sensor = assertInstanceOf(ThermalSensor.class, parseOverview().get("0305E29CC32E"));
		assertEquals("Außen", sensor.getLabel());
		assertEquals(LocalDateTime.of(2022, 9, 23, 9, 24, 26), sensor.getTime());
		assertEquals(-6.5f, sensor.getTemperature());
		assertEquals(87, sensor.getHumidity());
		assertEquals("rocks.konrath.weatherhub.ThermalSensor", sensor.getSensorClass());
	}

	@Test
	void sensorWithoutDataYieldsNull() {
		ThermalSensor sensor = assertInstanceOf(ThermalSensor.class, parseOverview().get("0320B7FB6650"));
		assertNull(sensor.getTemperature());
		assertNull(sensor.getHumidity());
	}

	private static String tile(String label, String... captionsAndValues) {
		StringBuilder html = new StringBuilder("<div class=\"sensor\"><div class=\"sensor-header\"><h3><a href=\"#\">")
				.append(label).append("</a></h3></div>");
		for (int i = 0; i < captionsAndValues.length; i += 2) {
			html.append("<div class=\"sensor-component\"><h5>").append(captionsAndValues[i])
					.append("</h5><h4>").append(captionsAndValues[i + 1]).append("</h4></div>");
		}
		return html.append("</div>").toString();
	}

	@Test
	void keepsLabelsWithSpacesAndUmlauts() {
		Sensor sensor = parser.parseAllSensorData(tile("Wohnzimmer oben (Süd)",
				"ID", "0305E29CC32E", "Zeitpunkt", "23.09.2022 09:24:26",
				"Temperatur", "21,5 C", "Luftfeuchte", "50%")).iterator().next();
		assertEquals("Wohnzimmer oben (Süd)", sensor.getLabel());
		assertEquals(21.5f, assertInstanceOf(ThermalSensor.class, sensor).getTemperature());
	}

	@Test
	void labelDoesNotContainTheSensorId() {
		String html = "<div class=\"sensor\"><div class=\"sensor-header\"><h3><a href=\"#\">Außen</a></h3>"
				+ "<span>ID 0305E29CC32E</span></div>"
				+ "<div class=\"sensor-component\"><h5>ID</h5><h4>0305E29CC32E</h4></div>"
				+ "<div class=\"sensor-component\"><h5>Zeitpunkt</h5><h4>23.09.2022 09:24:26</h4></div>"
				+ "<div class=\"sensor-component\"><h5>Temperatur</h5><h4>1,0 C</h4></div></div>";
		assertEquals("Außen", parser.parseAllSensorData(html).iterator().next().getLabel());
	}

	@Test
	void removesSensorIdFromLabelText() {
		assertEquals("Außen", SensorParser.cleanLabel("Außen ID 0305E29CC32E", "0305E29CC32E"));
		assertEquals("Außen", SensorParser.cleanLabel("Außen (0305E29CC32E)", "0305E29CC32E"));
		assertEquals("Außen", SensorParser.cleanLabel("Außen 0305e29cc32e", "0305E29CC32E"));
		assertEquals("Außen", SensorParser.cleanLabel("Außen - ID: 0305E29CC32E", "0305E29CC32E"));
		assertEquals("Garten-Süd", SensorParser.cleanLabel("Garten-Süd", "0305E29CC32E"));
		assertEquals("0305E29CC32E", SensorParser.cleanLabel("0305E29CC32E", "0305E29CC32E"));
	}

	@Test
	void componentOrderDoesNotMatter() {
		ThermalSensor sensor = assertInstanceOf(ThermalSensor.class, parser.parseAllSensorData(tile("Keller",
				"Luftfeuchte", "61%", "Temperatur", "12,3 °C",
				"Zeitpunkt", "23.09.2022 09:24:26", "ID", "0305E29CC32E")).iterator().next());
		assertEquals("0305E29CC32E", sensor.getId());
		assertEquals(12.3f, sensor.getTemperature());
		assertEquals(61, sensor.getHumidity());
	}

	@Test
	void temperatureOnlySensorHasNoHumidity() {
		ThermalSensor sensor = assertInstanceOf(ThermalSensor.class, parser.parseAllSensorData(tile("Kühlschrank",
				"ID", "0205E29CC32E", "Zeitpunkt", "23.09.2022 09:24:26", "Temperatur", "4,1 C")).iterator().next());
		assertEquals(4.1f, sensor.getTemperature());
		assertNull(sensor.getHumidity());
	}

	@Test
	void skipsTilesWithoutIdOrTimestamp() {
		assertTrue(parser.parseAllSensorData(
				tile("Ohne ID", "Zeitpunkt", "23.09.2022 09:24:26", "Temperatur", "4,1 C")
						+ tile("Ohne Zeit", "ID", "0205E29CC32E", "Temperatur", "4,1 C")
						+ tile("Kaputte Zeit", "ID", "0205E29CC32F", "Zeitpunkt", "gestern", "Temperatur", "4,1 C"))
				.isEmpty());
	}

	@Test
	void parsesRainSensor() {
		RainSensor sensor = assertInstanceOf(RainSensor.class, parseOverview().get("085148DB8CA0"));
		assertEquals("Regensensor", sensor.getLabel());
		assertEquals(0.5f, sensor.getRainfall());
	}

	@Test
	void parsesMultiSensor() {
		ThermalMultiSensor sensor = assertInstanceOf(ThermalMultiSensor.class, parseOverview().get("115CCE323FAD"));
		assertEquals("Wohnen", sensor.getLabel());
		assertEquals(22.8f, sensor.getTemperature());
		assertEquals(60, sensor.getHumidity());
		assertEquals(23.1f, sensor.getTemperature2());
		assertEquals(46, sensor.getHumidity2());
		assertEquals(22.7f, sensor.getTemperature3());
		assertEquals(59, sensor.getHumidity3());
		assertEquals(21.7f, sensor.getTemperature4());
		assertEquals(49, sensor.getHumidity4());
	}

	@Test
	void emptyPageYieldsNoSensors() {
		assertTrue(parser.parseAllSensorData("").isEmpty());
	}

	@Test
	void parsesHistory() {
		SensorHistory history = parser.parseSensorHistoryData(TestResources.read("history.html"),
				new SensorHistory("0305E29CC32E"));

		assertEquals("0305E29CC32E", history.getId());
		assertEquals("Außen", history.getLabel());
		assertEquals(2, history.getDataPointStreams().size());

		SensorDataPointStream temperature = history.getDataPointStreams().get(0);
		assertEquals("Temperatur", temperature.getName());
		assertEquals("C", temperature.getUnit());
		assertEquals(List.of(
				new SensorDataPoint(LocalDateTime.of(2022, 9, 23, 9, 24, 26), -6.5f),
				new SensorDataPoint(LocalDateTime.of(2022, 9, 23, 9, 17, 26), 7.1f)),
				temperature.getValues());

		SensorDataPointStream humidity = history.getDataPointStreams().get(1);
		assertEquals("Luftfeuchte", humidity.getName());
		assertEquals("%", humidity.getUnit());
		assertEquals(1, humidity.getValues().size(), "unparsable values are skipped");
	}

	@Test
	void historyLabelMayContainSpaces() {
		SensorHistory history = parser.parseSensorHistoryData("<h3>Wohnzimmer oben Messungen</h3>", new SensorHistory("X"));
		assertEquals("Wohnzimmer oben", history.getLabel());
	}

	@Test
	void emptyHistoryPageYieldsEmptyHistory() {
		SensorHistory history = parser.parseSensorHistoryData("", new SensorHistory("X"));
		assertEquals("", history.getLabel());
		assertTrue(history.getDataPointStreams().isEmpty());
	}
}
