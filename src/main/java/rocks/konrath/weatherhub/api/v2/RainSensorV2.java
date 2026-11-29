package rocks.konrath.weatherhub.api.v2;

import org.eclipse.microprofile.openapi.annotations.media.Schema;

import io.quarkus.runtime.annotations.RegisterForReflection;

@RegisterForReflection
@Schema(name = "RainSensorV2", description = "Rain gauge")
public record RainSensorV2(
		@Schema(description = "Sensor id", example = "085148DB8CA0") String id,
		@Schema(description = "Sensor type", enumeration = TYPE, example = TYPE) String type,
		@Schema(description = "Name of the sensor in the app", example = "Regensensor") String label,
		@Schema(description = "Time of the measurement (ISO-8601 with offset)", format = "date-time", example = "2022-09-22T14:13:16+02:00") String time,
		@Schema(description = "true if the sensor reports a low battery; null if unknown (values from the portal)") Boolean lowBattery,
		@Schema(description = "When the sensor last transmitted, also without a new measurement (ISO-8601 with offset); null if unknown", format = "date-time", example = "2022-09-23T09:25:03+02:00") String lastSeen,
		@Schema(description = "Rainfall in mm of a recent period as shown by the portal; null if no value", example = "0.5") Float rainfall,
		@Schema(description = "Accumulated rain in mm since the last reset of the sensor (REST API); null if unknown", example = "28.122") Float rainTotal)
		implements SensorV2 {

	public static final String TYPE = "rain";
}
