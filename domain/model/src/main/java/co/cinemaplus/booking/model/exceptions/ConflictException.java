package co.cinemaplus.booking.model.exceptions;

/** Choca con el estado actual: otra operación llegó primero. */
public class ConflictException extends DomainException {
    public static final String CODE = "CONFLICT";

    public ConflictException(String message) {
        super(CODE, message);
    }
}
