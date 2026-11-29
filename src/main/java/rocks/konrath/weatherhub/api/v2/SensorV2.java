package rocks.konrath.weatherhub.api.v2;

import org.eclipse.microprofile.openapi.annotations.media.DiscriminatorMapping;
import org.eclipse.microprofile.openapi.annotations.media.Schema;

/** A sensor with its latest measurement; the concrete fields depend on {@link #type()}. */
@Schema(name = "SensorV2", description = "A sensor with its latest measurement. The fields depend on `type`.",
		oneOf = { ThermalSensorV2.class, ThermalMultiSensorV2.class, RainSensorV2.class },
		discriminatorProperty = "type",
		discriminatorMapping = {
				@DiscriminatorMapping(value = ThermalSensorV2.TYPE, schema = ThermalSensorV2.class),
				@DiscriminatorMapping(value = ThermalMultiSensorV2.TYPE, schema = ThermalMultiSensorV2.class),
				@DiscriminatorMapping(value = RainSensorV2.TYPE, schema = RainSensorV2.class) })
public sealed interface SensorV2 permits ThermalSensorV2, ThermalMultiSensorV2, RainSensorV2 {

	String id();

	String type();

	String label();

	String time();

	Boolean lowBattery();

	String lastSeen();
}
