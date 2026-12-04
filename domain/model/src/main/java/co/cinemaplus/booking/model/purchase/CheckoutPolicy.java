package co.cinemaplus.booking.model.purchase;

import java.time.Duration;

/** Tiempos de una compra pendiente. */
public record CheckoutPolicy(Duration retryInterval, int maxAttempts, Duration inventoryTimeout, Duration checkoutLifetime,
                             Duration resultGrace) {
    private static final Duration MARGIN = Duration.ofMinutes(2);
    private static final Duration LAST_DECISION = Duration.ofMinutes(5);

    /** Las sillas se retienen mientras se decide el cupo y se paga. */
    public Duration seatHold() {
        return inventoryTimeout.plus(checkoutLifetime).plus(MARGIN);
    }

    /** El estado del cobro vive hasta la última decisión del reconciliador. */
    public Duration checkoutMemory() {
        return seatHold().plus(resultGrace).plus(LAST_DECISION);
    }
}
