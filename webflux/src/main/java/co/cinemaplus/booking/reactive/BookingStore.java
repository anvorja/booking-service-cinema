package co.cinemaplus.booking.reactive;

import co.cinemaplus.booking.model.purchase.Buyer;
import co.cinemaplus.booking.model.purchase.Movie;
import co.cinemaplus.booking.model.purchase.PriceLine;
import co.cinemaplus.booking.model.purchase.Purchase;
import io.r2dbc.spi.Readable;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

@Component
public class BookingStore {
    private final DatabaseClient db;
    private final TransactionalOperator transaction;
    private final JsonMapper json;

    public BookingStore(DatabaseClient db, TransactionalOperator transaction, JsonMapper json) {
        this.db = db;
        this.transaction = transaction;
        this.json = json;
    }

    public Mono<Buyer> findBuyer(String email) {
        return db.sql("SELECT id, email, first_name, last_name, phone, role FROM users WHERE email = :email AND is_active")
                .bind("email", email).map(row -> new Buyer(number(row, "id"), text(row, "email"), text(row, "first_name"),
                        text(row, "last_name"), text(row, "phone"), text(row, "role"))).one();
    }

    Mono<Movie> findMovie(int id) {
        return db.sql("SELECT * FROM movies WHERE id = :id AND is_active").bind("id", id)
                .map(row -> new Movie(number(row, "id"), text(row, "title"), text(row, "genre"), number(row, "duration"),
                        text(row, "rating"), row.get("price", Double.class), number(row, "available_tickets"),
                        text(row, "poster_url"))).one();
    }

    Mono<Integer> nextId() {
        return db.sql("SELECT nextval('purchases_id_seq')::int AS id").map(row -> number(row, "id")).one();
    }

    Flux<String> findSold(int showtimeId, List<String> seats) {
        return db.sql("SELECT seat_number FROM tickets WHERE showtime_id = :showtime AND seat_number IN (:seats) AND status <> 'CANCELLED'")
                .bind("showtime", showtimeId).bind("seats", seats).map(row -> text(row, "seat_number")).all();
    }

    Mono<Boolean> isCodeFree(String code) {
        return db.sql("SELECT id FROM tickets WHERE ticket_code = :code").bind("code", code).map(row -> false).one().defaultIfEmpty(true);
    }

    Mono<Purchase> add(Purchase purchase) {
        return insertPurchase(purchase).then(Flux.fromIterable(purchase.lines()).concatMap(line -> insertLine(purchase.id(), line)).then())
                .then(announce(purchase)).thenReturn(purchase).as(transaction::transactional);
    }

    private Mono<Void> insertPurchase(Purchase purchase) {
        return db.sql("""
                INSERT INTO purchases (id, user_id, movie_id, quantity, total_amount, status, payment_info, show_date, show_time,
                                       showtime_id, created_at, is_active)
                VALUES (:id, :buyer, :movie, :quantity, :total, 'PENDING', :payment::json, :date, :time, :showtime, :created, true)
                """).bind("id", purchase.id()).bind("buyer", purchase.buyer().id()).bind("movie", purchase.movie().id())
                .bind("quantity", purchase.quantity()).bind("total", purchase.total())
                .bind("payment", json.writeValueAsString(purchase.payment())).bind("date", purchase.show().date())
                .bind("time", purchase.show().time()).bind("showtime", purchase.show().id()).bind("created", purchase.createdAt()).then();
    }

    private Mono<Void> insertLine(int purchaseId, PriceLine line) {
        return db.sql("""
                INSERT INTO purchase_lines (purchase_id, kind, code, description, unit_price, quantity, line_total, is_active)
                VALUES (:purchase, :kind::purchaselinekind, :code, :description, :price, :quantity, :total, true)
                """).bind("purchase", purchaseId).bind("kind", line.kind().name().toLowerCase(Locale.ROOT)).bind("code", line.code())
                .bind("description", line.description()).bind("price", line.unitPrice()).bind("quantity", line.quantity())
                .bind("total", line.total()).then();
    }

    private Mono<Void> announce(Purchase purchase) {
        return db.sql("INSERT INTO booking_outbox (topic, payload) VALUES ('order.created', :payload::json)")
                .bind("payload", json.writeValueAsString(Map.of("order_id", purchase.id(), "user_id", purchase.buyer().id(),
                        "user_email", purchase.buyer().email(), "movie_id", purchase.movie().id(), "quantity", purchase.quantity(),
                        "showtime_id", purchase.show().id()))).then();
    }

    private static String text(Readable row, String column) {
        return row.get(column, String.class);
    }

    private static Integer number(Readable row, String column) {
        return row.get(column, Integer.class);
    }
}
