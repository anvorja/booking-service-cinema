package co.cinemaplus.booking.usecase.findsales;

import java.util.List;

import co.cinemaplus.booking.model.sales.MovieSales;
import co.cinemaplus.booking.model.sales.Period;
import co.cinemaplus.booking.model.sales.PeriodSales;
import co.cinemaplus.booking.model.sales.SalesSummary;
import co.cinemaplus.booking.model.sales.gateways.SalesReports;

/** Reportes de ventas para el panel de administración. */
public class FindSalesUseCase {
    private final SalesReports reports;

    public FindSalesUseCase(SalesReports reports) {
        this.reports = reports;
    }

    public SalesSummary summary() {
        return reports.summary();
    }

    public List<MovieSales> byMovie() {
        return reports.byMovie();
    }

    public List<PeriodSales> byPeriod(Period period) {
        return reports.byPeriod(period);
    }
}
