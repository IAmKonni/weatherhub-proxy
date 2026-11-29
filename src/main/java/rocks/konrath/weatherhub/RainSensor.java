package rocks.konrath.weatherhub;

import org.eclipse.microprofile.openapi.annotations.media.Schema;

import com.fasterxml.jackson.annotation.JsonIgnore;

import io.quarkus.runtime.annotations.RegisterForReflection;

/**
 * Rainfall sensor. {@code rainfall} is the value shown by the portal for a recent period (mm);
 * {@code rainTotal} is the accumulated rain since the last reset from the REST API (mm, not part of the v1 JSON).
 * Both are {@code null} if unknown.
 */
@RegisterForReflection
public class RainSensor extends Sensor {

	private Float rainfall;
	@JsonIgnore
	@Schema(hidden = true)
	private Float rainTotal;

	public Float getRainfall() {
		return rainfall;
	}

	public void setRainfall(Float rainfall) {
		this.rainfall = rainfall;
	}

	@JsonIgnore
	@Schema(hidden = true)
	public Float getRainTotal() {
		return rainTotal;
	}

	@JsonIgnore
	@Schema(hidden = true)
	public void setRainTotal(Float rainTotal) {
		this.rainTotal = rainTotal;
	}

	@Override
	public String toString() {
		return getClass().getSimpleName() + " [id=" + getId() + ", label=" + getLabel() + ", time=" + getTime()
				+ ", rainfall=" + rainfall + ", rainTotal=" + rainTotal + "]";
	}
}
