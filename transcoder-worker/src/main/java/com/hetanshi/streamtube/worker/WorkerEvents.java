package com.hetanshi.streamtube.worker;

import com.hetanshi.streamtube.common.events.Topics;
import com.hetanshi.streamtube.common.events.VideoFailed;
import com.hetanshi.streamtube.common.events.VideoProgress;
import com.hetanshi.streamtube.common.events.VideoReady;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
class WorkerEvents {

    private final KafkaTemplate<String, String> kafka;
    private final JsonMapper json;

    WorkerEvents(KafkaTemplate<String, String> kafka, JsonMapper json) {
        this.kafka = kafka;
        this.json = json;
    }

    /** Not awaited: a lost progress update does no harm. */
    void progress(UUID videoId, int percent) {
        send(Topics.VIDEO_PROGRESS, videoId, new VideoProgress(videoId, percent));
    }

    void ready(VideoReady event) {
        await(send(Topics.VIDEO_READY, event.videoId(), event));
    }

    void failed(UUID videoId, String reason) {
        await(send(Topics.VIDEO_FAILED, videoId, new VideoFailed(videoId, reason)));
    }

    private CompletableFuture<?> send(String topic, UUID videoId, Object event) {
        return kafka.send(topic, videoId.toString(), json.writeValueAsString(event));
    }

    /** The job may only be acknowledged once its outcome is safely in Kafka. */
    private static void await(CompletableFuture<?> sending) {
        try {
            sending.get(1, TimeUnit.MINUTES);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (Exception e) {
            throw new IllegalStateException("Could not publish the result", e);
        }
    }
}
