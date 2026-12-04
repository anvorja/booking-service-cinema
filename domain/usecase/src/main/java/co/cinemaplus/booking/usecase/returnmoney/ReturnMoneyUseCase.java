package co.cinemaplus.booking.usecase.returnmoney;

import java.util.LinkedHashMap;
import java.util.Map;

import co.cinemaplus.booking.model.exceptions.BookingException;
import co.cinemaplus.booking.model.purchase.Refund;
import co.cinemaplus.booking.model.purchase.gateways.PurchaseRepository;
import co.cinemaplus.booking.model.purchase.gateways.Refunds;
import co.cinemaplus.booking.model.purchase.gateways.UnitOfWork;

/**
 * Devuelve un pago de una compra que no se puede entregar. Queda anotado antes de pedirlo: si payment-service no
 * responde, se reintenta hasta lograrlo.
 */
public class ReturnMoneyUseCase {
    private static final String OWED = "refund_pending";

    private final PurchaseRepository purchases;
    private final Refunds refunds;
    private final UnitOfWork unitOfWork;

    public ReturnMoneyUseCase(PurchaseRepository purchases, Refunds refunds, UnitOfWork unitOfWork) {
        this.purchases = purchases;
        this.refunds = refunds;
        this.unitOfWork = unitOfWork;
    }

    /** true si ya se resolvió. */
    public boolean giveBack(int orderId, String reason) {
        note(orderId, Map.of(OWED, reason));
        return tryAgain(orderId);
    }

    public void retryOwed() {
        purchases.findOwedRefunds().forEach(this::tryAgain);
    }

    private boolean tryAgain(int orderId) {
        final Refund refund;
        try {
            refund = refunds.request(orderId);
        } catch (BookingException e) {
            return false;
        }
        final Map<String, Object> result = new LinkedHashMap<>();
        result.put(OWED, null);
        result.put("refund_status", refund.status());
        result.put("refund_detail", refund.detail());
        note(orderId, result);
        return true;
    }

    private void note(int orderId, Map<String, Object> changes) {
        unitOfWork.execute(() -> {
            purchases.lock(orderId).ifPresent(purchase -> purchases.update(purchase.with(purchase.status(), changes)));
            return orderId;
        });
    }
}
