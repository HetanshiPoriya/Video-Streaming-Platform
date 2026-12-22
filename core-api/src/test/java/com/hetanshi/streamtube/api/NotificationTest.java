package com.hetanshi.streamtube.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.hetanshi.streamtube.api.notification.NewVideoAnnouncer;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.JsonNode;

class NotificationTest extends IntegrationTest {

    @Autowired
    NewVideoAnnouncer announcer;

    private Account channel;
    private Account subscriber;

    @BeforeEach
    void setUp() throws Exception {
        channel = register();
        subscriber = register();
        mvc.perform(as(subscriber, MockMvcRequestBuilders.post("/api/channels/{handle}/subscribe", channel.handle())));
    }

    @Test
    void subscribersHearAboutANewVideoOnce() throws Exception {
        UUID id = video(channel, "PRIVATE", "READY");
        announcer.announceAll();
        assertThat(unread(subscriber)).isZero();

        show(id, "PUBLIC");
        CompletableFuture.allOf(CompletableFuture.runAsync(announcer::announceAll),
                CompletableFuture.runAsync(announcer::announceAll)).get(20, TimeUnit.SECONDS);
        show(id, "PRIVATE");
        show(id, "PUBLIC");
        announcer.announceAll();

        mvc.perform(as(subscriber, get("/api/notifications"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.notifications.length()").value(1))
                .andExpect(jsonPath("$.notifications[0].videoId").value(id.toString()))
                .andExpect(jsonPath("$.notifications[0].channelHandle").value("@" + channel.handle()))
                .andExpect(jsonPath("$.notifications[0].read").value(false));
        assertThat(unread(channel)).isZero();
        assertThat(unread(register())).isZero();
    }

    @Test
    void theyArriveLiveButOnlyForSubscribers() throws Exception {
        BlockingQueue<String> messages = listen(subscriber, "notifications");
        BlockingQueue<String> others = listen(register(), "notifications");
        UUID id = video(channel, "PRIVATE", "READY");
        show(id, "PUBLIC");
        announcer.announceAll();

        String message = messages.poll(10, TimeUnit.SECONDS);
        assertThat(message).isNotNull();
        assertThat(json.readTree(message).get("videoId").asString()).isEqualTo(id.toString());
        assertThat(others).isEmpty();
    }

    @Test
    void readingClearsTheCountAndHiddenVideosDisappear() throws Exception {
        UUID first = video(channel, "PRIVATE", "READY");
        UUID second = video(channel, "PRIVATE", "READY");
        show(first, "PUBLIC");
        show(second, "PUBLIC");
        announcer.announceAll();
        assertThat(unread(subscriber)).isEqualTo(2);

        show(first, "PRIVATE");
        assertThat(unread(subscriber)).isEqualTo(1);
        mvc.perform(as(subscriber, MockMvcRequestBuilders.post("/api/notifications/read")))
                .andExpect(status().isNoContent());
        assertThat(unread(subscriber)).isZero();
        mvc.perform(as(subscriber, get("/api/notifications")))
                .andExpect(jsonPath("$.notifications.length()").value(1))
                .andExpect(jsonPath("$.notifications[0].read").value(true));
    }

    @Test
    void theListIsPaged() throws Exception {
        for (int i = 0; i < 25; i++) {
            show(video(channel, "PRIVATE", "READY"), "PUBLIC");
        }
        announcer.announceAll();
        // The same moment for all of them is where paging usually goes wrong.
        jdbc.sql("UPDATE notifications SET created_at = '2026-01-01T00:00:00Z'").update();

        List<String> found = new ArrayList<>();
        JsonNode first = read(mvc.perform(as(subscriber, get("/api/notifications"))));
        JsonNode second = read(mvc.perform(as(subscriber, get("/api/notifications")
                .param("cursor", first.get("nextCursor").asString()))));
        first.get("notifications").forEach(n -> found.add(n.get("id").asString()));
        second.get("notifications").forEach(n -> found.add(n.get("id").asString()));
        assertThat(found).hasSize(25).doesNotHaveDuplicates();
        assertThat(second.get("nextCursor").isNull()).isTrue();
    }

    @Test
    void guestsHaveNoNotifications() throws Exception {
        mvc.perform(get("/api/notifications")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/notifications/unread")).andExpect(status().isUnauthorized());
        mvc.perform(MockMvcRequestBuilders.post("/api/notifications/read")).andExpect(status().isUnauthorized());
    }

    private void show(UUID id, String visibility) throws Exception {
        send(as(channel, patch("/api/videos/{id}", id)), "{\"visibility\":\"" + visibility + "\"}")
                .andExpect(status().isOk());
    }

    private long unread(Account account) throws Exception {
        return read(mvc.perform(as(account, get("/api/notifications/unread")))).get("unread").asLong();
    }
}
