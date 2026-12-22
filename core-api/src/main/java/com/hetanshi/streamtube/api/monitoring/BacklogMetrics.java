package com.hetanshi.streamtube.api.monitoring;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.function.ToDoubleFunction;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * How much work is waiting. The numbers come from the database, so every API instance reports the same ones:
 * dashboards must take the maximum, not the sum.
 */
@Component
public class BacklogMetrics {

    private record Backlog(long uploaded, long processing, long events, long views) {
    }

    private final JdbcClient jdbc;
    private volatile Backlog latest = new Backlog(0, 0, 0, 0);

    public BacklogMetrics(JdbcClient jdbc, MeterRegistry meters) {
        this.jdbc = jdbc;
        gauge(meters, "streamtube.videos.waiting", "Uploaded videos no worker has started", Backlog::uploaded);
        gauge(meters, "streamtube.videos.processing", "Videos being converted", Backlog::processing);
        gauge(meters, "streamtube.outbox.waiting", "Events not yet sent to Kafka", Backlog::events);
        gauge(meters, "streamtube.views.waiting", "Views not yet added to the videos", Backlog::views);
    }

    /** Collected on a schedule, so reading the metrics never costs a query. */
    @Scheduled(fixedDelayString = "${streamtube.monitoring.backlog-interval}")
    public void refresh() {
        latest = jdbc.sql("""
                SELECT (SELECT count(*) FROM videos WHERE status = 'UPLOADED') AS uploaded,
                       (SELECT count(*) FROM videos WHERE status = 'PROCESSING') AS processing,
                       (SELECT count(*) FROM outbox WHERE sent_at IS NULL) AS events,
                       (SELECT count(*) FROM pending_views) AS views
                """).query(Backlog.class).single();
    }

    private void gauge(MeterRegistry meters, String name, String description, ToDoubleFunction<Backlog> value) {
        Gauge.builder(name, this, self -> value.applyAsDouble(self.latest)).description(description).register(meters);
    }
}
