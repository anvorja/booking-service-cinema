package co.cinemaplus.booking.config;

import co.cinemaplus.booking.model.purchase.CheckoutPolicy;
import co.cinemaplus.booking.model.purchase.PricePolicy;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Lo que necesitan los casos de uso y no es un adaptador. */
@Configuration
public class DomainConfig {
    @Bean
    public CheckoutPolicy checkoutPolicy(CheckoutSettings settings) {
        return settings.toPolicy();
    }

    @Bean
    public PricePolicy pricePolicy(PriceSettings settings) {
        return settings.toPolicy();
    }

    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }
}
