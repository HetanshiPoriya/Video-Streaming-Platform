package com.hetanshi.streamtube.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.hetanshi.streamtube.api.video.ProcessingService;
import com.hetanshi.streamtube.common.events.Topics;
import com.hetanshi.streamtube.common.events.VideoFailed;
import com.hetanshi.streamtube.common.events.VideoProgress;
import com.hetanshi.streamtube.common.events.VideoReady;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.messaging.converter.SimpleMessageConverter;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;
import tools.jackson.databind.JsonNode;

class ProcessingTest extends IntegrationTest {

    @Autowired
    ProcessingService processing;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    KafkaTemplate<String, String> kafka;
    @Value("${local.server.port}")
    int port;

    private Account account;

    @BeforeEach
    void signIn() throws Exception {
        account = register();
    }

    @Test
    void aVideoMovesFromUploadedToReady() throws Exception {
        UUID id = uploadedVideo("PUBLIC");

        processing.onProgress(new VideoProgress(id, 45));
        expect(id, "PROCESSING", 45);

        processing.onReady(ready(id));
        expect(id, "READY", 100);
        var row = jdbc.sql("SELECT duration_sec, renditions::text AS renditions, published_at FROM videos WHERE id = ?")
                .param(id).query().singleRow();
        assertThat(row.get("duration_sec")).hasToString("12.35");
        assertThat(row.get("renditions")).isEqualTo("[\"360p\", \"720p\"]");
        assertThat(row.get("published_at")).isNotNull();
    }

    @Test
    void repeatedAndLateReportsChangeNothing() throws Exception {
        UUID id = uploadedVideo("PUBLIC");

        processing.onReady(ready(id)); // arrives before any progress
        processing.onReady(ready(id));
        processing.onProgress(new VideoProgress(id, 90));
        processing.onFailed(new VideoFailed(id, "late"));

        expect(id, "READY", 100);
        assertThat(events(id)).containsExactly(Topics.VIDEO_PUBLISHED);
    }

    @Test
    void privateVideosAreNotPublished() {
        UUID id = uploadedVideo("PRIVATE");
        processing.onReady(ready(id));
        assertThat(events(id)).isEmpty();
    }

    @Test
    void reportsAboutUnknownOrDeletedVideosAreIgnored() {
        UUID id = uploadedVideo("PUBLIC");
        jdbc.sql("UPDATE videos SET status = 'DELETED' WHERE id = ?").param(id).update();

        processing.onReady(ready(id));
        processing.onReady(ready(UUID.randomUUID()));

        assertThat(events(id)).isEmpty();
    }

    @Test
    void aFailedVideoCanBeTriedAgain() throws Exception {
        UUID id = uploadedVideo("PUBLIC");
        processing.onFailed(new VideoFailed(id, "It broke"));
        mvc.perform(get("/api/videos/{id}/processing", id).header("Authorization", bearer()))
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.failureReason").value("It broke"));

        mvc.perform(MockMvcRequestBuilders.post("/api/videos/{id}/processing/retry", id).header("Authorization", bearer()))
                .andExpect(status().isAccepted());

        expect(id, "UPLOADED", 0);
        assertThat(events(id)).containsExactly(Topics.VIDEO_UPLOADED);
        mvc.perform(MockMvcRequestBuilders.post("/api/videos/{id}/processing/retry", id).header("Authorization", bearer()))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INVALID_STATE"));
    }

    @Test
    void onlyTheOwnerSeesProcessing() throws Exception {
        UUID id = uploadedVideo("PUBLIC");
        account = register();

        mvc.perform(get("/api/videos/{id}/processing", id).header("Authorization", bearer()))
                .andExpect(status().isNotFound());
        mvc.perform(MockMvcRequestBuilders.post("/api/videos/{id}/processing/retry", id).header("Authorization", bearer()))
                .andExpect(status().isNotFound());
    }

    @Test
    void workerEventsFromKafkaReachOnlyTheUploadersBrowser() throws Exception {
        UUID id = uploadedVideo("PRIVATE");
        BlockingQueue<String> mine = listen(account);
        BlockingQueue<String> someoneElses = listen(register());

        kafka.send(Topics.VIDEO_PROGRESS, id.toString(), json.writeValueAsString(new VideoProgress(id, 45)));
        assertUpdate(mine, id, "PROCESSING", 45);
        kafka.send(Topics.VIDEO_READY, id.toString(), json.writeValueAsString(ready(id)));
        assertUpdate(mine, id, "READY", 100);

        assertThat(someoneElses).isEmpty();
    }

    @Test
    void theLiveConnectionNeedsAValidToken() {
        assertThatThrownBy(() -> connect(null)).isInstanceOf(Exception.class);
        assertThatThrownBy(() -> connect("Bearer nonsense")).isInstanceOf(Exception.class);
    }

    @Test
    void clientsCannotSendMessagesOrListenToRawQueues() throws Exception {
        StompSession sender = connect(bearer());
        sender.send("/queue/video-status", "fake".getBytes(StandardCharsets.UTF_8));
        Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> !sender.isConnected());

        StompSession listener = connect(bearer());
        listener.subscribe("/queue/video-status", new Collector(new LinkedBlockingQueue<>()));
        Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> !listener.isConnected());
    }

    private record Collector(BlockingQueue<String> messages) implements StompFrameHandler {
        @Override
        public Type getPayloadType(StompHeaders headers) {
            return byte[].class;
        }

        @Override
        public void handleFrame(StompHeaders headers, Object payload) {
            messages.add(new String((byte[]) payload, StandardCharsets.UTF_8));
        }
    }

    private StompSession connect(String authorization) throws Exception {
        WebSocketStompClient client = new WebSocketStompClient(new StandardWebSocketClient());
        client.setMessageConverter(new SimpleMessageConverter());
        StompHeaders headers = new StompHeaders();
        if (authorization != null) {
            headers.add("Authorization", authorization);
        }
        return client.connectAsync("ws://localhost:" + port + "/ws", new WebSocketHttpHeaders(), headers,
                new StompSessionHandlerAdapter() { }).get(5, TimeUnit.SECONDS);
    }

    private BlockingQueue<String> listen(Account user) throws Exception {
        BlockingQueue<String> messages = new LinkedBlockingQueue<>();
        connect("Bearer " + user.accessToken()).subscribe("/user/queue/video-status", new Collector(messages));
        Thread.sleep(300); // the subscription is not confirmed by the server
        return messages;
    }

    private void assertUpdate(BlockingQueue<String> messages, UUID id, String status, int progress) throws Exception {
        String message = messages.poll(20, TimeUnit.SECONDS);
        assertThat(message).isNotNull();
        JsonNode update = json.readTree(message);
        assertThat(update.get("videoId").asString()).isEqualTo(id.toString());
        assertThat(update.get("status").asString()).isEqualTo(status);
        assertThat(update.get("progress").asInt()).isEqualTo(progress);
    }

    private String bearer() {
        return "Bearer " + account.accessToken();
    }

    private void expect(UUID id, String status, int progress) throws Exception {
        mvc.perform(get("/api/videos/{id}/processing", id).header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(status))
                .andExpect(jsonPath("$.progress").value(progress));
    }

    private static VideoReady ready(UUID id) {
        return new VideoReady(id, 12.345, 1280, 720, List.of("360p", "720p"),
                "videos/" + id + "/", "thumbs/" + id + ".jpg");
    }

    private List<String> events(UUID id) {
        return jdbc.sql("SELECT topic FROM outbox WHERE aggregate_id = ? ORDER BY id")
                .param(id.toString()).query(String.class).list();
    }

    private UUID uploadedVideo(String visibility) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO videos (id, channel_id, title, visibility, status, raw_key, size_bytes)
                SELECT ?, id, 'Test', ?, 'UPLOADED', 'raw/x', 1 FROM channels WHERE handle = ?
                """).params(id, visibility, account.handle()).update();
        return id;
    }
}
