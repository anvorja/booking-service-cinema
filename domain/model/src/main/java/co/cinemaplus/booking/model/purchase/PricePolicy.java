package co.cinemaplus.booking.model.purchase;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Cómo se calcula el total. La web nunca envía montos. */
public record PricePolicy(int preferentialSurcharge, Set<String> preferentialRows, int serviceFee) {

    public int general(Movie movie) {
        return (int) Math.rint(movie.price());
    }

    public int preferential(Movie movie) {
        return general(movie) + preferentialSurcharge;
    }

    /** Sin sillas elegidas, todas las boletas son General. Con comida se suma un solo valor por servicio. */
    public List<PriceLine> quote(Movie movie, Cart cart, Map<Product, Integer> food) {
        final int preferred = (int) cart.seats().stream().filter(this::isPreferential).count();
        final List<PriceLine> lines = new ArrayList<>();
        addTickets(lines, "General", general(movie), cart.quantity() - preferred);
        addTickets(lines, "Preferencial", preferential(movie), preferred);
        food.forEach((product, quantity) -> lines.add(
                new PriceLine(PriceLine.Kind.CONCESSION, product.code(), product.name(), product.price(), quantity)));
        if (!food.isEmpty() && serviceFee > 0) {
            lines.add(new PriceLine(PriceLine.Kind.SERVICE_FEE, "service_fee", "Valor por servicio", serviceFee, 1));
        }
        return lines;
    }

    private boolean isPreferential(String seat) {
        return preferentialRows.contains(seat.substring(0, 1));
    }

    private static void addTickets(List<PriceLine> lines, String category, int price, int quantity) {
        if (quantity > 0) {
            lines.add(new PriceLine(PriceLine.Kind.TICKET, category.toLowerCase(Locale.ROOT), "Boleta " + category, price,
                    quantity));
        }
    }
}
