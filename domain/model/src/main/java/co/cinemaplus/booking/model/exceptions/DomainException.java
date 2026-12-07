package co.cinemaplus.booking.model.exceptions;

/** Una petición que no se puede cumplir. code es estable y forma parte del contrato de la API; el mensaje lo lee la persona. */
public abstract class DomainException extends RuntimeException {
    private final String code;

    protected DomainException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String getCode() {
        return code;
    }
}
