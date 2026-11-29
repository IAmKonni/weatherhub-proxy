package rocks.konrath.weatherhub.api.v2;

import java.text.Normalizer;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import rocks.konrath.weatherhub.RainSensor;
import rocks.konrath.weatherhub.Sensor;
import rocks.konrath.weatherhub.SensorDataPointStream;
import rocks.konrath.weatherhub.SensorHistory;
import rocks.konrath.weatherhub.ThermalMultiSensor;
import rocks.konrath.weatherhub.ThermalSensor;

/**
 * Maps the internal sensor model to the API v2 representation. Portal times are local times of the
 * configured zone and are returned as ISO-8601 with offset.
 */
final class V2Mapper {

	private static final Pattern CHANNEL_CAPTION = Pattern.compile("(?i)(temp|hum)\\s+(in|\\d)");

	private final ZoneId zone;

	V2Mapper(ZoneId zone) {
		this.zone = zone;
	}

	String time(LocalDateTime time) {
		return time == null ? null : time.atZone(zone).toOffsetDateTime().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
	}

	Optional<SensorV2> sensor(Sensor sensor) {
		if (sensor instanceof ThermalMultiSensor m) {
			return Optional.of(new ThermalMultiSensorV2(m.getId(), ThermalMultiSensorV2.TYPE, m.getLabel(), time(m.getTime()),
					m.getLowBattery(), time(m.getLastSeen()), m.getTemperature(), m.getHumidity(),
					List.of(new ChannelV2(1, m.getTemperature2(), m.getHumidity2()),
							new ChannelV2(2, m.getTemperature3(), m.getHumidity3()),
							new ChannelV2(3, m.getTemperature4(), m.getHumidity4()))));
		}
		if (sensor instanceof ThermalSensor t) {
			return Optional.of(new ThermalSensorV2(t.getId(), ThermalSensorV2.TYPE, t.getLabel(), time(t.getTime()),
					t.getLowBattery(), time(t.getLastSeen()), t.getTemperature(), t.getHumidity()));
		}
		if (sensor instanceof RainSensor r) {
			return Optional.of(new RainSensorV2(r.getId(), RainSensorV2.TYPE, r.getLabel(), time(r.getTime()),
					r.getLowBattery(), time(r.getLastSeen()), r.getRainfall(), r.getRainTotal()));
		}
		return Optional.empty();
	}

	/** History restricted to the days {@code [from, to]}. */
	SensorHistoryV2 history(SensorHistory history, LocalDate from, LocalDate to) {
		LocalDateTime start = from.atStartOfDay();
		LocalDateTime end = to.plusDays(1).atStartOfDay();
		List<SeriesV2> series = history.getDataPointStreams().stream()
				.map(stream -> series(stream, start, end))
				.toList();
		return new SensorHistoryV2(history.getId(), history.getLabel(), from.toString(), to.toString(), series);
	}

	private SeriesV2 series(SensorDataPointStream stream, LocalDateTime start, LocalDateTime end) {
		String name = stream.getName();
		String measurement = measurement(name);
		Integer channel = null;
		Matcher m = CHANNEL_CAPTION.matcher(name.trim());
		if (m.matches()) {
			measurement = m.group(1).equalsIgnoreCase("temp") ? "temperature" : "humidity";
			channel = m.group(2).equalsIgnoreCase("in") ? null : Integer.valueOf(m.group(2));
		}
		List<DataPointV2> values = stream.getValues().stream()
				.filter(p -> !p.time().isBefore(start) && p.time().isBefore(end))
				.map(p -> new DataPointV2(time(p.time()), p.value()))
				.toList();
		return new SeriesV2(measurement, channel, unit(stream.getUnit()), name, values);
	}

	static String measurement(String caption) {
		return switch (caption.trim().toLowerCase(Locale.ROOT)) {
			case "temperatur", "temperature" -> "temperature";
			case "luftfeuchte", "luftfeuchtigkeit", "humidity" -> "humidity";
			case "regen", "rain" -> "rain";
			default -> Normalizer.normalize(caption, Normalizer.Form.NFD)
					.replaceAll("\\p{M}", "")
					.toLowerCase(Locale.ROOT)
					.replaceAll("[^a-z0-9]+", "-")
					.replaceAll("^-|-$", "");
		};
	}

	static String unit(String unit) {
		String u = unit == null ? "" : unit.trim();
		return switch (u) {
			case "C", "°C" -> "°C";
			default -> u;
		};
	}
}
