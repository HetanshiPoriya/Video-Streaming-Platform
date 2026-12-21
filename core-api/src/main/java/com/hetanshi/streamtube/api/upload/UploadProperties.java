package com.hetanshi.streamtube.api.upload;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("streamtube.upload")
public record UploadProperties(
        @NotNull DataSize partSize,
        @NotNull DataSize maxFileSize,
        @Positive int maxUploadsPerDay,
        @NotNull Duration urlTtl,
        @NotNull Duration abandonedAfter,
        @NotEmpty List<String> allowedOrigins) {
}
