package co.cinemaplus.booking.model.purchase.gateways;

import co.cinemaplus.booking.model.purchase.Refund;

public interface Refunds {
    /** Devuelve el dinero. Pedirlo otra vez no lo devuelve dos veces. */
    Refund request(int orderId);
}
