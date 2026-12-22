package com.hetanshi.streamtube.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.hetanshi.streamtube.api.common.Signer;
import com.hetanshi.streamtube.common.events.Topics;
import com.hetanshi.streamtube.common.storage.StorageProperties;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import tools.jackson.databind.JsonNode;

class PlaybackTest extends IntegrationTest {

    @Autowired
    S3Client s3;
    @Autowired
    StorageProperties buckets;
    @Autowired
    Signer signer;

    private Account owner;

    @BeforeEach
    void signIn() throws Exception {
        owner = register();
    }

    @Test
    void anyoneCanOpenAPublicVideo() throws Exception {
        UUID id = video("PUBLIC", "READY");

        mvc.perform(get("/api/videos/{id}", id)).andExpect(status().isOk())
                .andExpect(jsonPath("$.playbackUrl").value("/stream/" + id + "/master.m3u8"))
                .andExpect(jsonPath("$.thumbnailUrl").value("/thumbs/" + id + ".jpg"))
                .andExpect(jsonPath("$.channel.handle").value("@" + owner.handle()))
                .andExpect(jsonPath("$.renditions[1]").value("720p"))
                .andExpect(jsonPath("$.resumeAt").isEmpty());
    }

    @ParameterizedTest
    @CsvSource({"PRIVATE, READY", "PUBLIC, PROCESSING", "PUBLIC, FAILED", "PUBLIC, DELETED"})
    void hiddenAndUnfinishedVideosLookMissingToOthers(String visibility, String status) throws Exception {
        UUID id = video(visibility, status);
        store(id, "master.m3u8", "application/vnd.apple.mpegurl", "#EXTM3U");

        mvc.perform(get("/api/videos/{id}", id)).andExpect(status().isNotFound());
        mvc.perform(as(register(), get("/api/videos/{id}", id))).andExpect(status().isNotFound());
        mvc.perform(get("/stream/{id}/master.m3u8", id)).andExpect(status().isNotFound());
        mvc.perform(get("/thumbs/{id}.jpg", id)).andExpect(status().isNotFound());
        savePosition(register(), id, 10).andExpect(status().isNotFound());

        mvc.perform(as(owner, get("/api/videos/{id}", id)))
                .andExpect(status.equals("DELETED") ? status().isNotFound() : status().isOk());
    }

    @Test
    void streamsPlaylistsSegmentsAndThumbnails() throws Exception {
        UUID id = video("UNLISTED", "READY");
        store(id, "master.m3u8", "application/vnd.apple.mpegurl", "#EXTM3U");
        store(id, "v0/seg_000.ts", "video/mp2t", "0123456789");
        s3.putObject(r -> r.bucket(buckets.thumbnailBucket()).key("thumbs/" + id + ".jpg").contentType("image/jpeg"),
                RequestBody.fromString("picture"));

        mvc.perform(get("/stream/{id}/master.m3u8", id)).andExpect(status().isOk())
                .andExpect(content().contentType("application/vnd.apple.mpegurl"))
                .andExpect(header().string("Cache-Control", "max-age=3600, public"))
                .andExpect(content().string("#EXTM3U"));
        mvc.perform(get("/stream/{id}/v0/seg_000.ts", id)).andExpect(status().isOk())
                .andExpect(header().longValue("Content-Length", 10))
                .andExpect(content().string("0123456789"));
        mvc.perform(get("/stream/{id}/v0/seg_000.ts", id).header("Range", "bytes=2-4"))
                .andExpect(status().isPartialContent())
                .andExpect(header().string("Content-Range", "bytes 2-4/10"))
                .andExpect(content().string("234"));
        mvc.perform(get("/stream/{id}/v0/seg_000.ts", id).header("Range", "bytes=50-"))
                .andExpect(status().isRequestedRangeNotSatisfiable());
        mvc.perform(get("/thumbs/{id}.jpg", id)).andExpect(content().string("picture"));
    }

    @Test
    void onlyASignedLinkOpensAPrivateVideo() throws Exception {
        UUID id = video("PRIVATE", "READY");
        store(id, "master.m3u8", "application/vnd.apple.mpegurl", "#EXTM3U");
        store(id, "v0/seg_000.ts", "video/mp2t", "0123456789");
        s3.putObject(r -> r.bucket(buckets.thumbnailBucket()).key("thumbs/" + id + ".jpg").contentType("image/jpeg"),
                RequestBody.fromString("picture"));

        JsonNode details = read(mvc.perform(as(owner, get("/api/videos/{id}", id))));
        String link = details.get("playbackUrl").asString();
        String folder = link.substring(0, link.lastIndexOf('/'));
        assertThat(details.get("thumbnailUrl").asString()).isEqualTo(folder + "/thumb.jpg");

        // The link itself is enough: players send no access token.
        mvc.perform(get(link)).andExpect(status().isOk()).andExpect(content().string("#EXTM3U"))
                .andExpect(header().string("Cache-Control", "max-age=3600, private"));
        mvc.perform(get(folder + "/v0/seg_000.ts").header("Range", "bytes=2-4")).andExpect(content().string("234"));
        mvc.perform(get(folder + "/thumb.jpg")).andExpect(content().string("picture"));

        UUID other = video("PRIVATE", "READY");
        store(other, "master.m3u8", "application/vnd.apple.mpegurl", "#EXTM3U");
        mvc.perform(get(link.replace(id.toString(), other.toString()))).andExpect(status().isForbidden());
        mvc.perform(get("/stream/{id}/master.m3u8", id)).andExpect(status().isNotFound());

        mvc.perform(as(owner, delete("/api/videos/{id}", id))).andExpect(status().isNoContent());
        mvc.perform(get(link)).andExpect(status().isNotFound());
    }

    @Test
    void changedAndExpiredLinksAreRefused() throws Exception {
        UUID id = video("PRIVATE", "READY");
        long later = Instant.now().getEpochSecond() + 1000;
        long before = Instant.now().getEpochSecond() - 1;
        String good = later + "-" + signer.sign("playback", id + ":" + later);
        store(id, "master.m3u8", "application/vnd.apple.mpegurl", "#EXTM3U");
        openPrivate(id, good).andExpect(status().isOk());

        openPrivate(id, before + "-" + signer.sign("playback", id + ":" + before)).andExpect(status().isForbidden());
        openPrivate(id, "9" + good).andExpect(status().isForbidden());
        openPrivate(id, good.substring(0, good.length() - 1) + "x").andExpect(status().isForbidden());
        openPrivate(id, later + "-" + signer.sign("guest", id + ":" + later)).andExpect(status().isForbidden());
        openPrivate(id, "nonsense").andExpect(status().isForbidden());
    }

    @ParameterizedTest
    @ValueSource(strings = {"v0/seg_999.ts", "v0/other.txt", "../results.json", "v0/%2e%2e/master.m3u8", "result.json"})
    void onlyTheVideosOwnFilesCanBeRead(String file) throws Exception {
        UUID id = video("PUBLIC", "READY");
        int status = mvc.perform(get(java.net.URI.create("/stream/" + id + "/" + file)))
                .andReturn().getResponse().getStatus();
        assertThat(status).isBetween(400, 404);
    }

    @ParameterizedTest
    @CsvSource({"3, ", "10, 10", "90, 90", "96, ", "5000, "}) // seconds of a 100-second video
    void continuesWhereTheViewerStopped(int position, Integer resumeAt) throws Exception {
        UUID id = video("PUBLIC", "READY");
        Account viewer = register();
        savePosition(viewer, id, 50).andExpect(status().isNoContent());
        savePosition(viewer, id, position).andExpect(status().isNoContent());

        mvc.perform(as(viewer, get("/api/videos/{id}", id))).andExpect(jsonPath("$.resumeAt").value(resumeAt));
        mvc.perform(as(owner, get("/api/videos/{id}", id))).andExpect(jsonPath("$.resumeAt").isEmpty());
    }

    @Test
    void thePositionMustBeValidAndNeedsAnAccount() throws Exception {
        UUID id = video("PUBLIC", "READY");
        savePosition(owner, id, -1).andExpect(status().isBadRequest());
        send(put("/api/videos/{id}/progress", id), "{\"positionSec\":5}").andExpect(status().isUnauthorized());
        savePosition(owner, video("PUBLIC", "PROCESSING"), 5).andExpect(status().isConflict());
    }

    @Test
    void editsOnlyTheGivenFields() throws Exception {
        UUID id = video("PRIVATE", "READY");

        edit(owner, id, "{\"title\":\" New title \",\"tags\":[\"Java\",\"java \"]}").andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("New title"))
                .andExpect(jsonPath("$.tags.length()").value(1))
                .andExpect(jsonPath("$.visibility").value("PRIVATE"));
        edit(owner, id, "{\"description\":\"About\"}").andExpect(jsonPath("$.title").value("New title"))
                .andExpect(jsonPath("$.tags[0]").value("java"));

        edit(owner, id, "{\"title\":\"  \"}").andExpect(status().isBadRequest());
        edit(register(), id, "{\"title\":\"Mine now\"}").andExpect(status().isNotFound());
        assertThat(events(id)).isEmpty();
    }

    @Test
    void publishesOnceThenAnnouncesChanges() throws Exception {
        UUID id = video("PRIVATE", "READY");

        edit(owner, id, "{\"visibility\":\"PUBLIC\"}").andExpect(jsonPath("$.publishedAt").isNotEmpty());
        edit(owner, id, "{\"visibility\":\"PRIVATE\"}").andExpect(status().isOk());
        edit(owner, id, "{\"visibility\":\"PUBLIC\"}").andExpect(status().isOk());
        mvc.perform(as(owner, delete("/api/videos/{id}", id))).andExpect(status().isNoContent());

        assertThat(events(id)).containsExactly(
                Topics.VIDEO_PUBLISHED, Topics.VIDEO_UPDATED, Topics.VIDEO_UPDATED, Topics.VIDEO_DELETED);
        mvc.perform(get("/api/videos/{id}", id)).andExpect(status().isNotFound());
        mvc.perform(as(owner, delete("/api/videos/{id}", id))).andExpect(status().isNotFound());
    }

    @Test
    void onlyTheOwnerCanDelete() throws Exception {
        UUID id = video("PUBLIC", "READY");
        mvc.perform(as(register(), delete("/api/videos/{id}", id))).andExpect(status().isNotFound());
        mvc.perform(delete("/api/videos/{id}", id)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/videos/{id}", id)).andExpect(status().isOk());
    }

    @Test
    void theStudioListsOwnVideosPageByPage() throws Exception {
        List<String> expected = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            expected.addFirst(video("PRIVATE", i % 2 == 0 ? "READY" : "FAILED").toString());
        }
        // Several videos created at the same moment must not be skipped or repeated.
        jdbc.sql("UPDATE videos SET created_at = '2026-01-01T00:00:00Z' WHERE id = ANY(?::uuid[])")
                .param("{" + String.join(",", expected.subList(17, 25)) + "}").update();
        video("PUBLIC", "DELETED");
        register();

        JsonNode first = read(mvc.perform(as(owner, get("/api/studio/videos"))));
        assertThat(first.get("videos").size()).isEqualTo(20);
        JsonNode second = read(mvc.perform(as(owner, get("/api/studio/videos")
                .param("cursor", first.get("nextCursor").asString()))));
        assertThat(second.get("nextCursor").isNull()).isTrue();

        List<String> found = new ArrayList<>();
        first.get("videos").forEach(video -> found.add(video.get("id").asString()));
        second.get("videos").forEach(video -> found.add(video.get("id").asString()));
        assertThat(found).hasSize(25).containsExactlyInAnyOrderElementsOf(expected);
        assertThat(found.subList(0, 17)).isEqualTo(expected.subList(0, 17));

        mvc.perform(as(owner, get("/api/studio/videos").param("cursor", "nonsense")))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/studio/videos")).andExpect(status().isUnauthorized());
    }

    private ResultActions openPrivate(UUID id, String token) throws Exception {
        return mvc.perform(get("/private/{id}/{token}/master.m3u8", id, token));
    }

    private ResultActions savePosition(Account viewer, UUID id, int seconds) throws Exception {
        return send(as(viewer, put("/api/videos/{id}/progress", id)), "{\"positionSec\":" + seconds + "}");
    }

    private ResultActions edit(Account account, UUID id, String body) throws Exception {
        return send(as(account, patch("/api/videos/{id}", id)), body);
    }

    private void store(UUID id, String file, String type, String content) {
        s3.putObject(r -> r.bucket(buckets.processedBucket()).key("videos/" + id + "/" + file).contentType(type),
                RequestBody.fromString(content));
    }

    private List<String> events(UUID id) {
        return jdbc.sql("SELECT topic FROM outbox WHERE aggregate_id = ? ORDER BY id")
                .param(id.toString()).query(String.class).list();
    }

    private UUID video(String visibility, String status) {
        return video(owner, visibility, status);
    }
}
