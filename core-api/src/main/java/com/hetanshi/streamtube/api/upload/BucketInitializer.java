package com.hetanshi.streamtube.api.upload;

import com.hetanshi.streamtube.common.storage.StorageProperties;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.BucketAlreadyExistsException;
import software.amazon.awssdk.services.s3.model.BucketAlreadyOwnedByYouException;

/** Creates the buckets, retrying until storage is up so the start order of services does not matter. */
@Component
public class BucketInitializer {

    private static final Logger log = LoggerFactory.getLogger(BucketInitializer.class);

    private final S3Client s3;
    private final StorageProperties storage;
    private final UploadProperties uploads;
    private volatile boolean done;

    public BucketInitializer(S3Client s3, StorageProperties storage, UploadProperties uploads) {
        this.s3 = s3;
        this.storage = storage;
        this.uploads = uploads;
    }

    @Scheduled(fixedDelayString = "PT15S")
    void createWhenAvailable() {
        if (done) {
            return;
        }
        try {
            createBuckets();
            done = true;
            log.info("Storage is ready at {}", storage.endpoint());
        } catch (SdkException e) {
            log.warn("Storage at {} is not ready, uploads will fail until it is: {}",
                    storage.endpoint(), e.getMessage());
        }
    }

    public void createBuckets() {
        for (String bucket : List.of(storage.rawBucket(), storage.processedBucket(), storage.thumbnailBucket())) {
            try {
                s3.createBucket(r -> r.bucket(bucket));
            } catch (BucketAlreadyOwnedByYouException | BucketAlreadyExistsException e) {
                // Created on an earlier start.
            }
        }
        // The browser may only PUT, and it must be able to read each part's ETag.
        s3.putBucketCors(r -> r.bucket(storage.rawBucket()).corsConfiguration(c -> c.corsRules(rule -> rule
                .allowedOrigins(uploads.allowedOrigins())
                .allowedMethods("PUT")
                .allowedHeaders("*")
                .exposeHeaders("ETag")
                .maxAgeSeconds(3600))));
    }
}
