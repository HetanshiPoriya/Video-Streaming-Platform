package com.hetanshi.streamtube.api;

import com.hetanshi.streamtube.common.events.Topics;
import com.hetanshi.streamtube.common.testing.TestStorage;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.messaging.converter.SimpleMessageConverter;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Runs the whole application against temporary PostgreSQL, SeaweedFS and Kafka servers. No Docker needed. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "streamtube.events.enabled=true",
        "streamtube.events.poll-interval=1h", // tests publish by hand
        "streamtube.views.flush-interval=1h",
        "streamtube.trending.refresh-interval=1h",
        "streamtube.notifications.poll-interval=1h",
        "streamtube.monitoring.backlog-interval=1h",
        "management.server.port=0",
        "streamtube.upload.part-size=5MB"
})
@EmbeddedKafka(partitions = 6, topics = {Topics.VIDEO_UPLOADED, Topics.VIDEO_PROGRESS, Topics.VIDEO_READY,
        Topics.VIDEO_FAILED, Topics.VIDEO_PUBLISHED, Topics.VIDEO_UPDATED, Topics.VIDEO_DELETED},
        bootstrapServersProperty = "spring.kafka.bootstrap-servers")
@AutoConfigureMockMvc
abstract class IntegrationTest {

    private static final EmbeddedPostgres POSTGRES = startPostgres();

    @Autowired
    protected MockMvc mvc;

    @Autowired
    protected JsonMapper json;

    @Autowired
    protected JdbcClient jdbc;

    @Value("${local.server.port}")
    private int port;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl("postgres", "postgres"));
        registry.add("spring.datasource.username", () -> "postgres");
        registry.add("spring.datasource.password", () -> "postgres");
        registry.add("streamtube.auth.jwt-secret", () -> "test-only-secret-that-is-long-enough-for-hs256");
        registry.add("streamtube.storage.endpoint", () -> TestStorage.ENDPOINT);
        registry.add("streamtube.storage.public-endpoint", () -> TestStorage.ENDPOINT);
        registry.add("streamtube.storage.access-key", () -> TestStorage.ACCESS_KEY);
        registry.add("streamtube.storage.secret-key", () -> TestStorage.SECRET_KEY);
    }

    private static EmbeddedPostgres startPostgres() {
        try {
            return EmbeddedPostgres.start();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    protected record Account(String email, String handle, String accessToken, String refreshToken) {
    }

    protected Account register() throws Exception {
        String unique = UUID.randomUUID().toString().substring(0, 8);
        String email = "user_" + unique + "@example.com";
        String handle = "user_" + unique;
        JsonNode tokens = read(post("/api/auth/register", registration(email, handle))).get("tokens");
        return new Account(email, handle,
                tokens.get("accessToken").asString(), tokens.get("refreshToken").asString());
    }

    protected static MockHttpServletRequestBuilder as(Account account, MockHttpServletRequestBuilder request) {
        return request.header("Authorization", "Bearer " + account.accessToken());
    }

    /** Adds a 100-second video directly, without uploading a file. */
    protected UUID video(Account owner, String visibility, String status) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO videos (id, channel_id, title, visibility, status, size_bytes, duration_sec, renditions)
                SELECT ?, id, 'Test', ?, ?, 1, 100, '["360p", "720p"]' FROM channels WHERE handle = ?
                """).params(id, visibility, status, owner.handle()).update();
        return id;
    }

    protected static String registration(String email, String handle) {
        return """
                {"email":"%s","password":"correct-horse","handle":"%s","channelName":"My Channel"}
                """.formatted(email, handle);
    }

    protected static String refreshBody(String token) {
        return "{\"refreshToken\":\"" + token + "\"}";
    }

    protected ResultActions post(String path, String body) throws Exception {
        return send(MockMvcRequestBuilders.post(path), body);
    }

    protected ResultActions send(MockHttpServletRequestBuilder request, String body) throws Exception {
        return mvc.perform(request.contentType(MediaType.APPLICATION_JSON).content(body));
    }

    protected JsonNode read(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsString());
    }

    protected record Collector(BlockingQueue<String> messages) implements StompFrameHandler {
        @Override
        public Type getPayloadType(StompHeaders headers) {
            return byte[].class;
        }

        @Override
        public void handleFrame(StompHeaders headers, Object payload) {
            messages.add(new String((byte[]) payload, StandardCharsets.UTF_8));
        }
    }

    protected StompSession connect(String authorization) throws Exception {
        WebSocketStompClient client = new WebSocketStompClient(new StandardWebSocketClient());
        client.setMessageConverter(new SimpleMessageConverter());
        StompHeaders headers = new StompHeaders();
        if (authorization != null) {
            headers.add("Authorization", authorization);
        }
        return client.connectAsync("ws://localhost:" + port + "/ws", new WebSocketHttpHeaders(), headers,
                new StompSessionHandlerAdapter() { }).get(5, TimeUnit.SECONDS);
    }

    /** Collects the live messages of one of the user's queues. */
    protected BlockingQueue<String> listen(Account user, String queue) throws Exception {
        BlockingQueue<String> messages = new LinkedBlockingQueue<>();
        connect("Bearer " + user.accessToken()).subscribe("/user/queue/" + queue, new Collector(messages));
        Thread.sleep(300); // the subscription is not confirmed by the server
        return messages;
    }
}
