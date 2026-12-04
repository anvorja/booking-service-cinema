package co.cinemaplus.booking.clients;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("booking.services")
public record ServiceSettings(String catalogUrl, String paymentUrl, String internalToken) { }
