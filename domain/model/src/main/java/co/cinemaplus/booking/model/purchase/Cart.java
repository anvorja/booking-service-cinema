package co.cinemaplus.booking.model.purchase;

import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import co.cinemaplus.booking.model.exceptions.BookingException;
import co.cinemaplus.booking.model.exceptions.BookingException.Reason;

/** Lo que la persona quiere comprar: sillas y productos (código y cantidad), nunca montos. */
public record Cart(int movieId, int quantity, Show show, List<String> seats, Map<String, Integer> food) {
    private static final int MAX_TICKETS = 10;
    private static final int MAX_PRODUCTS = 30;
    private static final int MAX_UNITS = 20;
    private static final Pattern SEAT = Pattern.compile("[A-Z]\\d{1,3}");
    private static final Pattern TIME = Pattern.compile("([0-1]?\\d|2[0-3]):[0-5]\\d");

    public Cart {
        require(movieId > 0, "Película inválida.");
        require(quantity >= 1 && quantity <= MAX_TICKETS, "Se pueden comprar entre 1 y 10 boletas.");
        require(show.time() == null || TIME.matcher(show.time()).matches(), "La hora de la función es inválida.");
        require(show.id() == null || show.id() > 0, "La función es inválida.");
        require(seats.isEmpty() || seats.size() == quantity, "Debes elegir una silla por boleta.");
        require(seats.stream().allMatch(seat -> SEAT.matcher(seat).matches()), "Hay sillas inválidas. Ejemplo: A1, J10.");
        require(seats.stream().distinct().count() == seats.size(), "No se pueden repetir sillas.");
        require(food.size() <= MAX_PRODUCTS && food.values().stream().allMatch(units -> units >= 1 && units <= MAX_UNITS),
                "La cantidad de productos es inválida.");
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new BookingException(Reason.MALFORMED, message);
        }
    }
}
