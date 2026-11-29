package rocks.konrath.weatherhub.api.v2;

import java.util.List;

import org.eclipse.microprofile.openapi.annotations.media.Schema;

import io.quarkus.runtime.annotations.RegisterForReflection;

@RegisterForReflection
@Schema(name = "SeriesV2", description = "All values of one measurement of a sensor, newest first as delivered by the portal")
public record SeriesV2(
		@Schema(description = "Measurement: temperature, humidity, rain or a slug of the portal caption for unknown ones", example = "temperature") String measurement,
		@Schema(description = "Channel of a multi sensor (1 to 3); null for the main/indoor value") Integer channel,
		@Schema(description = "Unit", example = "°C") String unit,
		@Schema(description = "Original caption on the portal", example = "Temperatur") String name,
		@Schema(description = "Values") List<DataPointV2> values) {
}
