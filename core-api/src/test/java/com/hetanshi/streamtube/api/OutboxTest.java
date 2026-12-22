package com.hetanshi.streamtube.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.hetanshi.streamtube.api.monitoring.TraceContinuation;
import com.hetanshi.streamtube.api.outbox.Outbox;
import com.hetanshi.streamtube.api.outbox.OutboxPublisher;
import com.hetanshi.streamtube.common.events.Topics;
import com.hetanshi.streamtube.common.events.VideoUploaded;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.utils.KafkaTestUtils;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

class OutboxTest extends IntegrationTest {

    @Autowired
    Outbox outbox;
    @Autowired
    OutboxPublisher publisher;
    @Autowired
    TransactionTemplate transaction;
    @Autowired
    EmbeddedKafkaBroker broker;
    @Autowired
    TraceContinuation trace;

    @BeforeEach
    void emptyOutbox() {
        jdbc.sql("DELETE FROM outbox").update();
    }

    @Test
    void savedEventsReachKafkaKeyedByVideo() {
        UUID id = UUID.randomUUID();
        add(id, 42);

        assertThat(publisher.publishPending()).isEqualTo(1);
        assertThat(publisher.publishPending()).isZero();

        assertThat(received(id, 1)).containsExactly(new VideoUploaded(id, "raw/x", 42));
    }

    @Test
    void theMessageContinuesTheTraceOfTheRequest() {
        String traceId = "0af7651916cd43dd8448eb211c80319c";
        UUID id = UUID.randomUUID();
        trace.resume("00-" + traceId + "-b7ad6b7169203331-01", "request", () -> add(id, 1));
        publisher.publishPending();

        ConsumerRecord<String, String> message = messages(id, 1).getFirst();
        assertThat(new String(message.headers().lastHeader("traceparent").value(), StandardCharsets.UTF_8))
                .startsWith("00-" + traceId + "-");
    }

    @Test
    void anEventIsNotSentWhenTheChangeIsRolledBack() {
        transaction.executeWithoutResult(status -> {
            outbox.add(Topics.VIDEO_UPLOADED, UUID.randomUUID(), "event");
            status.setRollbackOnly();
        });

        assertThat(publisher.publishPending()).isZero();
        assertThatThrownBy(() -> outbox.add(Topics.VIDEO_UPLOADED, UUID.randomUUID(), "event"))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void anEventSurvivesAKafkaOutage() {
        UUID id = UUID.randomUUID();
        add(id, 1);
        var unreachable = new DefaultKafkaProducerFactory<>(
                Map.of("bootstrap.servers", "127.0.0.1:1", "max.block.ms", 300),
                new StringSerializer(), new StringSerializer());
        try {
            OutboxPublisher offline = new OutboxPublisher(jdbc, new KafkaTemplate<>(unreachable), transaction,
                    trace);
            assertThatThrownBy(offline::publishPending).hasMessageContaining("failed");
        } finally {
            unreachable.destroy();
        }

        assertThat(publisher.publishPending()).isEqualTo(1);
        assertThat(received(id, 1)).hasSize(1);
    }

    @Test
    void parallelPublishersKeepOrderAndSendNothingTwice() throws Exception {
        List<UUID> ids = List.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        for (int n = 1; n <= 10; n++) {
            for (UUID id : ids) {
                add(id, n);
            }
        }

        Callable<Integer> publish = publisher::publishPending;
        try (var pool = Executors.newFixedThreadPool(4)) {
            for (var future : pool.invokeAll(Collections.nCopies(80, publish))) {
                future.get();
            }
        }
        while (publisher.publishPending() > 0) {
            // send what is left
        }

        for (UUID id : ids) {
            assertThat(received(id, 10)).extracting(VideoUploaded::sizeBytes)
                    .containsExactly(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L, 10L);
        }
    }

    private void add(UUID id, long size) {
        transaction.executeWithoutResult(
                status -> outbox.add(Topics.VIDEO_UPLOADED, id, new VideoUploaded(id, "raw/x", size)));
    }

    private List<VideoUploaded> received(UUID id, int expected) {
        return messages(id, expected).stream().map(record -> json.readValue(record.value(), VideoUploaded.class))
                .toList();
    }

    /** Reads one video's events from the start of the topic, then a little longer to notice duplicates. */
    private List<ConsumerRecord<String, String>> messages(UUID id, int expected) {
        Map<String, Object> config = new HashMap<>(
                KafkaTestUtils.consumerProps(broker, UUID.randomUUID().toString(), false));
        config.put("auto.offset.reset", "earliest");
        var factory = new DefaultKafkaConsumerFactory<>(config, new StringDeserializer(), new StringDeserializer());
        List<ConsumerRecord<String, String>> found = new ArrayList<>();
        try (Consumer<String, String> consumer = factory.createConsumer()) {
            broker.consumeFromAnEmbeddedTopic(consumer, Topics.VIDEO_UPLOADED);
            long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
            boolean settled = false;
            while (!settled && System.nanoTime() < deadline) {
                int before = found.size();
                consumer.poll(Duration.ofMillis(500)).forEach(record -> {
                    if (record.key().equals(id.toString())) {
                        found.add(record);
                    }
                });
                settled = found.size() >= expected && found.size() == before;
            }
        }
        return found;
    }
}
