package com.hetanshi.streamtube.api.outbox;

import com.hetanshi.streamtube.api.monitoring.TraceContinuation;
import java.sql.Types;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Transactional outbox. Events are saved in the same transaction as the change they describe,
 * so an event is never lost and never sent for a change that was rolled back.
 */
@Component
public class Outbox {

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final TraceContinuation trace;

    public Outbox(JdbcClient jdbc, JsonMapper json, TraceContinuation trace) {
        this.jdbc = jdbc;
        this.json = json;
        this.trace = trace;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void add(String topic, Object key, Object event) {
        jdbc.sql("""
                INSERT INTO outbox (topic, aggregate_id, payload, traceparent)
                VALUES (:topic, :key, CAST(:payload AS jsonb), :trace)
                """)
                .param("topic", topic)
                .param("key", key.toString())
                .param("payload", json.writeValueAsString(event))
                .param("trace", trace.current(), Types.VARCHAR)
                .update();
    }
}
