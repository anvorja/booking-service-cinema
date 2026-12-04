package co.cinemaplus.booking.events;

import co.cinemaplus.booking.kafka.KafkaConnection;
import java.util.Map;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.ProducerListener;

@Configuration
public class ProducerConfiguration {
    private static final int FAIL_FAST_MS = 5_000;

    /** Falla pronto: quien reintenta es la outbox. */
    @Bean
    public KafkaTemplate<String, String> kafkaTemplate(KafkaConnection connection) {
        final Map<String, Object> config = connection.clientConfig();
        config.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        config.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        config.put(ProducerConfig.ACKS_CONFIG, "all");
        config.put(ProducerConfig.MAX_BLOCK_MS_CONFIG, FAIL_FAST_MS);
        config.put(ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, FAIL_FAST_MS);
        config.put(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, 2 * FAIL_FAST_MS);
        final KafkaTemplate<String, String> template = new KafkaTemplate<>(new DefaultKafkaProducerFactory<>(config));
        // El registro por defecto escribe el mensaje completo, con datos personales.
        template.setProducerListener(new ProducerListener<>() { });
        return template;
    }
}
