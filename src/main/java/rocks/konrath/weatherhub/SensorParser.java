package rocks.konrath.weatherhub;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.jboss.logging.Logger;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

/**
 * Parses the HTML pages of measurements.mobile-alerts.eu into sensor objects.
 * <p>
 * Every sensor tile on the overview page ({@code div.sensor}) consists of a header with the
 * label ({@code div.sensor-header h3}) and a list of components ({@code div.sensor-component}),
 * each holding a caption ({@code h5}) and a value ({@code h4}). The tile is read via this DOM
 * structure into a caption/value map, so labels may contain spaces and the order of the
 * components does not matter.
 * <p>
 * Stateless and thread-safe. Skipped tiles (unknown sensor type, missing id or timestamp) are counted in
 * {@code weatherhub_parser_skipped_tiles_total}; a rising value usually means the portal changed its HTML.
 */
@ApplicationScoped
public class SensorParser {

	private static final Logger LOG = Logger.getLogger(SensorParser.class);

	static final DateTimeFormatter TIMESTAMP_FORMAT = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm:ss");

	/** Captions of the sensor components on the (German) portal page. */
	static final String ID = "ID";
	static final String TIMESTAMP = "Zeitpunkt";
	static final String TEMPERATURE = "Temperatur";
	static final String HUMIDITY = "Luftfeuchte";
	static final String RAIN = "Regen";
	static final String TEMP_IN = "Temp In";
	static final String HUM_IN = "Hum In";

	private static final Pattern NUMBER = Pattern.compile("^-?\\d+(?:[.,]\\d+)?");
	private static final Pattern HISTORY_TITLE = Pattern.compile("^(.+?)\\s+Messungen\\b");
	private static final Pattern VALUE_WITH_UNIT = Pattern.compile("(-?\\d+(?:[.,]\\d+)?) ?(.*)");

	private final Counter skippedTiles;

	/** For tests and the CDI client proxy; metrics go to a private registry. */
	public SensorParser() {
		this(new SimpleMeterRegistry());
	}

	@Inject
	public SensorParser(MeterRegistry registry) {
		skippedTiles = Counter.builder("weatherhub.parser.skipped.tiles")
				.description("Sensor tiles of the overview page that could not be parsed")
				.register(registry);
	}

	/**
	 * Parses all sensor tiles ({@code div.sensor}) of the overview page.
	 */
	public Set<Sensor> parseAllSensorData(String html) {
		Set<Sensor> result = new LinkedHashSet<>();
		Document document = Jsoup.parse(html);

		for (Element tile : document.select("div.sensor")) {
			Optional<Sensor> sensor = parseSensor(readLabel(tile), readComponents(tile));
			if (sensor.isPresent()) {
				result.add(sensor.get());
				LOG.debug(sensor.get());
			} else {
				skippedTiles.increment();
				LOG.debugf("Unsupported sensor tile: %s", tile.text());
			}
		}
		return result;
	}

	private static String readLabel(Element tile) {
		Element header = tile.selectFirst("div.sensor-header h3");
		if (header == null) {
			header = tile.selectFirst("div.sensor-header");
		}
		if (header == null) {
			header = tile.selectFirst("h3");
		}
		return header == null ? "" : header.text().trim();
	}

	/**
	 * Removes the sensor id from a label (the portal may show it next to the name, e.g.
	 * {@code "Außen ID 0305E29CC32E"} or {@code "Außen (0305E29CC32E)"}). A label that consists only of
	 * the id is kept.
	 */
	static String cleanLabel(String label, String id) {
		if (label == null || id == null || id.isBlank()) {
			return label == null ? "" : label;
		}
		if (!label.toUpperCase(Locale.ROOT).contains(id.toUpperCase(Locale.ROOT))) {
			return label;
		}
		String cleaned = label
				.replaceAll("(?i)[\\s(\\[,:;|/-]*\\bID\\b[\\s:#]*" + Pattern.quote(id) + "[\\s)\\]]*", " ")
				.replaceAll("(?i)[(\\[]\\s*" + Pattern.quote(id) + "\\s*[)\\]]", " ")
				.replaceAll("(?i)(^|\\s)" + Pattern.quote(id) + "(?=\\s|$)", " ")
				.replaceAll("\\s+", " ")
				.replaceAll("[\\s,:;|/-]+$", "")
				.trim();
		return cleaned.isEmpty() ? label.trim() : cleaned;
	}

	/** Caption ({@code h5}) to value ({@code h4}) of all components of a tile, in page order. */
	private static Map<String, String> readComponents(Element tile) {
		Map<String, String> components = new LinkedHashMap<>();
		for (Element component : tile.select("div.sensor-component")) {
			Element caption = component.selectFirst("h5");
			Element value = component.selectFirst("h4");
			if (caption != null && value != null) {
				components.putIfAbsent(caption.text().trim(), value.text().trim());
			}
		}
		return components;
	}

	/**
	 * Builds a sensor from the label and the caption/value pairs of a tile.
	 * Tiles without id or with a missing/unparsable timestamp and unknown sensor types are skipped.
	 */
	Optional<Sensor> parseSensor(String label, Map<String, String> components) {
		Sensor sensor;
		if (components.containsKey(TEMP_IN)) {
			sensor = multiSensor(label, components);
		} else if (components.containsKey(TEMPERATURE)) {
			sensor = thermalSensor(label, components);
		} else if (components.containsKey(RAIN)) {
			sensor = rainSensor(label, components);
		} else {
			return Optional.empty();
		}
		return fillHeader(sensor, label, components) ? Optional.of(sensor) : Optional.empty();
	}

	private static Sensor multiSensor(String label, Map<String, String> c) {
		ThermalMultiSensor sensor = new ThermalMultiSensor();
		sensor.setChannel(1, parseFloat(c.get(TEMP_IN), label, TEMP_IN), parseInt(c.get(HUM_IN), label, HUM_IN));
		for (int channel = 2; channel <= 4; channel++) {
			String temp = "Temp " + (channel - 1);
			String hum = "Hum " + (channel - 1);
			sensor.setChannel(channel, parseFloat(c.get(temp), label, temp), parseInt(c.get(hum), label, hum));
		}
		return sensor;
	}

	private static Sensor thermalSensor(String label, Map<String, String> c) {
		ThermalSensor sensor = new ThermalSensor();
		sensor.setTemperature(parseFloat(c.get(TEMPERATURE), label, TEMPERATURE));
		sensor.setHumidity(parseInt(c.get(HUMIDITY), label, HUMIDITY));
		return sensor;
	}

	private static Sensor rainSensor(String label, Map<String, String> c) {
		RainSensor sensor = new RainSensor();
		sensor.setRainfall(parseFloat(c.get(RAIN), label, RAIN));
		return sensor;
	}

	private static boolean fillHeader(Sensor sensor, String label, Map<String, String> c) {
		String id = c.getOrDefault(ID, "");
		if (id.isBlank()) {
			return false;
		}
		sensor.setLabel(cleanLabel(label, id));
		sensor.setId(id);
		String timestamp = c.get(TIMESTAMP);
		if (timestamp == null) {
			LOG.warnf("Sensor %s (%s) has no timestamp", id, label);
			return false;
		}
		try {
			sensor.setTime(LocalDateTime.parse(timestamp, TIMESTAMP_FORMAT));
			return true;
		} catch (DateTimeParseException e) {
			LOG.warnf("Sensor %s (%s) has an unparsable timestamp: %s", id, label, timestamp);
			return false;
		}
	}

	/**
	 * Parses the leading (German) decimal number of a value like {@code "-6,5 C"}.
	 * Missing values and values without data ({@code "---"}) yield {@code null}.
	 */
	static Float parseFloat(String raw, String label, String what) {
		if (raw == null) {
			return null;
		}
		Matcher m = NUMBER.matcher(raw.trim());
		if (!m.find()) {
			LOG.debugf("Sensor %s delivers no %s: %s", label, what, raw);
			return null;
		}
		return Float.parseFloat(m.group().replace(',', '.'));
	}

	/** Like {@link #parseFloat}, rounded to an integer (e.g. humidity {@code "87%"}). */
	static Integer parseInt(String raw, String label, String what) {
		Float value = parseFloat(raw, label, what);
		return value == null ? null : Math.round(value);
	}

	/**
	 * Parses the measurement detail page ({@code /Home/MeasurementDetails}) into the given history.
	 */
	public SensorHistory parseSensorHistoryData(String html, SensorHistory history) {
		Document document = Jsoup.parse(html);

		history.setLabel(firstGroup(HISTORY_TITLE, document.select("h3").text().trim()).orElse(""));

		List<SensorDataPointStream> streams = history.getDataPointStreams();
		for (Element caption : document.select("table.table-striped thead tr th.measurement")) {
			streams.add(new SensorDataPointStream(caption.text()));
		}

		for (Element row : document.select("table.table-striped tbody tr")) {
			LocalDateTime time;
			try {
				time = LocalDateTime.parse(row.select("td.timestamp").text(), TIMESTAMP_FORMAT);
			} catch (DateTimeParseException e) {
				LOG.debugf("Skipping history row without valid timestamp: %s", row.text());
				continue;
			}

			Elements cells = row.select("td.measurement");
			for (int i = 0; i < cells.size() && i < streams.size(); i++) {
				addDataPoint(streams.get(i), time, cells.get(i).text());
			}
		}
		return history;
	}

	private static void addDataPoint(SensorDataPointStream stream, LocalDateTime time, String cellText) {
		Matcher m = VALUE_WITH_UNIT.matcher(cellText.trim());
		if (!m.matches()) {
			LOG.debugf("Skipping unparsable value '%s' of %s", cellText, stream.getName());
			return;
		}
		stream.getValues().add(new SensorDataPoint(time, Float.parseFloat(m.group(1).replace(',', '.'))));
		if (stream.getUnit().isBlank()) {
			stream.setUnit(m.group(2).trim());
		}
	}

	private static Optional<String> firstGroup(Pattern pattern, String input) {
		Matcher m = pattern.matcher(input);
		return m.find() ? Optional.of(m.group(1)) : Optional.empty();
	}
}
