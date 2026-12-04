package co.cinemaplus.booking.consumer;

import co.cinemaplus.booking.kafka.KafkaConnection;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.stereotype.Component;

/** Arranca el consumidor aparte y con reintentos: la API funciona aunque Kafka esté caído. */
@Component
public class ConsumerStarter {
    private static final Logger log = LoggerFactory.getLogger(ConsumerStarter.class);
    private static final long RETRY_MS = 5_000;

    private final KafkaListenerEndpointRegistry registry;
    private final KafkaConnection connection;

    public ConsumerStarter(KafkaListenerEndpointRegistry registry, KafkaConnection connection) {
        this.registry = registry;
        this.connection = connection;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        if (connection.isConfigured()) {
            Thread.ofVirtual().name("consumer-start").start(this::startWithRetries);
        }
    }

    private void startWithRetries() {
        final MessageListenerContainer container = registry.getListenerContainer(BookingListener.ID);
        try {
            while (!tryToStart(container)) {
                Thread.sleep(RETRY_MS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static boolean tryToStart(MessageListenerContainer container) {
        try {
            container.start();
            log.info("Consumidor de Kafka iniciado");
            return true;
        } catch (RuntimeException e) {
            log.error("Kafka no disponible, se reintenta: {}", e.getMessage());
            container.stop();
            return false;
        }
    }
}
