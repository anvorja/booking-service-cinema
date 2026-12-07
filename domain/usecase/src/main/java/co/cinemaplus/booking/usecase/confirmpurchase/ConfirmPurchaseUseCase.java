package co.cinemaplus.booking.usecase.confirmpurchase;

import java.util.LinkedHashMap;
import java.util.Map;

import co.cinemaplus.booking.model.exceptions.SeatTakenException;
import co.cinemaplus.booking.model.purchase.OrderContext;
import co.cinemaplus.booking.model.purchase.PaymentApproval;
import co.cinemaplus.booking.model.purchase.Purchase;
import co.cinemaplus.booking.model.purchase.PurchaseStage;
import co.cinemaplus.booking.model.purchase.PurchaseStatus;
import co.cinemaplus.booking.model.purchase.gateways.BookingEvents;
import co.cinemaplus.booking.model.purchase.gateways.CheckoutStore;
import co.cinemaplus.booking.model.purchase.gateways.Directory;
import co.cinemaplus.booking.model.purchase.gateways.PurchaseRepository;
import co.cinemaplus.booking.model.purchase.gateways.SeatHolds;
import co.cinemaplus.booking.model.purchase.gateways.TicketRepository;
import co.cinemaplus.booking.model.purchase.gateways.UnitOfWork;
import co.cinemaplus.booking.usecase.cancelpurchase.CancelPurchaseUseCase;
import co.cinemaplus.booking.usecase.returnmoney.ReturnMoneyUseCase;

/** La compra se pagó: se emiten las boletas. Si ya no se puede entregar, se devuelve el dinero. */
public class ConfirmPurchaseUseCase {
    private final PurchaseRepository purchases;
    private final TicketRepository tickets;
    private final Directory directory;
    private final CheckoutStore checkouts;
    private final SeatHolds holds;
    private final BookingEvents events;
    private final UnitOfWork unitOfWork;
    private final CancelPurchaseUseCase cancelPurchase;
    private final ReturnMoneyUseCase returnMoney;

    public ConfirmPurchaseUseCase(PurchaseRepository purchases, TicketRepository tickets, Directory directory,
                                  CheckoutStore checkouts, SeatHolds holds, BookingEvents events, UnitOfWork unitOfWork,
                                  CancelPurchaseUseCase cancelPurchase, ReturnMoneyUseCase returnMoney) {
        this.purchases = purchases;
        this.tickets = tickets;
        this.directory = directory;
        this.checkouts = checkouts;
        this.holds = holds;
        this.events = events;
        this.unitOfWork = unitOfWork;
        this.cancelPurchase = cancelPurchase;
        this.returnMoney = returnMoney;
    }

    public void confirm(PaymentApproval approval) {
        final int orderId = approval.order().orderId();
        switch (tryToConfirm(approval)) {
            case CONFIRMED -> release(approval.order());
            case LATE -> returnMoney.giveBack(orderId, "El pago llegó cuando la compra ya estaba cancelada.");
            case SEAT_SOLD -> {
                cancelPurchase.cancel(orderId, "Una de tus sillas ya fue vendida a otra persona. Te devolvemos el pago.");
                returnMoney.giveBack(orderId, "Doble venta de una silla.");
            }
            case ALREADY_DONE -> { }
        }
    }

    private Outcome tryToConfirm(PaymentApproval approval) {
        try {
            return unitOfWork.execute(() -> purchases.lock(approval.order().orderId())
                    .map(purchase -> confirm(purchase, approval)).orElse(Outcome.ALREADY_DONE));
        } catch (SeatTakenException e) {
            return Outcome.SEAT_SOLD; // otra compra emitió la misma silla mientras tanto
        }
    }

    private Outcome confirm(Purchase purchase, PaymentApproval approval) {
        if (!purchase.canMoveTo(PurchaseStage.CONFIRMED)) {
            // Confirmada: el aviso llegó repetido. Cualquier otro paso: el pago llegó tarde y se devuelve.
            return purchase.is(PurchaseStatus.CONFIRMED) ? Outcome.ALREADY_DONE : Outcome.LATE;
        }
        final OrderContext order = approval.order();
        if (!tickets.findSold(purchase, order.seats()).isEmpty()) {
            return Outcome.SEAT_SOLD;
        }
        tickets.issue(purchase, order.tickets());
        directory.changeAvailability(purchase.movie().id(), -purchase.quantity());
        purchases.update(purchase.moveTo(PurchaseStage.CONFIRMED, describe(approval)));
        events.confirmed(approval);
        return Outcome.CONFIRMED;
    }

    private static Map<String, Object> describe(PaymentApproval approval) {
        final Map<String, Object> payment = new LinkedHashMap<>();
        payment.put("transaction_id", approval.transactionId());
        payment.put("payment_reference", approval.reference());
        payment.put("payment_method_type", approval.methodType());
        payment.put("last_four", approval.lastFour());
        return payment;
    }

    private void release(OrderContext order) {
        if (order.showtimeId() != null) {
            holds.release(order.showtimeId(), order.seats(), order.orderId());
        }
        checkouts.delete(order.orderId());
    }

    private enum Outcome { CONFIRMED, ALREADY_DONE, LATE, SEAT_SOLD }
}
