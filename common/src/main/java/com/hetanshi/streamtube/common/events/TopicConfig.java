package com.hetanshi.streamtube.common.events;

import java.util.stream.Stream;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin;

/**
 * Creates the topics. Every service uses this, because otherwise the first one to start
 * would make Kafka create a topic with a single partition.
 */
@Configuration
public class TopicConfig {

    /** The upper limit on workers that can transcode in parallel. */
    private static final int PARTITIONS = 6;

    @Bean
    KafkaAdmin.NewTopics topics() {
        return new KafkaAdmin.NewTopics(Stream.concat(
                Stream.of(Topics.VIDEO_UPLOADED, Topics.VIDEO_PROGRESS, Topics.VIDEO_READY, Topics.VIDEO_FAILED,
                        Topics.VIDEO_PUBLISHED, Topics.VIDEO_UPDATED, Topics.VIDEO_DELETED).map(name -> topic(name, PARTITIONS)),
                Stream.of(topic(Topics.VIDEO_UPLOADED_DLT, 1))).toArray(NewTopic[]::new));
    }

    private static NewTopic topic(String name, int partitions) {
        return TopicBuilder.name(name).partitions(partitions).replicas(1).build();
    }
}
