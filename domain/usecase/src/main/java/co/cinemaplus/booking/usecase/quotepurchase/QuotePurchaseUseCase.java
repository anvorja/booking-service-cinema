package co.cinemaplus.booking.usecase.quotepurchase;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import co.cinemaplus.booking.model.exceptions.BookingException;
import co.cinemaplus.booking.model.exceptions.BookingException.Reason;
import co.cinemaplus.booking.model.purchase.Cart;
import co.cinemaplus.booking.model.purchase.Movie;
import co.cinemaplus.booking.model.purchase.PriceLine;
import co.cinemaplus.booking.model.purchase.PricePolicy;
import co.cinemaplus.booking.model.purchase.Product;
import co.cinemaplus.booking.model.purchase.gateways.Directory;

/** Los precios que ve la persona son los mismos que se cobran. */
public class QuotePurchaseUseCase {
    private final Directory directory;
    private final PricePolicy prices;

    public QuotePurchaseUseCase(Directory directory, PricePolicy prices) {
        this.directory = directory;
        this.prices = prices;
    }

    public Movie movie(int movieId) {
        return directory.findMovie(movieId)
                .orElseThrow(() -> new BookingException(Reason.NOT_FOUND, "Movie not found or not available"));
    }

    public List<Product> menu() {
        return directory.menu();
    }

    public PricePolicy prices() {
        return prices;
    }

    public List<PriceLine> quote(Cart cart) {
        return quote(movie(cart.movieId()), cart);
    }

    public List<PriceLine> quote(Movie movie, Cart cart) {
        return prices.quote(movie, cart, findFood(cart.food()));
    }

    private Map<Product, Integer> findFood(Map<String, Integer> selection) {
        if (selection.isEmpty()) {
            return Map.of();
        }
        final Map<String, Product> found = directory.findProducts(selection.keySet()).stream()
                .collect(Collectors.toMap(Product::code, Function.identity()));
        final List<String> unknown = selection.keySet().stream().filter(code -> !found.containsKey(code)).sorted().toList();
        if (!unknown.isEmpty()) {
            throw new BookingException(Reason.REJECTED, "Productos no disponibles: " + String.join(", ", unknown));
        }
        final Map<Product, Integer> food = new LinkedHashMap<>();
        selection.forEach((code, quantity) -> food.put(found.get(code), quantity));
        return food;
    }
}
