package co.cinemaplus.booking.api;

import co.cinemaplus.booking.model.exceptions.BookingException;
import co.cinemaplus.booking.model.exceptions.BookingException.Reason;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/** El único lugar que convierte errores en respuestas. "detail" es el campo que leen los clientes actuales. */
@RestControllerAdvice
public class ErrorHandler {
    private static final Logger log = LoggerFactory.getLogger(ErrorHandler.class);
    private static final String INVALID = "INVALID_REQUEST";
    static final Map<Reason, HttpStatus> STATUS = Map.of(
            Reason.MALFORMED, HttpStatus.UNPROCESSABLE_CONTENT,
            Reason.REJECTED, HttpStatus.BAD_REQUEST,
            Reason.UNAUTHORIZED, HttpStatus.UNAUTHORIZED,
            Reason.FORBIDDEN, HttpStatus.FORBIDDEN,
            Reason.NOT_FOUND, HttpStatus.NOT_FOUND,
            Reason.CONFLICT, HttpStatus.CONFLICT,
            Reason.REFUND_FAILED, HttpStatus.BAD_GATEWAY,
            Reason.UNAVAILABLE, HttpStatus.SERVICE_UNAVAILABLE);

    @ExceptionHandler
    public ResponseEntity<ErrorBody> onDomainError(BookingException error) {
        log.warn("Petición rechazada: {}", error.getReason());
        return respond(STATUS.get(error.getReason()), new ErrorBody(error.getReason().name(), error.getMessage()));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class,
        ServletRequestBindingException.class})
    public ResponseEntity<ErrorBody> onInvalidRequest() {
        return respond(HttpStatus.UNPROCESSABLE_CONTENT, new ErrorBody(INVALID, "Petición inválida"));
    }

    @ExceptionHandler({ErrorResponseException.class, NoResourceFoundException.class})
    public ResponseEntity<ErrorBody> onHttpError(Exception error) {
        final HttpStatus status = error instanceof ErrorResponseException http
                ? HttpStatus.valueOf(http.getStatusCode().value()) : HttpStatus.NOT_FOUND;
        return respond(status, new ErrorBody(INVALID, status.getReasonPhrase()));
    }

    @ExceptionHandler
    public ResponseEntity<ErrorBody> onUnexpectedError(Exception error) {
        log.error("Error inesperado", error);
        return respond(HttpStatus.INTERNAL_SERVER_ERROR, new ErrorBody("INTERNAL_ERROR", "Error interno. Intenta de nuevo."));
    }

    private static ResponseEntity<ErrorBody> respond(HttpStatus status, ErrorBody body) {
        return ResponseEntity.status(status).body(body);
    }

    public record ErrorBody(String code, String detail) { }
}
