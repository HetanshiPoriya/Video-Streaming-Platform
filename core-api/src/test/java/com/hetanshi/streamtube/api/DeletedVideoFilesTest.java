package com.hetanshi.streamtube.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.hetanshi.streamtube.api.video.DeletedVideoFiles;
import com.hetanshi.streamtube.common.storage.StorageProperties;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.S3Object;

class DeletedVideoFilesTest extends IntegrationTest {

    @Autowired
    DeletedVideoFiles files;
    @Autowired
    S3Client s3;
    @Autowired
    StorageProperties buckets;

    @Test
    void deletesTheFilesOfAVideoADayAfterItWasDeleted() throws Exception {
        Account owner = register();
        UUID deleted = storedVideo(owner, "DELETED", 25);
        UUID justDeleted = storedVideo(owner, "DELETED", 23);
        UUID ready = storedVideo(owner, "READY", 25);

        files.deleteFiles();
        files.deleteFiles(); // a second run finds nothing to do

        assertThat(keysOf(deleted)).isEmpty();
        assertThat(keysOf(justDeleted)).hasSize(6);
        assertThat(keysOf(ready)).hasSize(6);
        assertThat(jdbc.sql("SELECT id FROM videos WHERE files_deleted_at IS NOT NULL").query(UUID.class).list())
                .containsExactly(deleted);
    }

    private UUID storedVideo(Account owner, String status, int hoursAgo) {
        UUID id = video(owner, "PUBLIC", status);
        jdbc.sql("UPDATE videos SET raw_key = ?, updated_at = now() - make_interval(hours => ?) WHERE id = ?")
                .params("raw/" + id + "/clip.mp4", hoursAgo, id).update();
        put(buckets.rawBucket(), "raw/" + id + "/clip.mp4");
        put(buckets.thumbnailBucket(), "thumbs/" + id + ".jpg");
        put(buckets.processedBucket(), "results/" + id + ".json");
        for (String name : List.of("master.m3u8", "v0/index.m3u8", "v0/seg_000.ts")) {
            put(buckets.processedBucket(), "videos/" + id + "/" + name);
        }
        return id;
    }

    private void put(String bucket, String key) {
        s3.putObject(r -> r.bucket(bucket).key(key), RequestBody.fromString("x"));
    }

    private List<String> keysOf(UUID id) {
        List<String> keys = new ArrayList<>();
        for (String bucket : List.of(buckets.rawBucket(), buckets.thumbnailBucket(), buckets.processedBucket())) {
            s3.listObjectsV2Paginator(r -> r.bucket(bucket)).contents().stream()
                    .map(S3Object::key).filter(key -> key.contains(id.toString())).forEach(keys::add);
        }
        return keys;
    }
}
