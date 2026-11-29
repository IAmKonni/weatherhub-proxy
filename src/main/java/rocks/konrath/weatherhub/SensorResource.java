package rocks.konrath.weatherhub;

import java.util.Set;
import java.util.regex.Pattern;

import jakarta.inject.Inject;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;

import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

@Path("/sensor")
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "Sensors v1 (deprecated)", description = "Original API, kept for compatibility. Use API v2 for new integrations.")
public class SensorResource {

	/** Phone and sensor ids are plain alphanumeric strings. */
	static final Pattern ID_PATTERN = Pattern.compile("[A-Za-z0-9]{1,64}");

	@Inject
	SensorService service;

	@GET
	@Deprecated
	@Operation(summary = "List all sensors of a phone id (deprecated, use API v2)")
	@Path("/all/{phoneId}")
	public Set<Sensor> getSensorDataWithGivenPhoneId(@PathParam("phoneId") String phoneId) {
		requireValidId(phoneId, "phoneId");
		return service.getSensors(phoneId);
	}

	static void requireValidId(String value, String name) {
		if (value == null || !ID_PATTERN.matcher(value).matches()) {
			throw new BadRequestException("Invalid " + name);
		}
	}
}
