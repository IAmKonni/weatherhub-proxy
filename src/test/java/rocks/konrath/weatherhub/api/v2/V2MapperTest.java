package rocks.konrath.weatherhub.api.v2;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;

import org.junit.jupiter.api.Test;

import rocks.konrath.weatherhub.SensorDataPoint;
import rocks.konrath.weatherhub.SensorDataPointStream;
import rocks.konrath.weatherhub.SensorHistory;
import rocks.konrath.weatherhub.ThermalMultiSensor;

class V2MapperTest {

	private final V2Mapper mapper = new V2Mapper(ZoneId.of("Europe/Berlin"));

	@Test
	void timestampsCarryTheOffsetOfTheDate() {
		assertEquals("2022-09-23T09:24:26+02:00", mapper.time(LocalDateTime.of(2022, 9, 23, 9, 24, 26)));
		assertEquals("2022-12-23T09:24:26+01:00", mapper.time(LocalDateTime.of(2022, 12, 23, 9, 24, 26)));
		assertNull(mapper.time(null));
	}

	@Test
	void mapsMultiSensorChannels() {
		ThermalMultiSensor sensor = new ThermalMultiSensor();
		sensor.setId("X");
		sensor.setChannel(1, 22.8f, 60);
		sensor.setChannel(2, 23.1f, 46);
		sensor.setChannel(3, null, null);
		sensor.setChannel(4, 21.7f, 49);

		ThermalMultiSensorV2 v2 = assertInstanceOf(ThermalMultiSensorV2.class, mapper.sensor(sensor).orElseThrow());
		assertEquals("thermal-multi", v2.type());
		assertEquals(22.8f, v2.temperature());
		assertEquals(new ChannelV2(1, 23.1f, 46), v2.channels().get(0));
		assertEquals(new ChannelV2(2, null, null), v2.channels().get(1));
		assertEquals(new ChannelV2(3, 21.7f, 49), v2.channels().get(2));
	}

	@Test
	void normalizesMeasurementsAndUnits() {
		assertEquals("temperature", V2Mapper.measurement("Temperatur"));
		assertEquals("humidity", V2Mapper.measurement("Luftfeuchte"));
		assertEquals("rain", V2Mapper.measurement("Regen"));
		assertEquals("windgeschwindigkeit", V2Mapper.measurement("Windgeschwindigkeit"));
		assertEquals("boe-max", V2Mapper.measurement(" Böe (max) "));
		assertEquals("°C", V2Mapper.unit("C"));
		assertEquals("%", V2Mapper.unit("%"));
		assertEquals("", V2Mapper.unit(null));
	}

	@Test
	void mapsChannelCaptionsOfMultiSensorHistory() {
		SensorHistory history = new SensorHistory("X");
		for (String caption : new String[] { "Temp In", "Hum In", "Temp 2", "Hum 3" }) {
			SensorDataPointStream stream = new SensorDataPointStream(caption);
			stream.getValues().add(new SensorDataPoint(LocalDateTime.of(2022, 9, 23, 12, 0), 1f));
			history.getDataPointStreams().add(stream);
		}
		LocalDate day = LocalDate.of(2022, 9, 23);
		SensorHistoryV2 v2 = mapper.history(history, day, day);

		assertEquals("temperature", v2.series().get(0).measurement());
		assertNull(v2.series().get(0).channel());
		assertEquals("humidity", v2.series().get(1).measurement());
		assertEquals(2, v2.series().get(2).channel());
		assertEquals("humidity", v2.series().get(3).measurement());
		assertEquals(3, v2.series().get(3).channel());
		assertEquals(1, v2.series().get(3).values().size());
	}
}
