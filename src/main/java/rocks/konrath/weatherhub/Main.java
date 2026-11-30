package rocks.konrath.weatherhub;

import io.quarkus.runtime.Quarkus;
import io.quarkus.runtime.annotations.QuarkusMain;

/**
 * Entry point. Starts the application, or, with {@code --healthcheck} as the first argument, only checks the
 * health of an already running instance (see {@link HealthCheckCommand}) and exits without starting Quarkus.
 */
@QuarkusMain
public class Main {

	public static void main(String... args) {
		if (args.length > 0 && HealthCheckCommand.ARGUMENT.equals(args[0])) {
			System.exit(HealthCheckCommand.run());
		}
		Quarkus.run(args);
	}
}
