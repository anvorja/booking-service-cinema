package co.cinemaplus.booking.config;

import co.cinemaplus.booking.model.purchase.PricePolicy;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("booking.prices")
public record PriceSettings(int preferentialSurcharge, Set<String> preferentialRows, int concessionServiceFee) {
    PricePolicy toPolicy() {
        return new PricePolicy(preferentialSurcharge, preferentialRows, concessionServiceFee);
    }
}
