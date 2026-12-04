package co.cinemaplus.booking.model.purchase.gateways;

import java.time.Duration;
import java.util.function.Supplier;

public interface Locks {
    /** Una sola copia del servicio a la vez. Lanza CONFLICT si sigue ocupado después de la espera. */
    <T> T exclusively(String name, Duration patience, Supplier<T> action);
}
