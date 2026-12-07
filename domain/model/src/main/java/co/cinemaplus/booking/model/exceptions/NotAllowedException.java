package co.cinemaplus.booking.model.exceptions;

/** Quien hace la petición no tiene permiso. */
public class NotAllowedException extends DomainException {
    public static final String CODE = "FORBIDDEN";

    public NotAllowedException(String message) {
        super(CODE, message);
    }
}
