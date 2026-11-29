package rocks.konrath.weatherhub.api.v2;

import org.eclipse.microprofile.openapi.annotations.media.Schema;

import io.quarkus.runtime.annotations.RegisterForReflection;

@RegisterForReflection
@Schema(name = "ChannelV2", description = "External channel of a multi sensor")
public record ChannelV2(
		@Schema(description = "Channel number (1 to 3)", example = "1") int channel,
		@Schema(description = "Temperature in °C; null if the channel delivers no value", example = "23.1") Float temperature,
		@Schema(description = "Relative humidity in %; null if the channel delivers no value", example = "46") Integer humidity) {
}
