package co.cinemaplus.booking.usecase.reconcilepurchases;

import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import co.cinemaplus.booking.model.purchase.Checkout;
import co.cinemaplus.booking.model.purchase.CheckoutPolicy;
import co.cinemaplus.booking.model.purchase.Purchase;
import co.cinemaplus.booking.model.purchase.gateways.CheckoutStore;
import co.cinemaplus.booking.model.purchase.gateways.Locks;
import co.cinemaplus.booking.model.purchase.gateways.PurchaseRepository;
import co.cinemaplus.booking.usecase.cancelpurchase.CancelPurchaseUseCase;
import co.cinemaplus.booking.usecase.requestpayment.RequestPaymentUseCase;
import co.cinemaplus.booking.usecase.returnmoney.ReturnMoneyUseCase;

/** Retoma o cancela las compras que se quedaron esperando a otro servicio. */
public class ReconcilePurchasesUseCase {
    private final PurchaseRepository purchases;
    private final CheckoutStore checkouts;
    private final RequestPaymentUseCase requestPayment;
    private final CancelPurchaseUseCase cancelPurchase;
    private final ReturnMoneyUseCase returnMoney;
    private final Locks locks;
    private final CheckoutPolicy policy;
    private final Clock clock;

    public ReconcilePurchasesUseCase(PurchaseRepository purchases, CheckoutStore checkouts,
                                     RequestPaymentUseCase requestPayment, CancelPurchaseUseCase cancelPurchase,
                                     ReturnMoneyUseCase returnMoney, Locks locks, CheckoutPolicy policy, Clock clock) {
        this.purchases = purchases;
        this.checkouts = checkouts;
        this.requestPayment = requestPayment;
        this.cancelPurchase = cancelPurchase;
        this.returnMoney = returnMoney;
        this.locks = locks;
        this.policy = policy;
        this.clock = clock;
    }

    /** Solo una copia del servicio a la vez: si otra ya lo hace, lanza CONFLICT. */
    public void reconcile() {
        locks.exclusively("reconcile", Duration.ZERO, () -> {
            returnMoney.retryOwed();
            final List<Purchase> pending = purchases.findPending();
            pending.forEach(this::reconcile);
            return pending.size();
        });
    }

    private void reconcile(Purchase purchase) {
        final Optional<Checkout> checkout = checkouts.find(purchase.id());
        if (checkout.isEmpty()) {
            cancelPurchase.cancel(purchase.id(), "Se perdió el contexto temporal de la compra pendiente.");
            return;
        }
        switch (checkout.get().state()) {
            case AWAITING_INVENTORY -> awaitInventory(purchase);
            case PAYMENT_RETRY -> retryPayment(checkout.get());
            case AWAITING_PAYMENT_RESULT -> awaitPayment(purchase, checkout.get());
        }
    }

    private void awaitInventory(Purchase purchase) {
        if (!isOlderThan(policy.inventoryTimeout(), purchase.createdAt())) {
            return;
        }
        if (checkouts.isInventoryReserved(purchase.id())) {
            requestPayment.request(purchase.id()); // reservó, pero su aviso no llegó
        } else {
            cancelPurchase.cancel(purchase.id(), "No llegó una decisión de inventario a tiempo.");
        }
    }

    private void retryPayment(Checkout checkout) {
        if (checkout.attempts() >= policy.maxAttempts()) {
            cancelPurchase.cancel(checkout.order().orderId(), "No se logró iniciar el pago tras varios intentos.");
        } else {
            requestAgain(checkout);
        }
    }

    /** Sin respuesta es lo normal mientras la persona paga: se espera a que venza el enlace, más un margen. */
    private void awaitPayment(Purchase purchase, Checkout checkout) {
        final OffsetDateTime expiresAt = checkout.expiresAt() == null ? purchase.createdAt() : checkout.expiresAt();
        if (isOlderThan(policy.resultGrace(), expiresAt)) {
            cancelPurchase.cancel(purchase.id(), "El pago no se completó a tiempo en Wompi.");
            // Si el pago sí se aprobó y el aviso se perdió, se devuelve. Si no hubo cobro, no pasa nada.
            returnMoney.giveBack(purchase.id(), "Compra cancelada por vencimiento.");
        } else if (checkout.attempts() < policy.maxAttempts()) {
            requestAgain(checkout);
        }
    }

    private void requestAgain(Checkout checkout) {
        if (!checkout.wasTriedWithin(policy.retryInterval(), OffsetDateTime.now(clock))) {
            requestPayment.request(checkout.order().orderId());
        }
    }

    private boolean isOlderThan(Duration time, OffsetDateTime moment) {
        return !moment.plus(time).isAfter(OffsetDateTime.now(clock));
    }
}
