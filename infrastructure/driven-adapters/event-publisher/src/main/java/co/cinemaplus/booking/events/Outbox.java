package co.cinemaplus.booking.events;

import java.util.List;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;

/** Eventos pendientes de publicar. Se guardan en la transacción en curso, con el cambio que anuncian. */
@Component
public class Outbox {
    private final JdbcClient db;
    private final Semaphore pending = new Semaphore(0);

    public Outbox(JdbcClient db) {
        this.db = db;
    }

    void add(String topic, JsonNode payload) {
        db.sql("INSERT INTO booking_outbox (topic, payload) VALUES (?, ?::json)").params(topic, payload.toString()).update();
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    pending.release();
                }
            });
        } else {
            pending.release();
        }
    }

    List<OutboxEvent> next(int limit) {
        return db.sql("""
                SELECT id, topic, payload::text AS payload FROM booking_outbox
                WHERE published_at IS NULL ORDER BY id LIMIT ?
                """).param(limit).query(OutboxEvent.class).list();
    }

    void markPublished(OutboxEvent event) {
        db.sql("UPDATE booking_outbox SET published_at = now() WHERE id = ?").param(event.id()).update();
    }

    /** Solo un proceso publica a la vez, también frente a la versión en Python: así no se desordenan. */
    boolean lock() {
        return db.sql("SELECT pg_try_advisory_xact_lock(72004002)").query(Boolean.class).single();
    }

    void await(long seconds) throws InterruptedException {
        if (pending.tryAcquire(seconds, TimeUnit.SECONDS)) {
            pending.drainPermits();
        }
    }

    record OutboxEvent(long id, String topic, String payload) { }
}
