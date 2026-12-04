package co.cinemaplus.booking.model.purchase;

/** status: voided, manual_required, o nulo si no hubo cobro. */
public record Refund(String status, String detail) { }
