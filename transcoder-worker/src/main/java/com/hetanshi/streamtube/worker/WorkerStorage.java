package com.hetanshi.streamtube.worker;

import com.hetanshi.streamtube.common.events.VideoReady;
import com.hetanshi.streamtube.common.storage.StorageProperties;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import tools.jackson.databind.json.JsonMapper;

@Component
class WorkerStorage {

    /** A finished file never changes, so browsers and proxies may keep it for a year. */
    private static final String CACHE_FOREVER = "public, max-age=31536000, immutable";

    private final S3Client s3;
    private final StorageProperties buckets;
    private final JsonMapper json;

    WorkerStorage(S3Client s3, StorageProperties buckets, JsonMapper json) {
        this.s3 = s3;
        this.buckets = buckets;
        this.json = json;
    }

    void downloadRaw(String key, Path target) {
        try {
            s3.getObject(r -> r.bucket(buckets.rawBucket()).key(key), target);
        } catch (NoSuchKeyException e) {
            throw new InvalidMediaException("The uploaded file no longer exists");
        }
    }

    void uploadHls(Path directory, String prefix) throws IOException {
        List<Path> files;
        try (Stream<Path> walk = Files.walk(directory)) {
            files = walk.filter(Files::isRegularFile).toList();
        }
        for (Path file : files) {
            String name = directory.relativize(file).toString().replace('\\', '/');
            String type = name.endsWith(".m3u8") ? "application/vnd.apple.mpegurl" : "video/mp2t";
            put(buckets.processedBucket(), prefix + name, type, RequestBody.fromFile(file));
        }
    }

    void uploadThumbnail(Path file, String key) {
        put(buckets.thumbnailBucket(), key, "image/jpeg", RequestBody.fromFile(file));
    }

    /** Saved last, so its existence means that everything else is complete. */
    void saveResult(VideoReady result) {
        s3.putObject(r -> r.bucket(buckets.processedBucket()).key(resultKey(result.videoId()))
                .contentType("application/json"), RequestBody.fromString(json.writeValueAsString(result)));
    }

    Optional<VideoReady> findResult(UUID videoId) {
        try {
            byte[] saved = s3.getObjectAsBytes(r -> r.bucket(buckets.processedBucket()).key(resultKey(videoId)))
                    .asByteArray();
            return Optional.of(json.readValue(saved, VideoReady.class));
        } catch (NoSuchKeyException e) {
            return Optional.empty();
        }
    }

    private void put(String bucket, String key, String type, RequestBody body) {
        s3.putObject(r -> r.bucket(bucket).key(key).contentType(type).cacheControl(CACHE_FOREVER), body);
    }

    private static String resultKey(UUID videoId) {
        return "results/" + videoId + ".json";
    }
}
