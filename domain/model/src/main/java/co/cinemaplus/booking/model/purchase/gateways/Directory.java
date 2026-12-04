package co.cinemaplus.booking.model.purchase.gateways;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import co.cinemaplus.booking.model.purchase.Buyer;
import co.cinemaplus.booking.model.purchase.Movie;
import co.cinemaplus.booking.model.purchase.MovieChange;
import co.cinemaplus.booking.model.purchase.Product;

/** Copias locales de personas y películas, y el menú de comida. */
public interface Directory {
    Optional<Buyer> findBuyer(String email);

    /** También si está desactivada. */
    Optional<Buyer> findAnyBuyer(String email);

    void saveBuyer(Buyer buyer);

    void setBuyerActive(int id, boolean active);

    Optional<Movie> findMovie(int id);

    void addMovie(MovieChange movie);

    void updateMovie(MovieChange change);

    /** Cantidad negativa: se vendieron. */
    void changeAvailability(int movieId, int tickets);

    List<Product> menu();

    List<Product> findProducts(Collection<String> codes);
}
