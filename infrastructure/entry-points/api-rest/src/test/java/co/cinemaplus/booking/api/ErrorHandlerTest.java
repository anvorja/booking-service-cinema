package co.cinemaplus.booking.api;

import static org.assertj.core.api.Assertions.assertThat;

import co.cinemaplus.booking.model.exceptions.ConflictException;
import co.cinemaplus.booking.model.exceptions.DomainException;
import co.cinemaplus.booking.model.exceptions.InvalidRequestException;
import co.cinemaplus.booking.model.exceptions.NotAllowedException;
import co.cinemaplus.booking.model.exceptions.NotAuthenticatedException;
import co.cinemaplus.booking.model.exceptions.NotFoundException;
import co.cinemaplus.booking.model.exceptions.OperationInProgressException;
import co.cinemaplus.booking.model.exceptions.RefundFailedException;
import co.cinemaplus.booking.model.exceptions.RejectedRequestException;
import co.cinemaplus.booking.model.exceptions.SeatTakenException;
import co.cinemaplus.booking.model.exceptions.ServiceUnavailableException;
import java.util.List;
import org.junit.jupiter.api.Test;

class ErrorHandlerTest {
    private final ErrorHandler handler = new ErrorHandler();

    @Test
    void whenTheDomainFails_shouldAnswerWithItsStatusAndCode() {
        final List<DomainException> errors = List.of(new InvalidRequestException("x"), new RejectedRequestException("x"),
                new NotAuthenticatedException("x"), new NotAllowedException("x"), new NotFoundException("x"),
                new ConflictException("x"), new RefundFailedException("x"), new ServiceUnavailableException("x"));

        assertThat(errors.stream().map(handler::onDomainError).map(r -> r.getStatusCode().value()))
                .containsExactly(422, 400, 401, 403, 404, 409, 502, 503);
        assertThat(errors.stream().map(e -> handler.onDomainError(e).getBody().code()))
                .containsExactly("MALFORMED", "REJECTED", "UNAUTHORIZED", "FORBIDDEN", "NOT_FOUND", "CONFLICT",
                        "REFUND_FAILED", "UNAVAILABLE");
    }

    @Test
    void whenTheCaseIsMoreSpecific_shouldKeepTheCodeOfItsFamily() {
        assertThat(List.of(new SeatTakenException(), new OperationInProgressException()))
                .allSatisfy(error -> assertThat(handler.onDomainError(error).getStatusCode().value()).isEqualTo(409));
    }

    @Test
    void whenSomethingUnexpectedFails_shouldHideTheDetails() {
        final var response = handler.onUnexpectedError(new IllegalStateException("SELECT secreto"));

        assertThat(response.getStatusCode().value()).isEqualTo(500);
        assertThat(response.getBody().detail()).doesNotContain("secreto");
    }
}
