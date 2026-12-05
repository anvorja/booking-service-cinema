package co.cinemaplus.booking.usecase.refundpurchase;

import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import co.cinemaplus.booking.model.exceptions.BookingException;
import co.cinemaplus.booking.model.exceptions.BookingException.Reason;
import co.cinemaplus.booking.model.purchase.Buyer;
import co.cinemaplus.booking.model.purchase.Purchase;
import co.cinemaplus.booking.model.purchase.PurchaseStage;
import co.cinemaplus.booking.model.purchase.TicketStatus;
import co.cinemaplus.booking.model.purchase.Refund;
import co.cinemaplus.booking.model.purchase.gateways.BookingEvents;
import co.cinemaplus.booking.model.purchase.gateways.Directory;
import co.cinemaplus.booking.model.purchase.gateways.Locks;
import co.cinemaplus.booking.model.purchase.gateways.PurchaseRepository;
import co.cinemaplus.booking.model.purchase.gateways.Refunds;
import co.cinemaplus.booking.model.purchase.gateways.TicketRepository;
import co.cinemaplus.booking.model.purchase.gateways.UnitOfWork;

/** La persona cancela una compra pagada, hasta media hora antes de la función. */
public class RefundPurchaseUseCase {
    private static final Duration NOTICE = Duration.ofMinutes(30);

    private final PurchaseRepository purchases;
    private final TicketRepository tickets;
    private final Directory directory;
    private final Refunds refunds;
    private final BookingEvents events;
    private final UnitOfWork unitOfWork;
    private final Locks locks;
    private final Clock clock;

    public RefundPurchaseUseCase(PurchaseRepository purchases, TicketRepository tickets, Directory directory,
                                 Refunds refunds, BookingEvents events, UnitOfWork unitOfWork, Locks locks, Clock clock) {
        this.purchases = purchases;
        this.tickets = tickets;
        this.directory = directory;
        this.refunds = refunds;
        this.events = events;
        this.unitOfWork = unitOfWork;
        this.locks = locks;
        this.clock = clock;
    }

    /** Se puede pulsar dos veces, y cada petición llegar a una copia distinta: solo la primera reembolsa. */
    public Purchase refund(int orderId, Buyer buyer) {
        return locks.exclusively("refund:" + orderId, Duration.ZERO, () -> {
            check(purchases.find(orderId).filter(purchase -> purchase.buyer().id() == buyer.id())
                    .orElseThrow(RefundPurchaseUseCase::notFound));
            final Refund refund = refunds.request(orderId);
            unitOfWork.execute(() -> apply(orderId, refund));
            return purchases.find(orderId).orElseThrow(RefundPurchaseUseCase::notFound);
        });
    }

    private void check(Purchase purchase) {
        requireConfirmed(purchase);
        if (purchase.tickets().stream().anyMatch(ticket -> ticket.status() == TicketStatus.USED)) {
            throw rejected("No se puede cancelar: una de las boletas ya se usó.");
        }
        final OffsetDateTime now = OffsetDateTime.now(clock);
        if (purchase.show().startsBefore(now)) {
            throw rejected("No se puede cancelar una función que ya ocurrió.");
        }
        if (purchase.show().startsBefore(now.plus(NOTICE))) {
            throw rejected("No se puede cancelar con menos de 30 minutos antes de la función.");
        }
    }

    private int apply(int orderId, Refund refund) {
        final Purchase purchase = purchases.lock(orderId).orElseThrow(RefundPurchaseUseCase::notFound);
        requireConfirmed(purchase);
        final Map<String, Object> result = new LinkedHashMap<>();
        result.put("refund_status", refund.status());
        result.put("refund_detail", refund.detail());
        final Purchase refunded = purchase.moveTo(PurchaseStage.REFUNDED, result);
        purchases.update(refunded);
        tickets.cancelAll(orderId);
        directory.changeAvailability(purchase.movie().id(), purchase.quantity());
        events.refunded(refunded, OffsetDateTime.now(clock));
        return orderId;
    }

    private static void requireConfirmed(Purchase purchase) {
        if (!purchase.canMoveTo(PurchaseStage.REFUNDED)) {
            throw rejected("No se puede cancelar una compra con estado '%s'"
                    .formatted(purchase.status().name().toLowerCase(Locale.ROOT)));
        }
    }

    private static BookingException rejected(String message) {
        return new BookingException(Reason.REJECTED, message);
    }

    private static BookingException notFound() {
        return new BookingException(Reason.NOT_FOUND, "Compra no encontrada");
    }
}
