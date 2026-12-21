package com.hetanshi.streamtube.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.hetanshi.streamtube.api.upload.BucketInitializer;
import com.hetanshi.streamtube.api.upload.UploadCleanupJob;
import com.hetanshi.streamtube.common.storage.StorageProperties;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import software.amazon.awssdk.services.s3.S3Client;
import tools.jackson.databind.JsonNode;

class UploadTest extends IntegrationTest {

    private static final int PART = 5 * 1024 * 1024;

    private final HttpClient http = HttpClient.newHttpClient();

    @Autowired
    JdbcClient jdbc;
    @Autowired
    S3Client s3;
    @Autowired
    StorageProperties storage;
    @Autowired
    UploadCleanupJob cleanup;

    private Account account;

    @BeforeAll
    static void createBuckets(@Autowired BucketInitializer buckets) {
        Awaitility.await().atMost(Duration.ofSeconds(30)).ignoreExceptions().until(() -> {
            buckets.createBuckets();
            return true;
        });
    }

    @BeforeEach
    void signIn() throws Exception {
        account = register();
    }

    @Test
    void uploadedPartsAreJoinedIntoTheOriginalFile() throws Exception {
        byte[] file = video(2 * PART + 1000);
        String id = start(file.length);

        Map<Integer, String> etags = putParts(id, file, 3, 1, 2); // any order works
        complete(id, etags).andExpect(status().isAccepted()).andExpect(jsonPath("$.status").value("UPLOADED"));

        byte[] stored = s3.getObjectAsBytes(r -> r.bucket(storage.rawBucket()).key(rawKey(id))).asByteArray();
        assertThat(Arrays.equals(stored, file)).isTrue();
        JsonNode event = json.readTree(jdbc.sql("SELECT payload::text FROM outbox WHERE aggregate_id = ?")
                .param(id).query(String.class).single());
        assertThat(event.get("videoId").asString()).isEqualTo(id);
        assertThat(event.get("rawKey").asString()).isEqualTo(rawKey(id));
        assertThat(event.get("sizeBytes").asLong()).isEqualTo(file.length);
    }

    @Test
    void anInterruptedUploadResumesWithOnlyTheMissingParts() throws Exception {
        byte[] file = video(2 * PART + 1000);
        String id = start(file.length);
        putParts(id, file, 1);

        JsonNode uploaded = read(mvc.perform(get("/api/videos/{id}/uploads/status", id)
                .header("Authorization", bearer())).andExpect(status().isOk())).get("uploadedParts");
        assertThat(uploaded.size()).isEqualTo(1);
        assertThat(uploaded.get(0).get("partNumber").asInt()).isEqualTo(1);

        Map<Integer, String> etags = putParts(id, file, 2, 3);
        etags.put(1, uploaded.get(0).get("etag").asString());
        complete(id, etags).andExpect(status().isAccepted());
    }

    @Test
    void completingWithAMissingPartIsRejectedAndCanStillBeFinished() throws Exception {
        byte[] file = video(PART + 1000);
        String id = start(file.length);
        Map<Integer, String> etags = putParts(id, file, 1);

        complete(id, etags).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("UPLOAD_INCOMPLETE"));

        etags.putAll(putParts(id, file, 2));
        complete(id, etags).andExpect(status().isAccepted());
    }

    @Test
    void wrongEtagsAreRejected() throws Exception {
        byte[] file = video(1000);
        String id = start(file.length);
        putParts(id, file, 1);

        complete(id, Map.of(1, "0123456789abcdef")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PART_MISMATCH"));
    }

    @Test
    void storageRefusesAPartOfTheWrongSize() throws Exception {
        String id = start(1000);

        assertThat(put(urls(id, 1).get(1), video(5000)).statusCode()).isEqualTo(403);
    }

    @Test
    void aFileThatIsNotAVideoIsDeleted() throws Exception {
        byte[] file = "<html>definitely not a video</html>".getBytes();
        String id = start(file.length);

        complete(id, putParts(id, file, 1)).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("NOT_A_VIDEO"));

        assertThat(videoStatus(id)).isEqualTo("ABORTED");
        assertThat(s3.listObjectsV2(r -> r.bucket(storage.rawBucket()).prefix("raw/" + id)).contents()).isEmpty();
        assertThat(eventCount(id)).isZero();
    }

    @Test
    void simultaneousCompletionsPublishOneEvent() throws Exception {
        byte[] file = video(1000);
        String id = start(file.length);
        Map<Integer, String> etags = putParts(id, file, 1);

        Callable<Integer> attempt = () -> complete(id, etags).andReturn().getResponse().getStatus();
        try (var pool = Executors.newFixedThreadPool(5)) {
            assertThat(pool.invokeAll(Collections.nCopies(5, attempt))).extracting(Future::resultNow)
                    .containsExactlyInAnyOrder(202, 409, 409, 409, 409);
        }
        assertThat(eventCount(id)).isEqualTo(1);
    }

    @Test
    void completionCanBeRetriedAfterTheDatabaseMissedIt() throws Exception {
        byte[] file = video(1000);
        String id = start(file.length);
        Map<Integer, String> etags = putParts(id, file, 1);
        complete(id, etags).andExpect(status().isAccepted());
        // Same situation as a crash after storage joined the parts but before the commit.
        jdbc.sql("UPDATE videos SET status = 'UPLOADING' WHERE id = ?::uuid").param(id).update();

        complete(id, etags).andExpect(status().isAccepted());
    }

    @Test
    void cancellingRemovesTheParts() throws Exception {
        byte[] file = video(1000);
        String id = start(file.length);
        putParts(id, file, 1);

        mvc.perform(delete("/api/videos/{id}/uploads", id).header("Authorization", bearer()))
                .andExpect(status().isNoContent());

        assertThat(videoStatus(id)).isEqualTo("ABORTED");
        assertThat(openUploads(id)).isZero();
        mvc.perform(get("/api/videos/{id}/uploads/status", id).header("Authorization", bearer()))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INVALID_STATE"));
    }

    @Test
    void onlyAbandonedUploadsAreCleanedUp() throws Exception {
        String old = start(1000);
        String active = start(1000);
        jdbc.sql("UPDATE videos SET updated_at = now() - INTERVAL '25 hours' WHERE id = ?::uuid").param(old).update();

        cleanup.abortAbandonedUploads();

        assertThat(videoStatus(old)).isEqualTo("ABORTED");
        assertThat(openUploads(old)).isZero();
        assertThat(videoStatus(active)).isEqualTo("UPLOADING");
        assertThat(openUploads(active)).isEqualTo(1);
    }

    @Test
    void anotherUsersUploadLooksLikeItDoesNotExist() throws Exception {
        String id = start(1000);
        account = register();

        mvc.perform(get("/api/videos/{id}/uploads/status", id).header("Authorization", bearer()))
                .andExpect(status().isNotFound());
        mvc.perform(delete("/api/videos/{id}/uploads", id).header("Authorization", bearer()))
                .andExpect(status().isNotFound());
        complete(id, Map.of(1, "x")).andExpect(status().isNotFound());
        assertThat(videoStatus(id)).isEqualTo("UPLOADING");
    }

    @Test
    void badUploadRequestsAreRejected() throws Exception {
        init("notes.txt", 1000, "text/plain").andExpect(status().isBadRequest());
        init("empty.mp4", 0, "video/mp4").andExpect(status().isBadRequest());
        init("huge.mp4", (5L << 30) + 1, "video/mp4").andExpect(status().isContentTooLarge())
                .andExpect(jsonPath("$.code").value("FILE_TOO_LARGE"));
        post("/api/videos/uploads", "{}").andExpect(status().isUnauthorized());
    }

    @Test
    void uploadsPerDayAreLimited() throws Exception {
        for (int i = 0; i < 20; i++) {
            start(1000);
        }
        init("one-more.mp4", 1000, "video/mp4").andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("UPLOAD_LIMIT"));
    }

    @Test
    void onlyTheWebAppMayUploadFromABrowser() throws Exception {
        String url = urls(start(1000), 1).get(1);

        assertThat(allowedOrigin(url, "http://localhost:8080")).isEqualTo("http://localhost:8080");
        assertThat(allowedOrigin(url, "https://evil.example")).isNull();
    }

    private String bearer() {
        return "Bearer " + account.accessToken();
    }

    private ResultActions init(String name, long size, String type) throws Exception {
        return send(MockMvcRequestBuilders.post("/api/videos/uploads").header("Authorization", bearer()),
                "{\"fileName\":\"%s\",\"sizeBytes\":%d,\"contentType\":\"%s\",\"tags\":[\"Cricket\"]}"
                        .formatted(name, size, type));
    }

    private String start(long size) throws Exception {
        return read(init("my match.mp4", size, "video/mp4").andExpect(status().isCreated()))
                .get("videoId").asString();
    }

    private Map<Integer, String> urls(String id, Integer... numbers) throws Exception {
        JsonNode urls = read(send(MockMvcRequestBuilders.post("/api/videos/{id}/uploads/parts/urls", id)
                .header("Authorization", bearer()), "{\"partNumbers\":" + Arrays.toString(numbers) + "}")
                .andExpect(status().isOk()));
        return urls.valueStream().collect(Collectors.toMap(
                url -> url.get("partNumber").asInt(), url -> url.get("url").asString()));
    }

    private Map<Integer, String> putParts(String id, byte[] file, Integer... numbers) throws Exception {
        Map<Integer, String> urls = urls(id, numbers);
        Map<Integer, String> etags = new LinkedHashMap<>();
        for (int n : numbers) {
            byte[] part = Arrays.copyOfRange(file, (n - 1) * PART, Math.min(n * PART, file.length));
            HttpResponse<String> response = put(urls.get(n), part);
            assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
            etags.put(n, response.headers().firstValue("ETag").orElseThrow());
        }
        return etags;
    }

    private HttpResponse<String> put(String url, byte[] body) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(url))
                .PUT(HttpRequest.BodyPublishers.ofByteArray(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    /** What storage answers when a browser on that origin asks whether it may upload. */
    private static String allowedOrigin(String url, String origin) throws Exception {
        System.setProperty("sun.net.http.allowRestrictedHeaders", "true"); // lets the test set Origin
        HttpURLConnection connection = (HttpURLConnection) URI.create(url).toURL().openConnection();
        connection.setRequestMethod("OPTIONS");
        connection.setRequestProperty("Origin", origin);
        connection.setRequestProperty("Access-Control-Request-Method", "PUT");
        return connection.getHeaderField("Access-Control-Allow-Origin");
    }

    private ResultActions complete(String id, Map<Integer, String> etags) throws Exception {
        List<Map<String, Object>> parts = etags.entrySet().stream()
                .map(e -> Map.<String, Object>of("partNumber", e.getKey(), "etag", e.getValue())).toList();
        return send(MockMvcRequestBuilders.post("/api/videos/{id}/uploads/complete", id)
                .header("Authorization", bearer()), json.writeValueAsString(Map.of("parts", parts)));
    }

    private String rawKey(String id) {
        return "raw/" + id + "/my_match.mp4";
    }

    private String videoStatus(String id) {
        return jdbc.sql("SELECT status FROM videos WHERE id = ?::uuid").param(id).query(String.class).single();
    }

    private long eventCount(String id) {
        return jdbc.sql("SELECT count(*) FROM outbox WHERE aggregate_id = ?").param(id).query(Long.class).single();
    }

    private long openUploads(String id) {
        return s3.listMultipartUploads(r -> r.bucket(storage.rawBucket())).uploads().stream()
                .filter(upload -> upload.key().contains(id)).count();
    }

    /** Random bytes behind a real MP4 header. */
    private static byte[] video(int size) {
        byte[] file = new byte[size];
        new Random(size).nextBytes(file);
        byte[] header = {0, 0, 0, 0x20, 'f', 't', 'y', 'p', 'i', 's', 'o', 'm'};
        System.arraycopy(header, 0, file, 0, header.length);
        return file;
    }
}
