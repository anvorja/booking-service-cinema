package co.cinemaplus.booking.store;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** url: el formato de la versión en Python, postgresql://usuario:clave@host:puerto/base. */
@ConfigurationProperties("booking.database")
public record DatabaseSettings(String url, boolean migrateOnStart) { }
