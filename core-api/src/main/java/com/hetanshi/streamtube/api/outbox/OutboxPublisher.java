package com.hetanshi.streamtube.api.outbox;

import com.hetanshi.streamtube.api.monitoring.TraceContinuation;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Sends saved events to Kafka. Delivery is at least once: a crash after sending but before
 * the commit repeats the event, so consumers must tolerate duplicates.
 */
@Component
@ConditionalOnBooleanProperty("streamtube.events.enabled")
public class OutboxPublisher {

    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);
    private static final Duration PAUSE_AFTER_FAILURE = Duration.ofSeconds(10);

    private record Row(long id, String topic, String aggregateId, String payload, String traceparent) {
    }

    private final JdbcClient jdbc;
    private final KafkaTemplate<String, String> kafka;
    private final TransactionTemplate transaction;
    private final TraceContinuation trace;
    private volatile Instant pausedUntil = Instant.MIN;

    public OutboxPublisher(JdbcClient jdbc, KafkaTemplate<String, String> kafka, TransactionTemplate transaction,
                           TraceContinuation trace) {
        this.jdbc = jdbc;
        this.kafka = kafka;
        this.transaction = transaction;
        this.trace = trace;
    }

    @Scheduled(fixedDelayString = "${streamtube.events.poll-interval}",
            initialDelayString = "${streamtube.events.poll-interval}")
    void poll() {
        if (Instant.now().isBefore(pausedUntil)) {
            return;
        }
        try {
            publishPending();
        } catch (Exception e) {
            pausedUntil = Instant.now().plus(PAUSE_AFTER_FAILURE);
            log.warn("Could not publish events, they stay in the outbox: {}", e.toString());
        }
    }

    /** Returns how many events were sent. A failure rolls the batch back, leaving it to be sent again. */
    public int publishPending() {
        return transaction.execute(status -> {
            List<Row> batch = lockNextBatch();
            for (Row row : batch) {
                trace.resume(row.traceparent(), "publish " + row.topic(), () -> send(row));
                jdbc.sql("UPDATE outbox SET sent_at = now() WHERE id = ?").param(row.id()).update();
            }
            return batch.size();
        });
    }

    /**
     * SKIP LOCKED lets several API instances publish side by side. Taking only the oldest unsent
     * event of each video keeps that video's events in order even then.
     */
    private List<Row> lockNextBatch() {
        return jdbc.sql("""
                SELECT id, topic, aggregate_id, payload::text AS payload, traceparent
                FROM outbox o
                WHERE sent_at IS NULL
                  AND NOT EXISTS (SELECT 1 FROM outbox older
                                  WHERE older.aggregate_id = o.aggregate_id
                                    AND older.id < o.id AND older.sent_at IS NULL)
                ORDER BY id
                LIMIT 100
                FOR UPDATE SKIP LOCKED
                """).query(Row.class).list();
    }

    private void send(Row row) {
        try {
            kafka.send(row.topic(), row.aggregateId(), row.payload()).get(15, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (Exception e) {
            throw new IllegalStateException("Sending event " + row.id() + " to " + row.topic() + " failed", e);
        }
    }

    @Scheduled(fixedDelayString = "PT1H", initialDelayString = "PT1M")
    void deleteOldEvents() {
        jdbc.sql("DELETE FROM outbox WHERE sent_at < now() - INTERVAL '7 days'").update();
    }
}
