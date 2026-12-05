package co.cinemaplus.booking.api;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("booking.api")
/** jwksUri: las claves públicas de auth-service, que firma los tokens con RS256. jwtIssuer: el emisor que se exige. */
public record ApiSettings(String jwksUri, String jwtIssuer, String internalToken) { }
