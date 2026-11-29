package rocks.konrath.weatherhub;

import io.quarkus.runtime.annotations.RegisterForReflection;

/** Rainfall sensor (value in mm, {@code null} if the sensor delivers no value). */
@RegisterForReflection
public class RainSensor extends Sensor {

	private Float rainfall;

	public Float getRainfall() {
		return rainfall;
	}

	public void setRainfall(Float rainfall) {
		this.rainfall = rainfall;
	}

	@Override
	public String toString() {
		return getClass().getSimpleName() + " [id=" + getId() + ", label=" + getLabel() + ", time=" + getTime()
				+ ", rainfall=" + rainfall + "]";
	}
}
