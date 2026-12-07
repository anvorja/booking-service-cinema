package co.cinemaplus.booking.model.exceptions;

/** payment respondió y no hizo el reembolso. */
public class RefundFailedException extends DomainException {
    public static final String CODE = "REFUND_FAILED";

    public RefundFailedException(String message) {
        super(CODE, message);
    }
}
