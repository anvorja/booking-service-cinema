package co.cinemaplus.booking.model.exceptions;

/** Otro servicio no responde; se puede intentar de nuevo. */
public class ServiceUnavailableException extends DomainException {
    public static final String CODE = "UNAVAILABLE";

    public ServiceUnavailableException(String message) {
        super(CODE, message);
    }
}
