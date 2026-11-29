package rocks.konrath.weatherhub;

import io.quarkus.runtime.annotations.RegisterForReflection;

/**
 * Base station with three additional temperature / humidity channels.
 * Channel 1 is the inherited {@code temperature} / {@code humidity}.
 * Values are {@code null} if a channel delivers no value.
 */
@RegisterForReflection
public class ThermalMultiSensor extends ThermalSensor {

	private Float temperature2;
	private Float temperature3;
	private Float temperature4;
	private Integer humidity2;
	private Integer humidity3;
	private Integer humidity4;

	/**
	 * Sets temperature and humidity for channel 1 to 4.
	 */
	public void setChannel(int channel, Float temperature, Integer humidity) {
		switch (channel) {
			case 1 -> {
				setTemperature(temperature);
				setHumidity(humidity);
			}
			case 2 -> {
				temperature2 = temperature;
				humidity2 = humidity;
			}
			case 3 -> {
				temperature3 = temperature;
				humidity3 = humidity;
			}
			case 4 -> {
				temperature4 = temperature;
				humidity4 = humidity;
			}
			default -> throw new IllegalArgumentException("Unknown channel: " + channel);
		}
	}

	public Float getTemperature2() {
		return temperature2;
	}

	public void setTemperature2(Float temperature2) {
		this.temperature2 = temperature2;
	}

	public Float getTemperature3() {
		return temperature3;
	}

	public void setTemperature3(Float temperature3) {
		this.temperature3 = temperature3;
	}

	public Float getTemperature4() {
		return temperature4;
	}

	public void setTemperature4(Float temperature4) {
		this.temperature4 = temperature4;
	}

	public Integer getHumidity2() {
		return humidity2;
	}

	public void setHumidity2(Integer humidity2) {
		this.humidity2 = humidity2;
	}

	public Integer getHumidity3() {
		return humidity3;
	}

	public void setHumidity3(Integer humidity3) {
		this.humidity3 = humidity3;
	}

	public Integer getHumidity4() {
		return humidity4;
	}

	public void setHumidity4(Integer humidity4) {
		this.humidity4 = humidity4;
	}
}
