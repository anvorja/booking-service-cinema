package co.cinemaplus.booking.api;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("booking.api")
public record ApiSettings(String jwtSecret, String internalToken) { }
