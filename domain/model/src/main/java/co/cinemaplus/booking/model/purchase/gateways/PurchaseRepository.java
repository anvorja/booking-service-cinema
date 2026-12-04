package co.cinemaplus.booking.model.purchase.gateways;

import java.util.List;
import java.util.Optional;
import co.cinemaplus.booking.model.purchase.Purchase;
import co.cinemaplus.booking.model.purchase.PurchaseFilter;

public interface PurchaseRepository {
    int nextId();

    /** attempt: identifica el intento de compra; nulo si no se envió. */
    void add(Purchase purchase, String attempt);

    /** Guarda el estado y cómo va el pago. */
    void update(Purchase purchase);

    Optional<Purchase> find(int id);

    /** La bloquea hasta que termine la transacción: otra copia puede estar cambiándola. No trae boletas ni líneas. */
    Optional<Purchase> lock(int id);

    Optional<Purchase> findByAttempt(int buyerId, String attempt);

    void forgetAttempt(int id);

    List<Purchase> search(PurchaseFilter filter);

    List<Purchase> findPending();

    /** Canceladas con dinero por devolver. */
    List<Integer> findOwedRefunds();
}
