package co.cinemaplus.booking.usecase.requestpayment;

import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Optional;

import co.cinemaplus.booking.model.purchase.Checkout;
import co.cinemaplus.booking.model.purchase.CheckoutPolicy;
import co.cinemaplus.booking.model.purchase.Purchase;
import co.cinemaplus.booking.model.purchase.PurchaseStage;
import co.cinemaplus.booking.model.purchase.PurchaseStatus;
import co.cinemaplus.booking.model.purchase.gateways.BookingEvents;
import co.cinemaplus.booking.model.purchase.gateways.CheckoutStore;
import co.cinemaplus.booking.model.purchase.gateways.PurchaseRepository;
import co.cinemaplus.booking.model.purchase.gateways.UnitOfWork;
import co.cinemaplus.booking.usecase.cancelpurchase.CancelPurchaseUseCase;

/** Con el cupo reservado, pide el cobro. Pedirlo otra vez no cobra dos veces: payment-service reutiliza el mismo. */
public class RequestPaymentUseCase {
    /** Margen para que llegue la respuesta del intento anterior. */
    private static final Duration IN_FLIGHT = Duration.ofSeconds(50);
    private static final String EXPIRES_AT = "payment_expires_at";

    private final PurchaseRepository purchases;
    private final CheckoutStore checkouts;
    private final CancelPurchaseUseCase cancelPurchase;
    private final BookingEvents events;
    private final UnitOfWork unitOfWork;
    private final CheckoutPolicy policy;
    private final Clock clock;

    public RequestPaymentUseCase(PurchaseRepository purchases, CheckoutStore checkouts,
                                 CancelPurchaseUseCase cancelPurchase, BookingEvents events, UnitOfWork unitOfWork,
                                 CheckoutPolicy policy, Clock clock) {
        this.purchases = purchases;
        this.checkouts = checkouts;
        this.cancelPurchase = cancelPurchase;
        this.events = events;
        this.unitOfWork = unitOfWork;
        this.policy = policy;
        this.clock = clock;
    }

    /** inventory reservó. Si la compra ya se canceló, ese cupo nadie lo va a usar. */
    public void onInventoryReserved(int orderId) {
        final boolean pending = unitOfWork.execute(() -> {
            final Optional<Purchase> purchase = purchases.lock(orderId);
            // Una compra que ya terminó (cancelada mientras inventory reservaba) no va a usar ese cupo.
            purchase.filter(found -> found.is(PurchaseStatus.CANCELLED)).ifPresent(events::inventoryReleased);
            return purchase.filter(found -> found.canMoveTo(PurchaseStage.AWAITING_PAYMENT)).isPresent();
        });
        if (pending) {
            request(orderId);
        }
    }

    public void request(int orderId) {
        final Optional<Checkout> checkout = checkouts.find(orderId);
        if (checkout.isEmpty()) {
            cancelPurchase.cancel(orderId, "No se encontró el contexto temporal del pago.");
        } else if (!checkout.get().wasTriedWithin(IN_FLIGHT, OffsetDateTime.now(clock))) {
            request(checkout.get());
        }
    }

    private void request(Checkout checkout) {
        final OffsetDateTime now = OffsetDateTime.now(clock);
        final OffsetDateTime expiresAt = checkout.expiresAt() == null ? now.plus(policy.checkoutLifetime()) : checkout.expiresAt();
        final boolean requested;
        try {
            requested = unitOfWork.execute(() -> announce(checkout, expiresAt));
        } catch (RuntimeException e) {
            checkouts.save(checkout.attempt(Checkout.State.PAYMENT_RETRY, now, checkout.expiresAt()));
            throw e;
        }
        // Se anota después de guardar: si el servicio muere antes, el cobro se vuelve a pedir.
        if (requested) {
            checkouts.save(checkout.attempt(Checkout.State.AWAITING_PAYMENT_RESULT, now, expiresAt));
        }
    }

    private boolean announce(Checkout checkout, OffsetDateTime expiresAt) {
        final Optional<Purchase> pending = purchases.lock(checkout.order().orderId())
                .filter(found -> found.canMoveTo(PurchaseStage.AWAITING_PAYMENT));
        pending.ifPresent(purchase -> {
            purchases.update(purchase.moveTo(PurchaseStage.AWAITING_PAYMENT, Map.of(
                    "payment_attempts", checkout.attempts() + 1, EXPIRES_AT, expiresAt.toString())));
            events.paymentRequested(checkout.order(), expiresAt);
        });
        return pending.isPresent();
    }
}
