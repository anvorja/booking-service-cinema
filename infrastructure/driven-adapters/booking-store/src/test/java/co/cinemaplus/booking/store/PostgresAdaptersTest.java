package co.cinemaplus.booking.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import co.cinemaplus.booking.model.exceptions.SeatTakenException;
import co.cinemaplus.booking.model.purchase.Buyer;
import co.cinemaplus.booking.model.purchase.Movie;
import co.cinemaplus.booking.model.purchase.PriceLine;
import co.cinemaplus.booking.model.purchase.Purchase;
import co.cinemaplus.booking.model.purchase.Show;
import co.cinemaplus.booking.model.purchase.TicketSlip;
import com.zaxxer.hikari.HikariDataSource;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

/** Los adaptadores contra el mismo PostgreSQL que usa el servicio: lo que un doble en memoria no puede probar. */
@Testcontainers
class PostgresAdaptersTest {
    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");
    private static final Buyer ANA = new Buyer(1, "ana@example.com", "Ana", "Ruiz", "300", "customer");
    private static final Movie MOVIE = new Movie(1, "Los Domingos", "Familia", 150, "PG", 20_000, 90, null);
    private static final Duration HOLD = Duration.ofMillis(700);

    private static HikariDataSource dataSource;
    private static TransactionTemplate transaction;
    private static JdbcPurchaseRepository purchases;
    private static JdbcTicketRepository tickets;

    @BeforeAll
    static void createSchema() {
        dataSource = (HikariDataSource) new DatabaseConfig().dataSource(new DatabaseSettings(url(), true));
        transaction = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        final JdbcClient db = JdbcClient.create(dataSource);
        new DatabaseConfig().schemaReady(dataSource, new DatabaseSettings(url(), true), transaction);
        db.sql("INSERT INTO users (id, email, first_name, last_name, phone, role, is_active) "
                + "VALUES (1, 'ana@example.com', 'Ana', 'Ruiz', '300', 'customer', true)").update();
        db.sql("INSERT INTO movies (id, title, price, available_tickets, max_capacity, is_active) "
                + "VALUES (1, 'Los Domingos', 20000, 90, 90, true)").update();
        purchases = new JdbcPurchaseRepository(db, new Json(JsonMapper.shared()));
        tickets = new JdbcTicketRepository(db);
    }

    @AfterAll
    static void close() {
        dataSource.close();
    }

    @Test
    void whenTwoReplicasStartAtOnce_shouldCreateTheSchemaWithoutFailing() {
        final DataSource other = new DatabaseConfig().dataSource(new DatabaseSettings(url(), true));
        final TransactionTemplate otherTransaction = new TransactionTemplate(new DataSourceTransactionManager(other));

        final var first = CompletableFuture.runAsync(
                () -> new DatabaseConfig().schemaReady(dataSource, new DatabaseSettings(url(), true), transaction));
        final var second = CompletableFuture.runAsync(
                () -> new DatabaseConfig().schemaReady(other, new DatabaseSettings(url(), true), otherTransaction));

        assertThatCode(() -> CompletableFuture.allOf(first, second).get(30, TimeUnit.SECONDS)).doesNotThrowAnyException();
        ((HikariDataSource) other).close();
    }

    @Test
    void whenASeatIsSoldTwice_shouldRefuseTheSecondSale() {
        final Purchase first = newPurchase(11);
        final Purchase second = newPurchase(11);
        tickets.issue(first, List.of(slip("A1")));

        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> tickets.issue(second, List.of(slip("A1")))))
                .isInstanceOf(SeatTakenException.class);
        assertThat(tickets.findSold(11, List.of("A1", "A2"))).containsExactly("A1");
    }

    @Test
    void whenTheTicketsAreCancelled_shouldLetTheSeatBeSoldAgain() {
        final Purchase refunded = newPurchase(12);
        tickets.issue(refunded, List.of(slip("B1")));
        tickets.cancelAll(refunded.id());

        assertThatCode(() -> tickets.issue(newPurchase(12), List.of(slip("B1")))).doesNotThrowAnyException();
    }

    @Test
    void whenTwoActorsLockTheSamePurchase_shouldMakeTheSecondWait() throws Exception {
        final int id = newPurchase(13).id();
        final CountDownLatch locked = new CountDownLatch(1);

        final var holder = CompletableFuture.runAsync(() -> transaction.executeWithoutResult(status -> {
            purchases.lock(id);
            locked.countDown();
            sleep(HOLD);
        }));
        locked.await(5, TimeUnit.SECONDS);
        final long start = System.nanoTime();
        transaction.executeWithoutResult(status -> purchases.lock(id));
        final Duration waited = Duration.ofNanos(System.nanoTime() - start);
        holder.get(5, TimeUnit.SECONDS);

        assertThat(waited).isGreaterThan(HOLD.dividedBy(2));
    }

    @Test
    void whenAPurchaseIsSaved_shouldReadItBackByItsAttempt() {
        final String attempt = UUID.randomUUID().toString();
        final Purchase saved = newPurchase(14, attempt);

        final Purchase found = purchases.findByAttempt(ANA.id(), attempt).orElseThrow();

        assertThat(found.id()).isEqualTo(saved.id());
        assertThat(found.show()).isEqualTo(saved.show());
        assertThat(found.payment()).containsEntry("status", "pending_inventory");
        assertThat(found.lines()).hasSize(1);
    }

    private static Purchase newPurchase(int showtimeId) {
        return newPurchase(showtimeId, null);
    }

    private static Purchase newPurchase(int showtimeId, String attempt) {
        final Purchase purchase = Purchase.start(purchases.nextId(), ANA, MOVIE,
                new Show(showtimeId, LocalDate.of(2026, 12, 10), "19:00"), 1, 20_000, Map.of(),
                List.of(new PriceLine(PriceLine.Kind.TICKET, "general", "Boleta", 20_000, 1)),
                OffsetDateTime.now(ZoneOffset.UTC));
        purchases.add(purchase, attempt);
        return purchase;
    }

    private static TicketSlip slip(String seat) {
        return new TicketSlip(UUID.randomUUID().toString().substring(0, 8), seat, "ACTIVE");
    }

    private static String url() {
        return "postgresql://%s:%s@%s:%d/%s".formatted(POSTGRES.getUsername(), POSTGRES.getPassword(), POSTGRES.getHost(),
                POSTGRES.getMappedPort(PostgreSQLContainer.POSTGRESQL_PORT), POSTGRES.getDatabaseName());
    }

    private static void sleep(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
