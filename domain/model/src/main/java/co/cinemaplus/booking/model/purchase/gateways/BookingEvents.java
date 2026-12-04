package co.cinemaplus.booking.model.purchase.gateways;

import java.time.OffsetDateTime;
import co.cinemaplus.booking.model.purchase.Buyer;
import co.cinemaplus.booking.model.purchase.OrderContext;
import co.cinemaplus.booking.model.purchase.PaymentApproval;
import co.cinemaplus.booking.model.purchase.Purchase;
import co.cinemaplus.booking.model.purchase.Ticket;

/** Avisos a los demás servicios. Se guardan con la transacción en curso: no se pierden. */
public interface BookingEvents {
    void orderCreated(Purchase purchase);

    void paymentRequested(OrderContext order, OffsetDateTime expiresAt);

    void inventoryReleased(Purchase purchase);

    void confirmed(PaymentApproval approval);

    void refunded(Purchase purchase, OffsetDateTime when);

    void ticketValidated(Ticket ticket, Buyer staff, OffsetDateTime when);

    /** Aparta un mensaje que no se pudo procesar. */
    void discarded(String topic, String message, String error);
}
