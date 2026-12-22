package com.hetanshi.streamtube.worker;

import com.hetanshi.streamtube.common.events.Topics;
import com.hetanshi.streamtube.common.events.VideoUploaded;
import java.io.IOException;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;
import org.springframework.util.backoff.FixedBackOff;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

@Component
class TranscodeListener {

    private static final Logger log = LoggerFactory.getLogger(TranscodeListener.class);
    private static final int RETRIES = 2;

    private final TranscodeService service;
    private final JsonMapper json;

    TranscodeListener(TranscodeService service, JsonMapper json) {
        this.service = service;
        this.json = json;
    }

    /** Acknowledged only at the end, so the job of a crashed worker goes to another one. */
    @KafkaListener(topics = Topics.VIDEO_UPLOADED)
    void onUploaded(ConsumerRecord<String, String> message, Acknowledgment ack) throws IOException {
        // The id is in every log line of the job, also in the lines of other classes.
        try (var ignored = MDC.putCloseable("videoId", message.key())) {
            service.process(json.readValue(message.value(), VideoUploaded.class));
        }
        ack.acknowledge();
    }

    @Configuration
    static class ErrorHandling {

        /** Three attempts, then the job moves to the dead-letter topic and the uploader is told. */
        @Bean
        DefaultErrorHandler errorHandler(KafkaTemplate<String, String> kafka, WorkerEvents events,
                                         WorkerProperties props) {
            var deadLetters = new DeadLetterPublishingRecoverer(kafka,
                    (message, error) -> new TopicPartition(Topics.VIDEO_UPLOADED_DLT, 0));
            var handler = new DefaultErrorHandler((message, error) -> {
                log.error("Giving up on job {}", message.key(), error);
                deadLetters.accept(message, error);
                UUID videoId = videoId(message);
                if (videoId != null) {
                    events.failed(videoId, "Something went wrong while processing the video");
                }
            }, new FixedBackOff(props.retryDelay().toMillis(), RETRIES));
            handler.addNotRetryableExceptions(JacksonException.class);
            handler.setCommitRecovered(true);
            return handler;
        }

        private static UUID videoId(ConsumerRecord<?, ?> message) {
            try {
                return UUID.fromString(String.valueOf(message.key()));
            } catch (IllegalArgumentException e) {
                return null;
            }
        }
    }
}
