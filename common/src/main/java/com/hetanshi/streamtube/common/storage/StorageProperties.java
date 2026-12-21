package com.hetanshi.streamtube.common.storage;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.net.URI;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * @param endpoint       address the services use to reach storage
 * @param publicEndpoint address the browser uses, which presigned URLs must be signed for
 */
@Validated
@ConfigurationProperties("streamtube.storage")
public record StorageProperties(
        @NotNull URI endpoint,
        @NotNull URI publicEndpoint,
        @NotBlank String accessKey,
        @NotBlank String secretKey,
        @NotBlank String rawBucket,
        @NotBlank String processedBucket,
        @NotBlank String thumbnailBucket) {

    /** Keeps the credentials out of logs. */
    @Override
    public String toString() {
        return "StorageProperties[endpoint=" + endpoint + "]";
    }
}
