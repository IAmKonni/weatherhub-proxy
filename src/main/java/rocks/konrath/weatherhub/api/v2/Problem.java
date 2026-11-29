package rocks.konrath.weatherhub.api.v2;

import org.eclipse.microprofile.openapi.annotations.media.Schema;

import com.fasterxml.jackson.annotation.JsonInclude;

import io.quarkus.runtime.annotations.RegisterForReflection;

/** Error response according to RFC 9457 (Problem Details for HTTP APIs). */
@RegisterForReflection
@JsonInclude(JsonInclude.Include.NON_NULL)
@Schema(name = "Problem", description = "Error response according to RFC 9457 (media type application/problem+json)")
public record Problem(
		@Schema(description = "Problem type", example = "about:blank") String type,
		@Schema(description = "Short summary", example = "Bad Gateway") String title,
		@Schema(description = "HTTP status code", example = "502") int status,
		@Schema(description = "Explanation of this occurrence", example = "The Mobile Alerts portal is unavailable") String detail,
		@Schema(description = "Request path", example = "/api/v2/phones/123456789012/sensors") String instance) {

	public static final String MEDIA_TYPE = "application/problem+json";
}
