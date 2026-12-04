package co.cinemaplus.booking.model.purchase.gateways;

import java.util.Collection;

/** Retención temporal de sillas mientras se paga. */
public interface SeatHolds {
    boolean isAvailable();

    /** false si otra compra la retiene. */
    boolean hold(int showtimeId, String seat, int orderId);

    /** Solo suelta las que siguen siendo de la compra. */
    void release(int showtimeId, Collection<String> seats, int orderId);
}
