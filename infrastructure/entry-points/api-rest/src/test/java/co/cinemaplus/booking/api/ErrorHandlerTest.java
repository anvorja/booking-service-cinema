package co.cinemaplus.booking.api;

import static org.junit.jupiter.api.Assertions.assertEquals;

import co.cinemaplus.booking.model.exceptions.BookingException.Reason;
import java.util.EnumSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ErrorHandlerTest {
    @Test
    @DisplayName("Todos los errores del dominio tienen un código HTTP")
    void everyReasonHasAStatus() {
        assertEquals(EnumSet.allOf(Reason.class), ErrorHandler.STATUS.keySet());
    }
}
