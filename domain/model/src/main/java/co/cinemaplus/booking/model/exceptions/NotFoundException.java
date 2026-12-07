package co.cinemaplus.booking.model.exceptions;

/** Lo pedido no existe o no es de quien lo pide. */
public class NotFoundException extends DomainException {
    public static final String CODE = "NOT_FOUND";

    public NotFoundException(String message) {
        super(CODE, message);
    }
}
