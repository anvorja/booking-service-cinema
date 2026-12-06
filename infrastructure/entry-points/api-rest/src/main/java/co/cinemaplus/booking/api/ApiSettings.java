package co.cinemaplus.booking.api;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("booking.api")
/**
 * jwksUri: las claves públicas de auth-service, que firma los tokens con RS256. jwtIssuer: el emisor que se exige.
 * corsOrigins: los orígenes del frontend que pueden llamar desde el navegador; vacío, ninguno (tras Traefik la web
 * está en el mismo origen).
 */
public record ApiSettings(String jwksUri, String jwtIssuer, String internalToken, List<String> corsOrigins) { }
