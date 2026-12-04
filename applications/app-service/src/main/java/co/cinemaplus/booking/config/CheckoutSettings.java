package co.cinemaplus.booking.config;

import co.cinemaplus.booking.model.purchase.CheckoutPolicy;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("booking.checkout")
public record CheckoutSettings(int retryIntervalSeconds, int maxAttempts, int inventoryTimeoutSeconds, int lifetimeSeconds,
                               int resultGraceSeconds) {
    CheckoutPolicy toPolicy() {
        return new CheckoutPolicy(Duration.ofSeconds(retryIntervalSeconds), maxAttempts, Duration.ofSeconds(inventoryTimeoutSeconds),
                Duration.ofSeconds(lifetimeSeconds), Duration.ofSeconds(resultGraceSeconds));
    }
}
