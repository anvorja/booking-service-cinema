package co.cinemaplus.booking.api;

import co.cinemaplus.booking.model.exceptions.BookingException;
import co.cinemaplus.booking.model.exceptions.BookingException.Reason;
import co.cinemaplus.booking.model.purchase.Cart;
import co.cinemaplus.booking.model.purchase.Show;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Lo que envía la web. Nunca lleva montos ni datos de pago. */
record PurchaseBody(int movieId, int quantity, LocalDate showDate, String showTime, Integer showtimeId, List<String> selectedSeats,
                    List<Item> concessions) {
    Cart toCart() {
        final Map<String, Integer> food = new LinkedHashMap<>();
        Objects.requireNonNullElse(concessions, List.<Item>of()).forEach(item -> {
            if (food.put(item.code(), item.quantity()) != null) {
                throw new BookingException(Reason.MALFORMED, "Cada producto va una sola vez, con su cantidad.");
            }
        });
        return new Cart(movieId, quantity, new Show(showtimeId, showDate, showTime),
                Objects.requireNonNullElse(selectedSeats, List.of()), food);
    }

    record Item(String code, int quantity) { }
}
