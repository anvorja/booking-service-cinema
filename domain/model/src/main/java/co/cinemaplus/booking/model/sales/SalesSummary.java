package co.cinemaplus.booking.model.sales;

public record SalesSummary(long totalPurchases, double totalRevenue, long totalTicketsSold, double averagePurchaseAmount,
                           long totalRefunds, double totalRefundedAmount, long totalCancelled, String currency) { }
