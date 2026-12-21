package com.hetanshi.streamtube.api.video;

import com.hetanshi.streamtube.common.events.Topics;
import com.hetanshi.streamtube.common.events.VideoFailed;
import com.hetanshi.streamtube.common.events.VideoProgress;
import com.hetanshi.streamtube.common.events.VideoReady;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
@ConditionalOnBooleanProperty("streamtube.events.enabled")
class WorkerEventsListener {

    private final ProcessingService processing;
    private final JsonMapper json;

    WorkerEventsListener(ProcessingService processing, JsonMapper json) {
        this.processing = processing;
        this.json = json;
    }

    @KafkaListener(topics = Topics.VIDEO_PROGRESS)
    void progress(String message) {
        processing.onProgress(json.readValue(message, VideoProgress.class));
    }

    @KafkaListener(topics = Topics.VIDEO_READY)
    void ready(String message) {
        processing.onReady(json.readValue(message, VideoReady.class));
    }

    @KafkaListener(topics = Topics.VIDEO_FAILED)
    void failed(String message) {
        processing.onFailed(json.readValue(message, VideoFailed.class));
    }
}
