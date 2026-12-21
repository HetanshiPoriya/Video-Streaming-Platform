package com.hetanshi.streamtube.api.config;

import com.hetanshi.streamtube.common.events.TopicConfig;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.ExponentialBackOff;
import tools.jackson.core.JacksonException;

@Configuration
@ConditionalOnBooleanProperty("streamtube.events.enabled")
@Import(TopicConfig.class)
public class KafkaConfig {

    /** Skipping a result would leave a video processing forever, so an outage is waited out for up to an hour. */
    @Bean
    DefaultErrorHandler eventErrorHandler() {
        ExponentialBackOff backOff = new ExponentialBackOff(1000, 2);
        backOff.setMaxInterval(30_000);
        backOff.setMaxElapsedTime(3_600_000);
        DefaultErrorHandler handler = new DefaultErrorHandler(backOff);
        handler.addNotRetryableExceptions(JacksonException.class);
        return handler;
    }
}
