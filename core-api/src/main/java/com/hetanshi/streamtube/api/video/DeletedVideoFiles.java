package com.hetanshi.streamtube.api.video;

import com.hetanshi.streamtube.common.storage.StorageProperties;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Response;
import software.amazon.awssdk.services.s3.model.ObjectIdentifier;

/**
 * Deletes the stored files of deleted videos. This happens a day later, when no worker can still be converting
 * the video and adding files. A step that fails is repeated in the next run, because deleting twice does no harm.
 */
@Component
public class DeletedVideoFiles {

    private static final Logger log = LoggerFactory.getLogger(DeletedVideoFiles.class);
    private static final Duration DELAY = Duration.ofDays(1);

    private final JdbcClient jdbc;
    private final S3Client s3;
    private final StorageProperties buckets;

    public DeletedVideoFiles(JdbcClient jdbc, S3Client s3, StorageProperties buckets) {
        this.jdbc = jdbc;
        this.s3 = s3;
        this.buckets = buckets;
    }

    private record DeletedVideo(UUID id, String rawKey) {
    }

    @Scheduled(fixedDelayString = "PT1H", initialDelayString = "PT2M")
    public void deleteFiles() {
        List<DeletedVideo> videos = jdbc.sql("""
                SELECT id, raw_key FROM videos
                WHERE status = 'DELETED' AND files_deleted_at IS NULL
                  AND updated_at < now() - make_interval(secs => :delay)
                ORDER BY updated_at LIMIT 500
                """).param("delay", DELAY.toSeconds()).query(DeletedVideo.class).list();
        for (DeletedVideo video : videos) {
            try {
                deleteFiles(video);
                jdbc.sql("UPDATE videos SET files_deleted_at = now() WHERE id = ?").param(video.id()).update();
            } catch (RuntimeException e) {
                log.warn("Could not delete the files of video {}: {}", video.id(), e.toString());
            }
        }
    }

    private void deleteFiles(DeletedVideo video) {
        if (video.rawKey() != null) {
            delete(buckets.rawBucket(), video.rawKey());
        }
        delete(buckets.thumbnailBucket(), "thumbs/" + video.id() + ".jpg");
        delete(buckets.processedBucket(), "results/" + video.id() + ".json");
        String prefix = "videos/" + video.id() + "/";
        for (ListObjectsV2Response page
                : s3.listObjectsV2Paginator(r -> r.bucket(buckets.processedBucket()).prefix(prefix))) {
            List<ObjectIdentifier> keys = page.contents().stream()
                    .map(object -> ObjectIdentifier.builder().key(object.key()).build()).toList();
            if (!keys.isEmpty()) {
                var result = s3.deleteObjects(r -> r.bucket(buckets.processedBucket()).delete(d -> d.objects(keys)));
                if (result.hasErrors()) {
                    throw new IllegalStateException(result.errors().size() + " files remain");
                }
            }
        }
    }

    private void delete(String bucket, String key) {
        s3.deleteObject(r -> r.bucket(bucket).key(key));
    }
}
