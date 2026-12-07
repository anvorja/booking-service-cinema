package co.cinemaplus.booking.model.exceptions;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class DomainExceptionTest {
    @Test
    void everyCase_shouldCarryTheCodeThatTheApiPromises() {
        final Map<String, DomainException> cases = Map.of(
                "MALFORMED", new InvalidRequestException("a"),
                "REJECTED", new RejectedRequestException("a"),
                "UNAUTHORIZED", new NotAuthenticatedException("a"),
                "FORBIDDEN", new NotAllowedException("a"),
                "NOT_FOUND", new NotFoundException("a"),
                "CONFLICT", new ConflictException("a"),
                "REFUND_FAILED", new RefundFailedException("a"),
                "UNAVAILABLE", new ServiceUnavailableException("a"));

        cases.forEach((code, error) -> {
            assertEquals(code, error.getCode());
            assertEquals("a", error.getMessage());
        });
    }

    @Test
    void specificConflicts_shouldStillBeConflicts() {
        List.of(new SeatTakenException(), new OperationInProgressException())
                .forEach(error -> assertEquals(ConflictException.CODE, error.getCode()));
    }
}
