package rocks.konrath.weatherhub.api.v2;

import java.util.List;

import org.eclipse.microprofile.openapi.annotations.media.Schema;

import io.quarkus.runtime.annotations.RegisterForReflection;

@RegisterForReflection
@Schema(name = "SensorHistoryV2", description = "Measurement history of one sensor")
public record SensorHistoryV2(
		@Schema(description = "Sensor id", example = "0305E29CC32E") String id,
		@Schema(description = "Name of the sensor in the app", example = "Außen") String label,
		@Schema(description = "First day of the period (inclusive)", format = "date", example = "2022-09-19") String from,
		@Schema(description = "Last day of the period (inclusive)", format = "date", example = "2022-09-23") String to,
		@Schema(description = "One series per measurement") List<SeriesV2> series) {
}
