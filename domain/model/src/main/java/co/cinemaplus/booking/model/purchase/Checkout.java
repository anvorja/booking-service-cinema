package co.cinemaplus.booking.model.purchase;

import java.time.Duration;
import java.time.OffsetDateTime;

/** Cómo va el cobro de una compra pendiente. */
public record Checkout(OrderContext order, State state, OffsetDateTime createdAt, int attempts, OffsetDateTime lastAttemptAt,
                       OffsetDateTime expiresAt) {
    public enum State { AWAITING_INVENTORY, PAYMENT_RETRY, AWAITING_PAYMENT_RESULT }

    public static Checkout start(OrderContext order, OffsetDateTime now) {
        return new Checkout(order, State.AWAITING_INVENTORY, now, 0, null, null);
    }

    /** El enlace vence a la misma hora en todos los reintentos: el cobro es uno solo. */
    public Checkout attempt(State newState, OffsetDateTime now, OffsetDateTime newExpiresAt) {
        return new Checkout(order, newState, createdAt, attempts + 1, now, newExpiresAt);
    }

    public boolean wasTriedWithin(Duration time, OffsetDateTime now) {
        return lastAttemptAt != null && lastAttemptAt.plus(time).isAfter(now);
    }
}
