package rocks.konrath.weatherhub.api.v2;

import org.eclipse.microprofile.openapi.annotations.media.Schema;

import io.quarkus.runtime.annotations.RegisterForReflection;

@RegisterForReflection
@Schema(name = "ThermalSensorV2", description = "Temperature (and humidity) sensor")
public record ThermalSensorV2(
		@Schema(description = "Sensor id", example = "0305E29CC32E") String id,
		@Schema(description = "Sensor type", enumeration = TYPE, example = TYPE) String type,
		@Schema(description = "Name of the sensor in the app", example = "Wohnzimmer oben") String label,
		@Schema(description = "Time of the measurement (ISO-8601 with offset)", format = "date-time", example = "2022-09-23T09:24:26+02:00") String time,
		@Schema(description = "true if the sensor reports a low battery; null if unknown (values from the portal)") Boolean lowBattery,
		@Schema(description = "When the sensor last transmitted, also without a new measurement (ISO-8601 with offset); null if unknown", format = "date-time", example = "2022-09-23T09:25:03+02:00") String lastSeen,
		@Schema(description = "Temperature in °C; null if the sensor delivers no value", example = "21.4") Float temperature,
		@Schema(description = "Relative humidity in %; null if not measured or no value", example = "54") Integer humidity)
		implements SensorV2 {

	public static final String TYPE = "thermal";
}
