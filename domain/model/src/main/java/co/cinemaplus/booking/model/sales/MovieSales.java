package co.cinemaplus.booking.model.sales;

public record MovieSales(int movieId, String movieTitle, long purchasesCount, long ticketsSold, double revenue,
                         double refundedAmount, double netRevenue) { }
