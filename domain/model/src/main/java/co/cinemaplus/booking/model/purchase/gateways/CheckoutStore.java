package co.cinemaplus.booking.model.purchase.gateways;

import java.util.Optional;
import co.cinemaplus.booking.model.purchase.Checkout;

/** Estado de los cobros pendientes. */
public interface CheckoutStore {
    void save(Checkout checkout);

    Optional<Checkout> find(int orderId);

    void delete(int orderId);

    /** inventory ya reservó el cupo, aunque su aviso no haya llegado. */
    boolean isInventoryReserved(int orderId);
}
