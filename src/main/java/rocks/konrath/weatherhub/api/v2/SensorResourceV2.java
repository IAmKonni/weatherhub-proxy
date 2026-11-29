package rocks.konrath.weatherhub.api.v2;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

import jakarta.annotation.PostConstruct;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriInfo;

import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.eclipse.microprofile.faulttolerance.exceptions.CircuitBreakerOpenException;
import org.eclipse.microprofile.faulttolerance.exceptions.FaultToleranceException;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.enums.SchemaType;
import org.eclipse.microprofile.openapi.annotations.headers.Header;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.parameters.Parameter;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import org.jboss.logging.Logger;
import org.jboss.resteasy.reactive.RestResponse;
import org.jboss.resteasy.reactive.server.ServerExceptionMapper;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import rocks.konrath.weatherhub.Sensor;
import rocks.konrath.weatherhub.SensorHistory;
import rocks.konrath.weatherhub.SensorService;
import rocks.konrath.weatherhub.WeatherhubException;
import rocks.konrath.weatherhub.WeatherhubTimeoutException;

/**
 * API v2: resource-oriented paths, sensor type instead of Java class name, timestamps with offset and
 * real error codes as RFC 9457 problem details.
 * <p>
 * Successful responses carry an {@code Age} header (seconds since the data was fetched from the portal)
 * and {@code X-Weatherhub-Stale: true} if the portal is unavailable and older data is served.
 */
@Path("/api/v2/phones/{phoneId}/sensors")
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "Sensors v2", description = "Current values and history of Mobile Alerts / WeatherHub sensors")
public class SensorResourceV2 {

	private static final Logger LOG = Logger.getLogger(SensorResourceV2.class);

	static final Pattern ID_PATTERN = Pattern.compile("[A-Za-z0-9]{1,64}");
	static final int DEFAULT_HISTORY_DAYS = 5;
	static final int MAX_HISTORY_DAYS = 31;
	static final String STALE_HEADER = "X-Weatherhub-Stale";

	@Inject
	SensorService service;

	@Inject
	ObjectMapper objectMapper;

	@ConfigProperty(name = "weatherhub.zone", defaultValue = "Europe/Berlin")
	String zone;

	Clock clock = Clock.systemUTC();

	private V2Mapper mapper;

	@PostConstruct
	void init() {
		mapper = new V2Mapper(ZoneId.of(zone));
	}

	@GET
	@Operation(summary = "List all sensors of a phone id")
	@APIResponse(responseCode = "200", description = "Sensors with their latest measurement",
			headers = { @Header(name = "Age", description = "Seconds since the data was fetched from the portal", schema = @Schema(type = SchemaType.INTEGER)),
					@Header(name = STALE_HEADER, description = "`true` if the portal is unavailable and older data is served", schema = @Schema(type = SchemaType.BOOLEAN)) },
			content = @Content(mediaType = MediaType.APPLICATION_JSON, schema = @Schema(type = SchemaType.ARRAY, implementation = SensorV2.class)))
	@APIResponse(responseCode = "400", description = "Invalid phone id", content = @Content(mediaType = Problem.MEDIA_TYPE, schema = @Schema(implementation = Problem.class)))
	@APIResponse(responseCode = "502", description = "The portal answered with an error", content = @Content(mediaType = Problem.MEDIA_TYPE, schema = @Schema(implementation = Problem.class)))
	@APIResponse(responseCode = "503", description = "Requests to the portal are paused after repeated failures", content = @Content(mediaType = Problem.MEDIA_TYPE, schema = @Schema(implementation = Problem.class)))
	@APIResponse(responseCode = "504", description = "The portal did not answer in time", content = @Content(mediaType = Problem.MEDIA_TYPE, schema = @Schema(implementation = Problem.class)))
	public RestResponse<List<SensorV2>> getSensors(
			@Parameter(description = "Phone id from the WeatherHub / Mobile Alerts app", example = "123456789012") @PathParam("phoneId") String phoneId) {
		requireValidId(phoneId, "phoneId");
		SensorService.Result<java.util.Set<Sensor>> result = service.loadSensors(phoneId);
		List<SensorV2> sensors = result.value().stream().map(mapper::sensor).flatMap(Optional::stream).toList();
		return withMetadata(RestResponse.ResponseBuilder.ok(sensors), result).build();
	}

	@GET
	@Path("/{sensorId}")
	@Operation(summary = "Get one sensor")
	@APIResponse(responseCode = "200", description = "The sensor with its latest measurement",
			headers = { @Header(name = "Age", description = "Seconds since the data was fetched from the portal", schema = @Schema(type = SchemaType.INTEGER)),
					@Header(name = STALE_HEADER, description = "`true` if the portal is unavailable and older data is served", schema = @Schema(type = SchemaType.BOOLEAN)) },
			content = @Content(mediaType = MediaType.APPLICATION_JSON, schema = @Schema(implementation = SensorV2.class)))
	@APIResponse(responseCode = "400", description = "Invalid phone or sensor id", content = @Content(mediaType = Problem.MEDIA_TYPE, schema = @Schema(implementation = Problem.class)))
	@APIResponse(responseCode = "404", description = "No such sensor for this phone id", content = @Content(mediaType = Problem.MEDIA_TYPE, schema = @Schema(implementation = Problem.class)))
	@APIResponse(responseCode = "502", description = "The portal answered with an error", content = @Content(mediaType = Problem.MEDIA_TYPE, schema = @Schema(implementation = Problem.class)))
	@APIResponse(responseCode = "503", description = "Requests to the portal are paused after repeated failures", content = @Content(mediaType = Problem.MEDIA_TYPE, schema = @Schema(implementation = Problem.class)))
	@APIResponse(responseCode = "504", description = "The portal did not answer in time", content = @Content(mediaType = Problem.MEDIA_TYPE, schema = @Schema(implementation = Problem.class)))
	public RestResponse<SensorV2> getSensor(
			@Parameter(description = "Phone id from the WeatherHub / Mobile Alerts app", example = "123456789012") @PathParam("phoneId") String phoneId,
			@Parameter(description = "Sensor id", example = "0305E29CC32E") @PathParam("sensorId") String sensorId) {
		requireValidId(phoneId, "phoneId");
		requireValidId(sensorId, "sensorId");
		SensorService.Result<java.util.Set<Sensor>> result = service.loadSensors(phoneId);
		SensorV2 sensor = result.value().stream()
				.filter(s -> s.getId().equalsIgnoreCase(sensorId))
				.map(mapper::sensor).flatMap(Optional::stream)
				.findFirst()
				.orElseThrow(() -> new ProblemException(Response.Status.NOT_FOUND, "Sensor " + sensorId + " not found"));
		return withMetadata(RestResponse.ResponseBuilder.ok(sensor), result).build();
	}

	@GET
	@Path("/{sensorId}/history")
	@Operation(summary = "Get the measurement history of one sensor",
			description = "Returns the measurements of the days `from` to `to` (inclusive, portal time zone). "
					+ "Without parameters the last " + DEFAULT_HISTORY_DAYS + " days including today are returned. "
					+ "The period may span at most " + MAX_HISTORY_DAYS + " days; the portal may deliver fewer values for long periods.")
	@APIResponse(responseCode = "200", description = "The history",
			headers = { @Header(name = "Age", description = "Seconds since the data was fetched from the portal", schema = @Schema(type = SchemaType.INTEGER)),
					@Header(name = STALE_HEADER, description = "`true` if the portal is unavailable and older data is served", schema = @Schema(type = SchemaType.BOOLEAN)) },
			content = @Content(mediaType = MediaType.APPLICATION_JSON, schema = @Schema(implementation = SensorHistoryV2.class)))
	@APIResponse(responseCode = "400", description = "Invalid id or period", content = @Content(mediaType = Problem.MEDIA_TYPE, schema = @Schema(implementation = Problem.class)))
	@APIResponse(responseCode = "502", description = "The portal answered with an error", content = @Content(mediaType = Problem.MEDIA_TYPE, schema = @Schema(implementation = Problem.class)))
	@APIResponse(responseCode = "503", description = "Requests to the portal are paused after repeated failures", content = @Content(mediaType = Problem.MEDIA_TYPE, schema = @Schema(implementation = Problem.class)))
	@APIResponse(responseCode = "504", description = "The portal did not answer in time", content = @Content(mediaType = Problem.MEDIA_TYPE, schema = @Schema(implementation = Problem.class)))
	public RestResponse<SensorHistoryV2> getHistory(
			@Parameter(description = "Phone id from the WeatherHub / Mobile Alerts app", example = "123456789012") @PathParam("phoneId") String phoneId,
			@Parameter(description = "Sensor id", example = "0305E29CC32E") @PathParam("sensorId") String sensorId,
			@Parameter(description = "First day (ISO date, inclusive); default: " + (DEFAULT_HISTORY_DAYS - 1) + " days before `to`", example = "2022-09-19", schema = @Schema(type = SchemaType.STRING, format = "date")) @QueryParam("from") String fromParam,
			@Parameter(description = "Last day (ISO date, inclusive); default: today", example = "2022-09-23", schema = @Schema(type = SchemaType.STRING, format = "date")) @QueryParam("to") String toParam) {
		requireValidId(phoneId, "phoneId");
		requireValidId(sensorId, "sensorId");
		LocalDate to = toParam == null || toParam.isBlank() ? LocalDate.now(clock.withZone(ZoneId.of(zone))) : parseDate(toParam, "to");
		LocalDate from = fromParam == null || fromParam.isBlank() ? to.minusDays(DEFAULT_HISTORY_DAYS - 1L) : parseDate(fromParam, "from");
		if (from.isAfter(to)) {
			throw new ProblemException(Response.Status.BAD_REQUEST, "'from' must not be after 'to'");
		}
		if (from.plusDays(MAX_HISTORY_DAYS).isBefore(to.plusDays(1))) {
			throw new ProblemException(Response.Status.BAD_REQUEST, "The period must not exceed " + MAX_HISTORY_DAYS + " days");
		}
		SensorService.Result<SensorHistory> result = service.loadSensorHistory(phoneId, sensorId, from, to.plusDays(1));
		return withMetadata(RestResponse.ResponseBuilder.ok(mapper.history(result.value(), from, to)), result).build();
	}

	private <T> RestResponse.ResponseBuilder<T> withMetadata(RestResponse.ResponseBuilder<T> builder, SensorService.Result<?> result) {
		long age = Math.max(0, Duration.between(result.fetchedAt(), clock.instant()).toSeconds());
		builder.header("Age", String.valueOf(age));
		if (result.stale()) {
			builder.header(STALE_HEADER, "true");
		}
		return builder;
	}

	static void requireValidId(String value, String name) {
		if (value == null || !ID_PATTERN.matcher(value).matches()) {
			throw new ProblemException(Response.Status.BAD_REQUEST, "Invalid " + name + ": must be 1 to 64 letters or digits");
		}
	}

	private static LocalDate parseDate(String value, String name) {
		try {
			return LocalDate.parse(value.trim());
		} catch (DateTimeParseException e) {
			throw new ProblemException(Response.Status.BAD_REQUEST, "Invalid '" + name + "': expected an ISO date like 2022-09-23");
		}
	}

	// --- Error handling (only for this resource; API v1 keeps its behaviour) ---

	/** Error with a fixed status and detail text, rendered as problem details. */
	public static final class ProblemException extends RuntimeException {
		private static final long serialVersionUID = 1L;
		final Response.Status status;

		ProblemException(Response.Status status, String detail) {
			super(detail);
			this.status = status;
		}
	}

	@ServerExceptionMapper
	public Response mapProblem(ProblemException e, UriInfo uriInfo) {
		return problem(e.status, e.getMessage(), uriInfo);
	}

	@ServerExceptionMapper
	public Response mapTimeout(WeatherhubTimeoutException e, UriInfo uriInfo) {
		return problem(Response.Status.GATEWAY_TIMEOUT, "The Mobile Alerts portal did not answer in time", uriInfo);
	}

	@ServerExceptionMapper
	public Response mapUpstream(WeatherhubException e, UriInfo uriInfo) {
		return problem(Response.Status.BAD_GATEWAY, "The Mobile Alerts portal is unavailable", uriInfo);
	}

	@ServerExceptionMapper
	public Response mapCircuitOpen(CircuitBreakerOpenException e, UriInfo uriInfo) {
		Response response = problem(Response.Status.SERVICE_UNAVAILABLE,
				"Requests to the Mobile Alerts portal are paused after repeated failures", uriInfo);
		return Response.fromResponse(response).header("Retry-After", "60").build();
	}

	@ServerExceptionMapper
	public Response mapFaultTolerance(FaultToleranceException e, UriInfo uriInfo) {
		return problem(Response.Status.SERVICE_UNAVAILABLE, "The Mobile Alerts portal is temporarily unavailable", uriInfo);
	}

	private Response problem(Response.Status status, String detail, UriInfo uriInfo) {
		Problem problem = new Problem("about:blank", status.getReasonPhrase(), status.getStatusCode(), detail,
				uriInfo == null ? null : uriInfo.getPath());
		String body;
		try {
			body = objectMapper.writeValueAsString(problem);
		} catch (JsonProcessingException ex) {
			LOG.error("Could not serialize problem details", ex);
			body = "{\"title\":\"" + status.getReasonPhrase() + "\",\"status\":" + status.getStatusCode() + "}";
		}
		return Response.status(status).type(Problem.MEDIA_TYPE).entity(body).build();
	}
}
