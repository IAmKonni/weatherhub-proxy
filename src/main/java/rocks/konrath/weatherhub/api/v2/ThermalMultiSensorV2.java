package rocks.konrath.weatherhub.api.v2;

import java.util.List;

import org.eclipse.microprofile.openapi.annotations.media.Schema;

import io.quarkus.runtime.annotations.RegisterForReflection;

@RegisterForReflection
@Schema(name = "ThermalMultiSensorV2", description = "Base station with indoor values and up to three external channels")
public record ThermalMultiSensorV2(
		@Schema(description = "Sensor id", example = "115CCE323FAD") String id,
		@Schema(description = "Sensor type", enumeration = TYPE, example = TYPE) String type,
		@Schema(description = "Name of the sensor in the app", example = "Wohnen") String label,
		@Schema(description = "Time of the measurement (ISO-8601 with offset)", format = "date-time", example = "2022-09-23T09:23:45+02:00") String time,
		@Schema(description = "true if the sensor reports a low battery; null if unknown (values from the portal)") Boolean lowBattery,
		@Schema(description = "When the sensor last transmitted, also without a new measurement (ISO-8601 with offset); null if unknown", format = "date-time", example = "2022-09-23T09:25:03+02:00") String lastSeen,
		@Schema(description = "Indoor temperature in °C; null if no value", example = "22.8") Float temperature,
		@Schema(description = "Indoor relative humidity in %; null if no value", example = "60") Integer humidity,
		@Schema(description = "External channels") List<ChannelV2> channels)
		implements SensorV2 {

	public static final String TYPE = "thermal-multi";
}
