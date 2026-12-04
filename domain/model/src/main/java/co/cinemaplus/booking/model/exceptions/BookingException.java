package co.cinemaplus.booking.model.exceptions;

/** Una petición que no se puede cumplir. El mensaje lo lee la persona. */
public class BookingException extends RuntimeException {
    private final Reason reason;

    public BookingException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public Reason getReason() {
        return reason;
    }

    /** Forma parte del contrato de la API. */
    public enum Reason { MALFORMED, REJECTED, UNAUTHORIZED, FORBIDDEN, NOT_FOUND, CONFLICT, REFUND_FAILED, UNAVAILABLE }
}
