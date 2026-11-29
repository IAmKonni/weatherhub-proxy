package rocks.konrath.weatherhub;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import io.quarkus.runtime.annotations.RegisterForReflection;

/** Response of the official Mobile Alerts REST API ({@code /device/lastmeasurement}). */
@RegisterForReflection
@JsonIgnoreProperties(ignoreUnknown = true)
public record ApiResponse(boolean success, List<Device> devices, Integer errorcode, String errormessage) {

	/**
	 * One queried sensor. {@code measurement} is missing if the server has no measurement for it; its
	 * keys depend on the sensor type (e.g. {@code ts}, {@code t1}, {@code h}, {@code r}).
	 */
	@RegisterForReflection
	@JsonIgnoreProperties(ignoreUnknown = true)
	public record Device(String deviceid, Long lastseen, Boolean lowbattery, Map<String, Object> measurement) {
	}
}
