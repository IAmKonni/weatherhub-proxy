package rocks.konrath.weatherhub;

/**
 * The Mobile Alerts portal could not deliver a page (e.g. HTTP 4xx). Not retried.
 */
public class WeatherhubException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	public WeatherhubException(String message) {
		super(message);
	}

	public WeatherhubException(String message, Throwable cause) {
		super(message, cause);
	}
}
