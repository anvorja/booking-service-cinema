package co.cinemaplus.booking.model.sales;

import java.time.OffsetDateTime;

public record PeriodSales(OffsetDateTime period, long purchasesCount, long ticketsSold, double revenue) { }
