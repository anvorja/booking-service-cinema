package co.cinemaplus.booking.model.sales.gateways;

import java.util.List;
import co.cinemaplus.booking.model.sales.MovieSales;
import co.cinemaplus.booking.model.sales.Period;
import co.cinemaplus.booking.model.sales.PeriodSales;
import co.cinemaplus.booking.model.sales.SalesSummary;

public interface SalesReports {
    SalesSummary summary();

    List<MovieSales> byMovie();

    List<PeriodSales> byPeriod(Period period);
}
