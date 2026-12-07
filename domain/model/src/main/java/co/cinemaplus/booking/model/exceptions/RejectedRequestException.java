package co.cinemaplus.booking.model.exceptions;

/** La petición está bien formada pero las reglas del negocio no la permiten. */
public class RejectedRequestException extends DomainException {
    public static final String CODE = "REJECTED";

    public RejectedRequestException(String message) {
        super(CODE, message);
    }
}
