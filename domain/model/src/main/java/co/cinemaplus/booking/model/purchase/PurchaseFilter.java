package co.cinemaplus.booking.model.purchase;

/** Lo nulo no filtra. */
public record PurchaseFilter(Integer buyerId, Integer movieId, PurchaseStatus status, int skip, int limit) { }
