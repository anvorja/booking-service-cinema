package co.cinemaplus.booking.usecase.cancelpurchase;

import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

import co.cinemaplus.booking.model.purchase.Checkout;
import co.cinemaplus.booking.model.purchase.Purchase;
import co.cinemaplus.booking.model.purchase.PurchaseStatus;
import co.cinemaplus.booking.model.purchase.gateways.BookingEvents;
import co.cinemaplus.booking.model.purchase.gateways.CheckoutStore;
import co.cinemaplus.booking.model.purchase.gateways.PurchaseRepository;
import co.cinemaplus.booking.model.purchase.gateways.SeatHolds;
import co.cinemaplus.booking.model.purchase.gateways.UnitOfWork;

/** Cancela una compra sin pagar y suelta lo que tenía apartado. */
public class CancelPurchaseUseCase {
    private final PurchaseRepository purchases;
    private final CheckoutStore checkouts;
    private final SeatHolds holds;
    private final BookingEvents events;
    private final UnitOfWork unitOfWork;

    public CancelPurchaseUseCase(PurchaseRepository purchases, CheckoutStore checkouts, SeatHolds holds,
                                 BookingEvents events, UnitOfWork unitOfWork) {
        this.purchases = purchases;
        this.checkouts = checkouts;
        this.holds = holds;
        this.events = events;
        this.unitOfWork = unitOfWork;
    }

    /** El cupo se libera aunque inventory esté reservando justo ahora: si no reservó, no libera nada. */
    public void cancel(int orderId, String reason) {
        cancel(orderId, reason, events::inventoryReleased);
    }

    /** inventory ya dijo que no había cupo: no hay nada que liberar. */
    public void cancelWithoutInventory(int orderId, String reason) {
        cancel(orderId, reason, purchase -> { });
    }

    private void cancel(int orderId, String reason, Consumer<Purchase> release) {
        final boolean cancelled = unitOfWork.execute(() -> {
            final Optional<Purchase> pending = purchases.lock(orderId).filter(found -> found.is(PurchaseStatus.PENDING));
            pending.ifPresent(purchase -> {
                purchases.update(purchase.with(PurchaseStatus.CANCELLED, Map.of("status", "failed", "failure_reason", reason)));
                release.accept(purchase);
            });
            return pending.isPresent();
        });
        if (cancelled) {
            checkouts.find(orderId).map(Checkout::order).filter(order -> order.showtimeId() != null)
                    .ifPresent(order -> holds.release(order.showtimeId(), order.seats(), orderId));
            checkouts.delete(orderId);
        }
    }
}
