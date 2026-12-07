package co.cinemaplus.booking.model.exceptions;

/** Otra compra emitió la misma silla primero. */
public class SeatTakenException extends ConflictException {
    public SeatTakenException() {
        super("Una de las sillas ya fue vendida.");
    }
}
