package co.cinemaplus.booking.store;

import co.cinemaplus.booking.model.purchase.PriceLine;
import co.cinemaplus.booking.model.purchase.Purchase;
import co.cinemaplus.booking.model.purchase.PurchaseFilter;
import co.cinemaplus.booking.model.purchase.PurchaseStatus;
import co.cinemaplus.booking.model.purchase.Show;
import co.cinemaplus.booking.model.purchase.Ticket;
import co.cinemaplus.booking.model.purchase.gateways.PurchaseRepository;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcPurchaseRepository implements PurchaseRepository {
    private static final String SELECT = """
            SELECT p.id, p.quantity, p.total_amount, p.status::text AS status, p.payment_info::text AS payment, p.show_date,
                   p.show_time, p.showtime_id, p.created_at, u.id AS user_id, u.email, u.first_name, u.last_name, u.phone, u.role,
                   m.id AS movie_id, m.title, m.genre, m.duration, m.rating, m.price, m.available_tickets, m.poster_url
            FROM purchases p JOIN users u ON u.id = p.user_id JOIN movies m ON m.id = p.movie_id
            """;

    private final JdbcClient db;
    private final Json json;

    public JdbcPurchaseRepository(JdbcClient db, Json json) {
        this.db = db;
        this.json = json;
    }

    @Override
    public int nextId() {
        return db.sql("SELECT nextval('purchases_id_seq')").query(Integer.class).single();
    }

    @Override
    public void add(Purchase purchase, String attempt) {
        final Show show = purchase.show();
        db.sql("""
                INSERT INTO purchases (id, user_id, movie_id, quantity, total_amount, status, payment_info, show_date, show_time,
                                       showtime_id, idempotency_key, created_at, is_active)
                VALUES (?, ?, ?, ?, ?, ?::purchasestatus, ?::json, ?, ?, ?, ?, ?, true)
                """)
                .params(purchase.id(), purchase.buyer().id(), purchase.movie().id(), purchase.quantity(), purchase.total(),
                        purchase.status().name(), json.write(purchase.payment()), show.date(), show.time(), show.id(), attempt,
                        purchase.createdAt())
                .update();
        purchase.lines().forEach(line -> addLine(purchase.id(), line));
    }

    private void addLine(int purchaseId, PriceLine line) {
        db.sql("""
                INSERT INTO purchase_lines (purchase_id, kind, code, description, unit_price, quantity, line_total, is_active)
                VALUES (?, ?::purchaselinekind, ?, ?, ?, ?, ?, true)
                """)
                .params(purchaseId, line.kind().name().toLowerCase(Locale.ROOT), line.code(), line.description(), line.unitPrice(),
                        line.quantity(), line.total())
                .update();
    }

    @Override
    public void update(Purchase purchase) {
        db.sql("UPDATE purchases SET status = ?::purchasestatus, payment_info = ?::json, updated_at = now() WHERE id = ?")
                .params(purchase.status().name(), json.write(purchase.payment()), purchase.id()).update();
    }

    @Override
    public Optional<Purchase> find(int id) {
        return withDetails(db.sql(SELECT + "WHERE p.id = ?").param(id).query(this::toPurchase).list()).stream().findFirst();
    }

    @Override
    public Optional<Purchase> lock(int id) {
        return db.sql(SELECT + "WHERE p.id = ? FOR UPDATE OF p").param(id).query(this::toPurchase).optional();
    }

    @Override
    public Optional<Purchase> findByAttempt(int buyerId, String attempt) {
        return withDetails(db.sql(SELECT + "WHERE p.user_id = ? AND p.idempotency_key = ?").params(buyerId, attempt)
                .query(this::toPurchase).list()).stream().findFirst();
    }

    @Override
    public void forgetAttempt(int id) {
        db.sql("UPDATE purchases SET idempotency_key = NULL WHERE id = ?").param(id).update();
    }

    @Override
    public List<Purchase> search(PurchaseFilter filter) {
        return withDetails(db.sql(SELECT + """
                WHERE (:buyer::int IS NULL OR p.user_id = :buyer) AND (:movie::int IS NULL OR p.movie_id = :movie)
                  AND (:status::text IS NULL OR p.status = :status::purchasestatus)
                ORDER BY p.created_at DESC, p.id DESC OFFSET :skip LIMIT :limit
                """)
                .param("buyer", filter.buyerId()).param("movie", filter.movieId())
                .param("status", filter.status() == null ? null : filter.status().name())
                .param("skip", filter.skip()).param("limit", filter.limit()).query(this::toPurchase).list());
    }

    @Override
    public List<Purchase> findPending() {
        return db.sql(SELECT + "WHERE p.status = 'PENDING' ORDER BY p.created_at").query(this::toPurchase).list();
    }

    @Override
    public List<Integer> findOwedRefunds() {
        return db.sql("SELECT id FROM purchases WHERE status = 'CANCELLED' AND payment_info->>'refund_pending' IS NOT NULL")
                .query(Integer.class).list();
    }

    private List<Purchase> withDetails(List<Purchase> purchases) {
        if (purchases.isEmpty()) {
            return purchases;
        }
        final List<Integer> ids = purchases.stream().map(Purchase::id).toList();
        final Map<Integer, List<Ticket>> tickets = db.sql(JdbcTicketRepository.SELECT + "WHERE purchase_id IN (:ids) ORDER BY id")
                .param("ids", ids).query(JdbcTicketRepository::toTicket).list().stream()
                .collect(Collectors.groupingBy(Ticket::purchaseId));
        final Map<Integer, List<LineRow>> lines = db.sql("""
                SELECT purchase_id, kind::text AS kind, code, description, unit_price, quantity
                FROM purchase_lines WHERE purchase_id IN (:ids) ORDER BY id
                """).param("ids", ids).query(LineRow.class).list().stream().collect(Collectors.groupingBy(LineRow::purchaseId));
        return purchases.stream().map(purchase -> purchase.withDetails(
                lines.getOrDefault(purchase.id(), List.of()).stream().map(LineRow::toLine).toList(),
                tickets.getOrDefault(purchase.id(), List.of()))).toList();
    }

    private Purchase toPurchase(ResultSet row, int index) throws SQLException {
        return new Purchase(row.getInt("id"), JdbcDirectory.toBuyer(row, "user_id"), JdbcDirectory.toMovie(row, "movie_id"),
                new Show(row.getObject("showtime_id", Integer.class), row.getObject("show_date", LocalDate.class),
                        row.getString("show_time")),
                row.getInt("quantity"), row.getDouble("total_amount"), PurchaseStatus.valueOf(row.getString("status")),
                json.read(row.getString("payment")), List.of(), List.of(), row.getObject("created_at", OffsetDateTime.class));
    }

    record LineRow(int purchaseId, String kind, String code, String description, int unitPrice, int quantity) {
        PriceLine toLine() {
            return new PriceLine(PriceLine.Kind.valueOf(kind.toUpperCase(Locale.ROOT)), code, description, unitPrice, quantity);
        }
    }
}
