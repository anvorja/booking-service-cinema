package co.cinemaplus.booking.kafka;

import java.util.HashMap;
import java.util.Map;
import org.apache.kafka.clients.CommonClientConfigs;
import org.apache.kafka.common.config.SaslConfigs;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** SASL_SSL: Confluent (producción). PLAINTEXT: Kafka en Docker (desarrollo). */
@ConfigurationProperties("booking.kafka")
public record KafkaConnection(boolean enabled, String bootstrapServers, String securityProtocol, String apiKey, String apiSecret,
                              String groupId) {
    private static final String LOGIN =
            "org.apache.kafka.common.security.plain.PlainLoginModule required username=\"%s\" password=\"%s\";";

    public boolean isConfigured() {
        return enabled && !bootstrapServers.isBlank();
    }

    public Map<String, Object> clientConfig() {
        final Map<String, Object> config = new HashMap<>();
        config.put(CommonClientConfigs.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        config.put(CommonClientConfigs.SECURITY_PROTOCOL_CONFIG, securityProtocol);
        if (securityProtocol.startsWith("SASL")) {
            config.put(SaslConfigs.SASL_MECHANISM, "PLAIN");
            config.put(SaslConfigs.SASL_JAAS_CONFIG, LOGIN.formatted(apiKey, apiSecret));
        }
        return config;
    }
}
