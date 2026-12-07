package co.cinemaplus.booking.model.exceptions;

/** No se sabe quién hace la petición. */
public class NotAuthenticatedException extends DomainException {
    public static final String CODE = "UNAUTHORIZED";

    public NotAuthenticatedException(String message) {
        super(CODE, message);
    }
}
