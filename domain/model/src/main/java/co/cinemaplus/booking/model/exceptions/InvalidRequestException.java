package co.cinemaplus.booking.model.exceptions;

/** Datos de la petición mal formados. */
public class InvalidRequestException extends DomainException {
    public static final String CODE = "MALFORMED";

    public InvalidRequestException(String message) {
        super(CODE, message);
    }
}
