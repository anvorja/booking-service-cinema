package co.cinemaplus.booking.model.purchase;

/** Un pago aprobado por payment-service. */
public record PaymentApproval(OrderContext order, String transactionId, String reference, String methodType, String lastFour) { }
