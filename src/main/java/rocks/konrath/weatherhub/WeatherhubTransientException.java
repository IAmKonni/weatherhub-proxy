package rocks.konrath.weatherhub;

/**
 * A temporary failure of the Mobile Alerts portal (network error, timeout, HTTP 5xx) that is worth a retry.
 */
public class WeatherhubTransientException extends WeatherhubException {

	private static final long serialVersionUID = 1L;

	public WeatherhubTransientException(String message) {
		super(message);
	}

	public WeatherhubTransientException(String message, Throwable cause) {
		super(message, cause);
	}
}
