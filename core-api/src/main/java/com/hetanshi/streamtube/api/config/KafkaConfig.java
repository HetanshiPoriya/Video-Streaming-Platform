package com.hetanshi.streamtube.api.config;

import com.hetanshi.streamtube.common.events.Topics;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

@Configuration
@ConditionalOnBooleanProperty("streamtube.events.enabled")
public class KafkaConfig {

    /** The partition count is the upper limit on workers transcoding in parallel. */
    @Bean
    NewTopic videoUploadedTopic() {
        return TopicBuilder.name(Topics.VIDEO_UPLOADED).partitions(6).replicas(1).build();
    }
}
