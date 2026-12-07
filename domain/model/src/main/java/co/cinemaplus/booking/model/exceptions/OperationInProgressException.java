package co.cinemaplus.booking.model.exceptions;

/** Otra copia del servicio tiene el bloqueo de esta operación. */
public class OperationInProgressException extends ConflictException {
    public OperationInProgressException() {
        super("Esta operación ya está en curso. Espera un momento.");
    }
}
