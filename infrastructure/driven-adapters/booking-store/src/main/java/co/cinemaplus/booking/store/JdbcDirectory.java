package co.cinemaplus.booking.store;

import co.cinemaplus.booking.model.purchase.Buyer;
import co.cinemaplus.booking.model.purchase.Movie;
import co.cinemaplus.booking.model.purchase.MovieChange;
import co.cinemaplus.booking.model.purchase.Product;
import co.cinemaplus.booking.model.purchase.gateways.Directory;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcDirectory implements Directory {
    private static final String BUYER = "SELECT id, email, first_name, last_name, phone, role FROM users WHERE email = ?";
    private static final String PRODUCT = "SELECT code, category, name, description, price FROM concession_items WHERE is_active ";

    private final JdbcClient db;

    public JdbcDirectory(JdbcClient db) {
        this.db = db;
    }

    @Override
    public Optional<Buyer> findBuyer(String email) {
        return db.sql(BUYER + " AND is_active").param(email).query(Buyer.class).optional();
    }

    @Override
    public Optional<Buyer> findAnyBuyer(String email) {
        return db.sql(BUYER).param(email).query(Buyer.class).optional();
    }

    @Override
    public void saveBuyer(Buyer buyer) {
        db.sql("""
                INSERT INTO users (id, email, first_name, last_name, phone, role, is_active) VALUES (?, ?, ?, ?, ?, ?, true)
                ON CONFLICT (id) DO UPDATE SET email = EXCLUDED.email, first_name = EXCLUDED.first_name,
                    last_name = EXCLUDED.last_name, phone = EXCLUDED.phone, role = EXCLUDED.role, updated_at = now()
                """)
                .params(buyer.id(), buyer.email(), buyer.firstName(), buyer.lastName(), buyer.phone(), buyer.role()).update();
    }

    @Override
    public void setBuyerActive(int id, boolean active) {
        db.sql("UPDATE users SET is_active = ?, updated_at = now() WHERE id = ?").params(active, id).update();
    }

    @Override
    public Optional<Movie> findMovie(int id) {
        return db.sql("SELECT * FROM movies WHERE id = ? AND is_active").param(id)
                .query((row, index) -> toMovie(row, "id")).optional();
    }

    @Override
    public void addMovie(MovieChange movie) {
        db.sql("""
                INSERT INTO movies (id, title, genre, duration, rating, price, available_tickets, max_capacity, poster_url, is_active)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, true) ON CONFLICT (id) DO NOTHING
                """)
                .params(movie.id(), movie.title(), movie.genre(), movie.duration(), movie.rating(), movie.price(),
                        movie.availableTickets(), movie.maxCapacity(), movie.posterUrl())
                .update();
    }

    @Override
    public void updateMovie(MovieChange change) {
        db.sql("""
                UPDATE movies SET title = coalesce(?, title), genre = coalesce(?, genre), duration = coalesce(?, duration),
                    rating = coalesce(?, rating), price = coalesce(?, price),
                    available_tickets = coalesce(?, available_tickets), max_capacity = coalesce(?, max_capacity),
                    poster_url = coalesce(?, poster_url), is_active = coalesce(?, is_active), updated_at = now()
                WHERE id = ?
                """)
                .params(change.title(), change.genre(), change.duration(), change.rating(), change.price(),
                        change.availableTickets(), change.maxCapacity(), change.posterUrl(), change.active(), change.id())
                .update();
    }

    @Override
    public void changeAvailability(int movieId, int tickets) {
        db.sql("UPDATE movies SET available_tickets = greatest(available_tickets + ?, 0) WHERE id = ?")
                .params(tickets, movieId).update();
    }

    @Override
    public List<Product> menu() {
        return db.sql(PRODUCT + "ORDER BY sort_order, id").query(Product.class).list();
    }

    @Override
    public List<Product> findProducts(Collection<String> codes) {
        return db.sql(PRODUCT + "AND code IN (:codes)").param("codes", codes).query(Product.class).list();
    }

    static Buyer toBuyer(ResultSet row, String id) throws SQLException {
        return new Buyer(row.getInt(id), row.getString("email"), row.getString("first_name"), row.getString("last_name"),
                row.getString("phone"), row.getString("role"));
    }

    static Movie toMovie(ResultSet row, String id) throws SQLException {
        return new Movie(row.getInt(id), row.getString("title"), row.getString("genre"), row.getObject("duration", Integer.class),
                row.getString("rating"), row.getDouble("price"), row.getInt("available_tickets"), row.getString("poster_url"));
    }
}
