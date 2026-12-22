package com.hetanshi.streamtube.system;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.IntStream;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Follows videos through the whole system, using only what a browser can use. Needs FFmpeg. */
class VideoLifeIT {

    private static final String FFMPEG = Optional.ofNullable(System.getenv("FFMPEG_PATH")).orElse("ffmpeg");
    private static final JsonMapper JSON = JsonMapper.shared();
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    @TempDir
    static Path folder;

    private static RunningSystem system;
    private static byte[] clip;

    @BeforeAll
    static void start() throws Exception {
        assumeTrue(run(FFMPEG, "-version"), "FFmpeg is not installed");
        Path file = folder.resolve("clip.mp4");
        // The noise makes the file larger than one 5 MB part.
        assertThat(run(FFMPEG, "-f", "lavfi", "-i", "testsrc2=size=1280x720:rate=25,noise=alls=30:allf=t",
                "-f", "lavfi", "-i", "sine=frequency=440", "-t", "13", "-c:v", "libx264", "-preset", "ultrafast",
                "-b:v", "6M", "-pix_fmt", "yuv420p", file.toString())).isTrue();
        clip = Files.readAllBytes(file);
        system = new RunningSystem(folder);
    }

    @AfterAll
    static void stop() throws IOException {
        if (system != null) {
            system.close();
        }
    }

    @Test
    void aVideoIsUploadedConvertedFoundWatchedAndDeleted() throws Exception {
        Process worker = system.startWorker();
        Account owner = register();
        Account follower = register();
        expect(200, request("POST", "/api/channels/" + owner.handle() + "/subscribe", follower, null));

        String id = upload(owner, "Volcano at sunrise", "PRIVATE");
        awaitReady(owner, id);

        // Private: only the signed link of the owner works.
        expect(404, request("GET", "/api/videos/" + id, follower, null));
        expect(404, request("GET", "/stream/" + id + "/master.m3u8", null, null));
        JsonNode mine = json(200, "GET", "/api/videos/" + id, owner, null);
        requirePlayable(URI.create(system.api).resolve(mine.get("playbackUrl").asString()));

        // Public: everybody can watch and find it, and the follower hears about it.
        json(200, "PATCH", "/api/videos/" + id, owner, Map.of("visibility", "PUBLIC"));
        JsonNode video = json(200, "GET", "/api/videos/" + id, null, null);
        assertThat(video.get("renditions").toString()).isEqualTo("[\"360p\",\"480p\",\"720p\"]");
        requirePlayable(URI.create(system.api).resolve(video.get("playbackUrl").asString()));
        assertThat(bytes(URI.create(system.api).resolve(video.get("thumbnailUrl").asString())))
                .startsWith(0xFF, 0xD8); // a JPEG file
        for (String words : List.of("volcanoes", "volcnao")) {
            JsonNode found = json(200, "GET", "/api/search?q=" + words, null, null).get("videos");
            assertThat(found.size()).as(words).isEqualTo(1);
            assertThat(found.get(0).get("id").asString()).isEqualTo(id);
        }
        Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(
                json(200, "GET", "/api/notifications", follower, null).toString()).contains(id));
        for (int i = 0; i < 2; i++) { // the second one comes too soon to count
            assertThat(request("POST", "/api/videos/" + id + "/views", follower, null).statusCode()).isLessThan(300);
        }
        assertThat(json(200, "GET", "/api/videos/" + id, null, null).get("viewCount").asInt()).isEqualTo(1);

        expect(204, request("DELETE", "/api/videos/" + id, owner, null));
        expect(404, request("GET", "/api/videos/" + id, null, null));
        expect(404, request("GET", "/stream/" + id + "/master.m3u8", null, null));
        assertThat(json(200, "GET", "/api/search?q=volcano", null, null).get("videos").size()).isZero();
        RunningSystem.kill(worker);
    }

    @Test
    void anotherWorkerTakesOverWhenOneIsKilled() throws Exception {
        Process first = system.startWorker();
        Account owner = register();
        String id = upload(owner, "Glacier", "UNLISTED");
        Awaitility.await().atMost(Duration.ofSeconds(60)).pollInterval(Duration.ofMillis(50))
                .until(() -> processing(owner, id).get("status").asString().equals("PROCESSING"));
        RunningSystem.kill(first);

        Process second = system.startWorker();
        awaitReady(owner, id);

        requirePlayable(URI.create(system.api + "/stream/" + id + "/master.m3u8"));
        RunningSystem.kill(second);
    }

    private record Account(String handle, String token) {
    }

    private static Account register() throws Exception {
        String handle = "user_" + UUID.randomUUID().toString().substring(0, 8);
        JsonNode created = json(201, "POST", "/api/auth/register", null, Map.of("email", handle + "@example.com",
                "password", "correct-horse", "handle", handle, "channelName", "My Channel"));
        return new Account(handle, created.get("tokens").get("accessToken").asString());
    }

    /** Sends the first part, then continues as if the page had been closed and opened again. */
    private static String upload(Account owner, String title, String visibility) throws Exception {
        JsonNode started = json(201, "POST", "/api/videos/uploads", owner, Map.of("fileName", "clip.mp4",
                "sizeBytes", clip.length, "contentType", "video/mp4", "title", title, "visibility", visibility));
        String id = started.get("videoId").asString();
        int partSize = started.get("partSize").asInt();
        int parts = started.get("totalParts").asInt();
        assertThat(parts).isGreaterThan(1);
        putPart(owner, id, 1, partSize);

        Map<Integer, String> etags = new TreeMap<>();
        for (JsonNode part : json(200, "GET", "/api/videos/" + id + "/uploads/status", owner, null)
                .get("uploadedParts")) {
            etags.put(part.get("partNumber").asInt(), part.get("etag").asString());
        }
        assertThat(etags).containsOnlyKeys(1);
        for (int n : IntStream.rangeClosed(2, parts).toArray()) {
            etags.put(n, putPart(owner, id, n, partSize));
        }
        json(202, "POST", "/api/videos/" + id + "/uploads/complete", owner, Map.of("parts", etags.entrySet().stream()
                .map(part -> Map.of("partNumber", part.getKey(), "etag", part.getValue())).toList()));
        return id;
    }

    private static String putPart(Account owner, String id, int number, int partSize) throws Exception {
        String url = json(200, "POST", "/api/videos/" + id + "/uploads/parts/urls", owner,
                Map.of("partNumbers", List.of(number))).get(0).get("url").asString();
        byte[] part = Arrays.copyOfRange(clip, (number - 1) * partSize, Math.min(number * partSize, clip.length));
        HttpResponse<String> response = HTTP.send(HttpRequest.newBuilder(URI.create(url))
                .PUT(BodyPublishers.ofByteArray(part)).build(), BodyHandlers.ofString());
        expect(200, response);
        return response.headers().firstValue("ETag").orElseThrow();
    }

    private static JsonNode processing(Account owner, String id) throws Exception {
        return json(200, "GET", "/api/videos/" + id + "/processing", owner, null);
    }

    private static void awaitReady(Account owner, String id) throws Exception {
        JsonNode last = Awaitility.await().atMost(Duration.ofMinutes(3)).pollInterval(Duration.ofMillis(300))
                .until(() -> processing(owner, id), now ->
                        List.of("READY", "FAILED").contains(now.get("status").asString()));
        assertThat(last.get("status").asString()).as(() -> last + "\n" + lastLogs()).isEqualTo("READY");
    }

    private static String lastLogs() {
        try {
            return system.logs();
        } catch (IOException e) {
            return e.toString();
        }
    }

    /** Follows the addresses from the main playlist to the first segment of every quality, like a player. */
    private static void requirePlayable(URI master) throws Exception {
        List<String> qualities = addresses(master);
        assertThat(qualities).hasSize(3);
        for (String quality : qualities) {
            URI playlist = master.resolve(quality);
            List<String> segments = addresses(playlist);
            assertThat(segments).hasSize(3); // 6 + 6 + 1 seconds
            assertThat(bytes(playlist.resolve(segments.getFirst()))).startsWith(0x47); // an MPEG-TS file
        }
    }

    private static List<String> addresses(URI playlist) throws Exception {
        return new String(bytes(playlist)).lines().filter(line -> !line.isBlank() && !line.startsWith("#")).toList();
    }

    private static byte[] bytes(URI address) throws Exception {
        HttpResponse<byte[]> response = HTTP.send(HttpRequest.newBuilder(address).build(), BodyHandlers.ofByteArray());
        assertThat(response.statusCode()).as(address.getPath()).isEqualTo(200);
        return response.body();
    }

    private static JsonNode json(int status, String method, String path, Account account, Object body)
            throws Exception {
        HttpResponse<String> response = request(method, path, account, body);
        expect(status, response);
        return JSON.readTree(response.body());
    }

    private static HttpResponse<String> request(String method, String path, Account account, Object body)
            throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(system.api + path))
                .header("Content-Type", "application/json")
                .method(method, body == null ? BodyPublishers.noBody()
                        : BodyPublishers.ofString(JSON.writeValueAsString(body)));
        if (account != null) {
            request.header("Authorization", "Bearer " + account.token());
        }
        return HTTP.send(request.build(), BodyHandlers.ofString());
    }

    private static void expect(int status, HttpResponse<String> response) {
        assertThat(response.statusCode())
                .as(() -> response.request().method() + " " + response.uri().getPath() + ": " + response.body())
                .isEqualTo(status);
    }

    private static boolean run(String... command) throws InterruptedException {
        try {
            return new ProcessBuilder(command).redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD).start().waitFor() == 0;
        } catch (IOException e) {
            return false;
        }
    }
}
