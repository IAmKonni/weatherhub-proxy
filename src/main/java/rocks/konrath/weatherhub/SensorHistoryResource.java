package rocks.konrath.weatherhub;

import static rocks.konrath.weatherhub.SensorResource.requireValidId;

import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;

import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

@Path("/sensorHistory")
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "Sensors v1 (deprecated)", description = "Original API, kept for compatibility. Use API v2 for new integrations.")
public class SensorHistoryResource {

	@Inject
	SensorService service;

	@GET
	@Deprecated
	@Operation(summary = "History of a sensor (deprecated, use API v2)")
	@Path("/{phoneId}/{sensorId}")
	public SensorHistory getSensorHistoryDataWithGivenPhoneIdAndSensorId(@PathParam("phoneId") String phoneId,
			@PathParam("sensorId") String sensorId) {
		requireValidId(phoneId, "phoneId");
		requireValidId(sensorId, "sensorId");
		return service.getSensorHistory(phoneId, sensorId);
	}
}
