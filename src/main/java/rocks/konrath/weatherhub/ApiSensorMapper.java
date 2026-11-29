package rocks.konrath.weatherhub;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Converts measurements of the official REST API into the sensor model.
 * <p>
 * The sensor type is the first byte of the sensor id (e.g. {@code 03…} = ID03). Only types whose values fit
 * the model are converted; for all others (and sensors without measurement) the portal is used.
 */
final class ApiSensorMapper {

	/** Special values of the API: sensor not connected, measurement out of range. */
	static final double NOT_CONNECTED = 43530;
	static final double OUT_OF_RANGE = 65295;

	private ApiSensorMapper() {
	}

	static Optional<Sensor> toSensor(ApiResponse.Device device, String label, ZoneId zone) {
		Map<String, Object> m = device.measurement();
		if (m == null || device.deviceid() == null || device.deviceid().length() < 2) {
			return Optional.empty();
		}
		Double ts = number(m, "ts");
		if (ts == null) {
			return Optional.empty();
		}

		Sensor sensor;
		switch (device.deviceid().substring(0, 2).toUpperCase(Locale.ROOT)) {
			// temperature only (ID01/ID0F with optional cable sensor, which is not mapped)
			case "01", "02", "0A", "0F", "20" -> {
				if (!m.containsKey("t1")) {
					return Optional.empty();
				}
				sensor = thermal(value(m, "t1"), null);
			}
			// temperature and humidity (additional cable/external values or averages are not mapped)
			case "03", "04", "05", "06", "07", "09", "0E", "12", "18" -> {
				if (!m.containsKey("t1") || !m.containsKey("h")) {
					return Optional.empty();
				}
				sensor = thermal(value(m, "t1"), humidity(m, "h"));
			}
			case "08" -> {
				if (!m.containsKey("r")) {
					return Optional.empty();
				}
				// "r" is the accumulated rain since the last reset; the portal's "rainfall" (recent period) is
				// added by the caller from the portal values.
				RainSensor rain = new RainSensor();
				rain.setRainTotal(toFloat(value(m, "r")));
				sensor = rain;
			}
			case "11" -> {
				if (!m.containsKey("t1")) {
					return Optional.empty();
				}
				ThermalMultiSensor multi = new ThermalMultiSensor();
				for (int channel = 1; channel <= 4; channel++) {
					multi.setChannel(channel, toFloat(value(m, "t" + channel)), humidity(m, "h" + channel));
				}
				sensor = multi;
			}
			default -> {
				return Optional.empty();
			}
		}

		sensor.setId(device.deviceid().toUpperCase(Locale.ROOT));
		sensor.setLabel(label);
		sensor.setTime(toTime(ts, zone));
		sensor.setLastSeen(device.lastseen() == null ? null : toTime(device.lastseen().doubleValue(), zone));
		sensor.setLowBattery(device.lowbattery() != null ? device.lowbattery() : bool(m, "lb"));
		sensor.setSource(Sensor.SOURCE_API);
		return Optional.of(sensor);
	}

	private static ThermalSensor thermal(Double temperature, Integer humidity) {
		ThermalSensor sensor = new ThermalSensor();
		sensor.setTemperature(toFloat(temperature));
		sensor.setHumidity(humidity);
		return sensor;
	}

	private static LocalDateTime toTime(double epochSeconds, ZoneId zone) {
		return LocalDateTime.ofInstant(Instant.ofEpochSecond((long) epochSeconds), zone);
	}

	private static Double number(Map<String, Object> m, String key) {
		return m.get(key) instanceof Number n ? n.doubleValue() : null;
	}

	/** A measured value; {@code null} if missing, not connected or out of range. */
	static Double value(Map<String, Object> m, String key) {
		Double v = number(m, key);
		return v == null || v == NOT_CONNECTED || v == OUT_OF_RANGE ? null : v;
	}

	private static Integer humidity(Map<String, Object> m, String key) {
		Double v = value(m, key);
		return v == null ? null : (int) Math.round(v);
	}

	private static Float toFloat(Double v) {
		return v == null ? null : v.floatValue();
	}

	private static Boolean bool(Map<String, Object> m, String key) {
		return m.get(key) instanceof Boolean b ? b : null;
	}
}
