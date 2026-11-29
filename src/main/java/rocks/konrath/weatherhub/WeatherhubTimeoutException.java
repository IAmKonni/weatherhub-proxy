package rocks.konrath.weatherhub;

/**
 * The Mobile Alerts portal did not answer within {@code weatherhub.timeout}.
 */
public class WeatherhubTimeoutException extends WeatherhubTransientException {

	private static final long serialVersionUID = 1L;

	public WeatherhubTimeoutException(String message, Throwable cause) {
		super(message, cause);
	}
}
