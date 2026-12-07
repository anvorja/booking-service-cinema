package co.cinemaplus.booking.api;

import co.cinemaplus.booking.model.exceptions.ConflictException;
import co.cinemaplus.booking.model.exceptions.DomainException;
import co.cinemaplus.booking.model.exceptions.InvalidRequestException;
import co.cinemaplus.booking.model.exceptions.NotAllowedException;
import co.cinemaplus.booking.model.exceptions.NotAuthenticatedException;
import co.cinemaplus.booking.model.exceptions.NotFoundException;
import co.cinemaplus.booking.model.exceptions.RefundFailedException;
import co.cinemaplus.booking.model.exceptions.RejectedRequestException;
import co.cinemaplus.booking.model.exceptions.ServiceUnavailableException;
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
    static final Map<String, HttpStatus> STATUS_BY_CODE = Map.of(
            InvalidRequestException.CODE, HttpStatus.UNPROCESSABLE_CONTENT,
            RejectedRequestException.CODE, HttpStatus.BAD_REQUEST,
            NotAuthenticatedException.CODE, HttpStatus.UNAUTHORIZED,
            NotAllowedException.CODE, HttpStatus.FORBIDDEN,
            NotFoundException.CODE, HttpStatus.NOT_FOUND,
            ConflictException.CODE, HttpStatus.CONFLICT,
            RefundFailedException.CODE, HttpStatus.BAD_GATEWAY,
            ServiceUnavailableException.CODE, HttpStatus.SERVICE_UNAVAILABLE);

    @ExceptionHandler
    public ResponseEntity<ErrorBody> onDomainError(DomainException error) {
        log.warn("Petición rechazada: {}", error.getCode());
        return respond(STATUS_BY_CODE.get(error.getCode()), new ErrorBody(error.getCode(), error.getMessage()));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class,
        ServletRequestBindingException.class})
    public ResponseEntity<ErrorBody> onInvalidRequest() {
        return respond(HttpStatus.UNPROCESSABLE_CONTENT, new ErrorBody("INVALID_REQUEST", "Petición inválida"));
    }

    @ExceptionHandler({ErrorResponseException.class, NoResourceFoundException.class})
    public ResponseEntity<ErrorBody> onHttpError(Exception error) {
        final HttpStatus status = error instanceof ErrorResponseException http
                ? HttpStatus.valueOf(http.getStatusCode().value()) : HttpStatus.NOT_FOUND;
        return respond(status, new ErrorBody("INVALID_REQUEST", status.getReasonPhrase()));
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
