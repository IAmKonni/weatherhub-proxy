package rocks.konrath.weatherhub.api.v2;

import org.eclipse.microprofile.openapi.annotations.media.Schema;

import io.quarkus.runtime.annotations.RegisterForReflection;

@RegisterForReflection
@Schema(name = "DataPointV2", description = "A single value at a point in time")
public record DataPointV2(
		@Schema(description = "Time of the measurement (ISO-8601 with offset)", format = "date-time", example = "2022-09-23T09:24:26+02:00") String time,
		@Schema(description = "Measured value in the unit of the series", example = "6.5") float value) {
}
