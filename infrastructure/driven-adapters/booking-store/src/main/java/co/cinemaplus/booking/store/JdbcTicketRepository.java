package co.cinemaplus.booking.store;

import co.cinemaplus.booking.model.exceptions.BookingException;
import co.cinemaplus.booking.model.exceptions.BookingException.Reason;
import co.cinemaplus.booking.model.purchase.Purchase;
import co.cinemaplus.booking.model.purchase.SeatQuery;
import co.cinemaplus.booking.model.purchase.Show;
import co.cinemaplus.booking.model.purchase.Ticket;
import co.cinemaplus.booking.model.purchase.TicketSlip;
import co.cinemaplus.booking.model.purchase.TicketStatus;
import co.cinemaplus.booking.model.purchase.gateways.TicketRepository;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcTicketRepository implements TicketRepository {
    static final String SELECT =
            "SELECT id, purchase_id, ticket_code, seat_number, status::text AS status, created_at FROM tickets ";

    private final JdbcClient db;

    public JdbcTicketRepository(JdbcClient db) {
        this.db = db;
    }

    @Override
    public boolean isCodeFree(String code) {
        return find(code).isEmpty();
    }

    /** El índice ix_ticket_showtime_seat es la última barrera contra vender dos veces una silla. */
    @Override
    public void issue(Purchase purchase, List<TicketSlip> slips) {
        try {
            slips.forEach(slip -> db.sql("""
                    INSERT INTO tickets (purchase_id, ticket_code, seat_number, showtime_id, status)
                    VALUES (?, ?, ?, ?, 'ACTIVE')
                    """).params(purchase.id(), slip.code(), slip.seat(), purchase.show().id()).update());
        } catch (DuplicateKeyException e) {
            throw new BookingException(Reason.CONFLICT, "Una de las sillas ya fue vendida.");
        }
    }

    /** Las compras antiguas no tienen función: se comparan por película, fecha y hora. */
    @Override
    public List<String> findSold(Purchase purchase, Collection<String> seats) {
        final Show show = purchase.show();
        if (show.id() != null) {
            return findSold(show.id(), seats);
        }
        return seats.isEmpty() || show.date() == null ? List.of() : db.sql("""
                SELECT t.seat_number FROM tickets t JOIN purchases p ON p.id = t.purchase_id
                WHERE p.movie_id = :movie AND p.show_date = :date AND p.show_time = :time AND p.status = 'CONFIRMED'
                  AND t.seat_number IN (:seats) AND t.status <> 'CANCELLED'
                """).param("movie", purchase.movie().id()).param("date", show.date()).param("time", show.time())
                .param("seats", seats).query(String.class).list();
    }

    @Override
    public List<String> findSold(int showtimeId, Collection<String> seats) {
        return seats.isEmpty() ? List.of() : db.sql("""
                SELECT seat_number FROM tickets
                WHERE showtime_id = :showtime AND seat_number IN (:seats) AND status <> 'CANCELLED' ORDER BY seat_number
                """).param("showtime", showtimeId).param("seats", seats).query(String.class).list();
    }

    /** También las boletas y compras antiguas sin función, si se sabe la película y la fecha. */
    @Override
    public List<String> findOccupied(SeatQuery query) {
        return db.sql("""
                SELECT DISTINCT t.seat_number FROM tickets t JOIN purchases p ON p.id = t.purchase_id
                WHERE t.status <> 'CANCELLED' AND p.status = 'CONFIRMED'
                  AND (t.showtime_id = :showtime OR p.showtime_id = :showtime
                       OR (p.showtime_id IS NULL AND p.movie_id = :movie::int AND p.show_date = :date::date
                           AND (p.show_time IS NULL OR p.show_time = :time::text)))
                """).param("showtime", query.showtimeId()).param("movie", query.movieId()).param("date", query.show().date())
                .param("time", query.show().time()).query(String.class).list();
    }

    @Override
    public Optional<Ticket> find(String code) {
        return db.sql(SELECT + "WHERE ticket_code = ?").param(code).query(JdbcTicketRepository::toTicket).optional();
    }

    @Override
    public void update(Ticket ticket, TicketStatus status) {
        db.sql("UPDATE tickets SET status = ?::ticketstatus, updated_at = now() WHERE id = ?")
                .params(status.name(), ticket.id()).update();
    }

    @Override
    public void cancelAll(int purchaseId) {
        db.sql("UPDATE tickets SET status = 'CANCELLED', updated_at = now() WHERE purchase_id = ?").param(purchaseId).update();
    }

    @Override
    public boolean isSeatUsed(Ticket ticket) {
        return db.sql("""
                SELECT EXISTS (
                    SELECT 1 FROM tickets mine JOIN purchases bought ON bought.id = mine.purchase_id
                    JOIN tickets other ON other.seat_number = mine.seat_number AND other.id <> mine.id AND other.status = 'USED'
                    JOIN purchases p ON p.id = other.purchase_id
                    WHERE mine.id = ? AND (other.showtime_id = mine.showtime_id
                        OR (mine.showtime_id IS NULL AND p.movie_id = bought.movie_id AND p.show_date = bought.show_date
                            AND p.show_time = bought.show_time)))
                """).param(ticket.id()).query(Boolean.class).single();
    }

    @Override
    public boolean hasUsedTicket(int buyerId, int movieId) {
        return db.sql("""
                SELECT EXISTS (SELECT 1 FROM tickets t JOIN purchases p ON p.id = t.purchase_id
                               WHERE p.user_id = ? AND p.movie_id = ? AND t.status = 'USED')
                """).params(buyerId, movieId).query(Boolean.class).single();
    }

    static Ticket toTicket(ResultSet row, int index) throws SQLException {
        return new Ticket(row.getInt("id"), row.getInt("purchase_id"), row.getString("ticket_code"), row.getString("seat_number"),
                TicketStatus.valueOf(row.getString("status")), row.getObject("created_at", OffsetDateTime.class));
    }
}
