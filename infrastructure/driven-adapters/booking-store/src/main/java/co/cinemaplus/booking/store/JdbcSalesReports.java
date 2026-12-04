package co.cinemaplus.booking.store;

import co.cinemaplus.booking.model.sales.MovieSales;
import co.cinemaplus.booking.model.sales.Period;
import co.cinemaplus.booking.model.sales.PeriodSales;
import co.cinemaplus.booking.model.sales.SalesSummary;
import co.cinemaplus.booking.model.sales.gateways.SalesReports;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcSalesReports implements SalesReports {
    private static final String CURRENCY = "COP";
    private static final Map<Period, String> UNITS = Map.of(Period.DAILY, "day", Period.WEEKLY, "week", Period.MONTHLY, "month");

    private final JdbcClient db;

    public JdbcSalesReports(JdbcClient db) {
        this.db = db;
    }

    @Override
    public SalesSummary summary() {
        return db.sql("""
                SELECT count(*) FILTER (WHERE status = 'CONFIRMED') AS total_purchases,
                       coalesce(sum(total_amount) FILTER (WHERE status = 'CONFIRMED'), 0) AS total_revenue,
                       coalesce(sum(quantity) FILTER (WHERE status = 'CONFIRMED'), 0) AS total_tickets_sold,
                       coalesce(round((avg(total_amount) FILTER (WHERE status = 'CONFIRMED'))::numeric, 2), 0)
                           AS average_purchase_amount,
                       count(*) FILTER (WHERE status = 'REFUNDED') AS total_refunds,
                       coalesce(sum(total_amount) FILTER (WHERE status = 'REFUNDED'), 0) AS total_refunded_amount,
                       count(*) FILTER (WHERE status = 'CANCELLED') AS total_cancelled, ?::text AS currency
                FROM purchases
                """).param(CURRENCY).query(SalesSummary.class).single();
    }

    @Override
    public List<MovieSales> byMovie() {
        return db.sql("""
                SELECT movie_id, movie_title, purchases_count, tickets_sold, revenue, refunded_amount,
                       revenue - refunded_amount AS net_revenue
                FROM (SELECT m.id AS movie_id, m.title AS movie_title, count(*) AS purchases_count, sum(p.quantity) AS tickets_sold,
                             coalesce(sum(p.total_amount) FILTER (WHERE p.status = 'CONFIRMED'), 0) AS revenue,
                             coalesce(sum(p.total_amount) FILTER (WHERE p.status = 'REFUNDED'), 0) AS refunded_amount
                      FROM purchases p JOIN movies m ON m.id = p.movie_id
                      WHERE p.status IN ('CONFIRMED', 'REFUNDED') GROUP BY m.id, m.title) AS sales
                ORDER BY revenue DESC
                """).query(MovieSales.class).list();
    }

    @Override
    public List<PeriodSales> byPeriod(Period period) {
        return db.sql("""
                SELECT date_trunc(?, created_at) AS period, count(*) AS purchases_count, sum(quantity) AS tickets_sold,
                       sum(total_amount) AS revenue
                FROM purchases WHERE status = 'CONFIRMED' GROUP BY 1 ORDER BY 1
                """).param(UNITS.get(period))
                .query((row, index) -> new PeriodSales(row.getObject("period", OffsetDateTime.class),
                        row.getLong("purchases_count"), row.getLong("tickets_sold"), row.getDouble("revenue"))).list();
    }
}
