package co.cinemaplus.booking.model.purchase.gateways;

import java.util.function.Supplier;

/** Todo lo que hace la acción se guarda junto, o no se guarda nada. */
public interface UnitOfWork {
    <T> T execute(Supplier<T> action);
}
