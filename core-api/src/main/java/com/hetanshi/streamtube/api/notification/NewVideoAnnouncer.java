package com.hetanshi.streamtube.api.notification;

import com.hetanshi.streamtube.api.notification.NotificationDtos.NotificationResponse;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.user.SimpUserRegistry;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Tells subscribers about new videos. It runs apart from publishing, so a channel with many followers
 * does not have to wait. A video is marked in the same transaction, so a crash neither skips nor repeats it.
 */
@Component
public class NewVideoAnnouncer {

    private record NewVideo(UUID id, UUID channelId) {
    }

    private record Message(UUID userId, NotificationResponse notification) {
    }

    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    private final SimpMessagingTemplate messaging;
    private final SimpUserRegistry connected;

    public NewVideoAnnouncer(JdbcClient jdbc, TransactionTemplate transaction, SimpMessagingTemplate messaging,
                             SimpUserRegistry connected) {
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.messaging = messaging;
        this.connected = connected;
    }

    @Scheduled(fixedDelayString = "${streamtube.notifications.poll-interval}")
    public void announceAll() {
        while (announceNext()) {
            // one transaction per video
        }
    }

    private boolean announceNext() {
        List<Message> messages = transaction.execute(status -> jdbc.sql("""
                SELECT id, channel_id FROM videos
                WHERE NOT subscribers_notified AND status = 'READY' AND visibility = 'PUBLIC'
                  AND published_at IS NOT NULL
                ORDER BY published_at LIMIT 1 FOR NO KEY UPDATE SKIP LOCKED
                """).query(NewVideo.class).optional().map(this::announce).orElse(null));
        if (messages == null) {
            return false;
        }
        // Only after the commit, so nobody hears about a notification that does not exist.
        messages.forEach(message -> messaging.convertAndSendToUser(
                message.userId().toString(), "/queue/notifications", message.notification()));
        return true;
    }

    /** The database copies the list of subscribers itself. Only those who are online come back, for live messages. */
    private List<Message> announce(NewVideo video) {
        jdbc.sql("""
                INSERT INTO notifications (user_id, video_id)
                SELECT subscriber_id, ? FROM subscriptions WHERE channel_id = ? ON CONFLICT DO NOTHING
                """).params(video.id(), video.channelId()).update();
        jdbc.sql("UPDATE videos SET subscribers_notified = true WHERE id = ?").param(video.id()).update();

        String online = connected.getUsers().stream().map(user -> user.getName())
                .collect(Collectors.joining(",", "{", "}"));
        return jdbc.sql(NotificationService.SELECT
                        + "WHERE n.video_id = :video AND n.user_id = ANY(CAST(:online AS uuid[]))")
                .params(Map.of("video", video.id(), "online", online))
                .query((row, n) -> new Message(row.getObject("user_id", UUID.class), NotificationService.map(row, n)))
                .list();
    }

    @Scheduled(fixedDelayString = "PT1H", initialDelayString = "PT1M")
    void deleteOld() {
        jdbc.sql("DELETE FROM notifications WHERE created_at < now() - INTERVAL '90 days'").update();
    }
}
