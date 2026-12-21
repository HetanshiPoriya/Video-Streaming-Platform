package com.hetanshi.streamtube.worker;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * @param ffmpeg  command that starts FFmpeg, usually a single path
 * @param ffprobe command that starts ffprobe
 */
@Validated
@ConfigurationProperties("streamtube.worker")
public record WorkerProperties(
        @NotEmpty List<String> ffmpeg,
        @NotEmpty List<String> ffprobe,
        @NotNull Duration maxDuration,
        @NotNull Duration transcodeTimeout,
        @NotNull Duration retryDelay) {
}
