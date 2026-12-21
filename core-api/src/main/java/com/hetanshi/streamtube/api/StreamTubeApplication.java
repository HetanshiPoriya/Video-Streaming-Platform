package com.hetanshi.streamtube.api;

import com.hetanshi.streamtube.common.storage.StorageConfig;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
@Import(StorageConfig.class)
public class StreamTubeApplication {

    public static void main(String[] args) {
        SpringApplication.run(StreamTubeApplication.class, args);
    }
}
