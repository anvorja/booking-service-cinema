package co.cinemaplus.booking.consumer;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import co.cinemaplus.booking.model.purchase.gateways.BookingEvents;
import co.cinemaplus.booking.usecase.cancelpurchase.CancelPurchaseUseCase;
import co.cinemaplus.booking.usecase.confirmpurchase.ConfirmPurchaseUseCase;
import co.cinemaplus.booking.usecase.requestpayment.RequestPaymentUseCase;
import co.cinemaplus.booking.usecase.syncdirectory.SyncDirectoryUseCase;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class BookingListenerTest {
    private static final String RESERVED = "inventory.reserved";

    private final RequestPaymentUseCase requestPayment = mock(RequestPaymentUseCase.class);
    private final CancelPurchaseUseCase cancelPurchase = mock(CancelPurchaseUseCase.class);
    private final BookingEvents events = mock(BookingEvents.class);
    private final JsonMapper json = JsonMapper.builder().build();
    private final BookingListener listener = new BookingListener(mock(SyncDirectoryUseCase.class), requestPayment,
            mock(ConfirmPurchaseUseCase.class), cancelPurchase, events, new EventContracts(json), json);

    @Test
    void validEvent_shouldReachTheUseCase() {
        listener.on(record(RESERVED, """
                {"order_id": 7, "movie_id": 1, "quantity": 2, "remaining": 8, "user_id": 3, "user_email": "a@cinemaplus.co"}
                """));

        verify(requestPayment).onInventoryReserved(7);
        verifyNoInteractions(events);
    }

    @Test
    void eventThatBreaksItsSchema_shouldBeSetAsideWithoutTouchingThePurchase() {
        final String negative = """
                {"order_id": 7, "movie_id": 1, "quantity": 2, "remaining": -1, "user_id": 3, "user_email": "a@cinemaplus.co"}
                """;

        listener.on(record(RESERVED, negative));

        verify(events).discarded(eq(RESERVED), eq(negative), contains("remaining"));
        verifyNoInteractions(requestPayment);
    }

    @Test
    void eventWithoutOrder_shouldBeSetAside() {
        listener.on(record("payment.failed", "{\"failure_reason\": \"rechazada\"}"));

        verify(events).discarded(eq("payment.failed"), anyString(), contains("order_id"));
        verifyNoInteractions(cancelPurchase);
    }

    private static ConsumerRecord<String, String> record(String topic, String value) {
        return new ConsumerRecord<>(topic, 0, 0L, "7", value);
    }
}
