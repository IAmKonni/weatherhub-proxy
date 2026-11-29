package rocks.konrath.weatherhub;

import io.quarkus.runtime.annotations.RegisterForReflection;

/**
 * Temperature / humidity sensor. Values are {@code null} if the sensor delivers no value
 * (e.g. "---" on the portal or a sensor without humidity measurement).
 */
@RegisterForReflection
public class ThermalSensor extends Sensor {

	private Float temperature;
	private Integer humidity;

	public Float getTemperature() {
		return temperature;
	}

	public void setTemperature(Float temperature) {
		this.temperature = temperature;
	}

	public Integer getHumidity() {
		return humidity;
	}

	public void setHumidity(Integer humidity) {
		this.humidity = humidity;
	}

	@Override
	public String toString() {
		return getClass().getSimpleName() + " [id=" + getId() + ", label=" + getLabel() + ", time=" + getTime()
				+ ", temperature=" + temperature + ", humidity=" + humidity + "]";
	}
}
