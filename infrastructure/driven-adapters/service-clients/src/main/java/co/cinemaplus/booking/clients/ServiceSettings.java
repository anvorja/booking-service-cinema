package co.cinemaplus.booking.clients;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** catalogAtOnce: consultas a la vez desde cada copia. Sin límite, un estreno satura a catalog y deja de responder a todos. */
@ConfigurationProperties("booking.services")
public record ServiceSettings(String catalogUrl, int catalogAtOnce, String paymentUrl, String internalToken) { }
