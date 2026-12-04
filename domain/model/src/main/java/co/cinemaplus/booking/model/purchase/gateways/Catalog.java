package co.cinemaplus.booking.model.purchase.gateways;

import java.time.LocalDate;
import java.util.Map;
import java.util.Optional;
import co.cinemaplus.booking.model.purchase.Showtime;

/** catalog-service. Lanza UNAVAILABLE si no responde. */
public interface Catalog {
    Optional<Showtime> findShowtime(int movieId, int showtimeId);

    /** Para clientes que no envían la función. Vacío también si no responde. */
    Optional<Integer> findShowtimeId(int movieId, LocalDate date, String time);

    /** Estado de cada silla. Vacío si la sala no tiene mapa. */
    Optional<Map<String, String>> findSeats(int movieId, int showtimeId);
}
