package com.hetanshi.streamtube.api.video;

import java.sql.Types;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Reads a video's counters, and what one viewer thinks of it. */
@Component
class VideoStats {

    /** @param reaction LIKE, DISLIKE or NONE */
    record Stats(long views, long likes, long dislikes, long comments, String reaction, boolean subscribed) {
    }

    private final JdbcClient jdbc;

    VideoStats(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Views that wait for the next batch are included, so the number looks live. */
    Stats of(UUID videoId, UUID viewerId) {
        return jdbc.sql("""
                SELECT v.view_count + (SELECT count(*) FROM pending_views p WHERE p.video_id = v.id),
                       v.like_count, v.dislike_count, v.comment_count,
                       COALESCE((SELECT r.reaction FROM video_reactions r
                                 WHERE r.video_id = v.id AND r.user_id = CAST(:viewer AS uuid)), 'NONE'),
                       EXISTS (SELECT 1 FROM subscriptions s
                               WHERE s.channel_id = v.channel_id AND s.subscriber_id = CAST(:viewer AS uuid))
                FROM videos v WHERE v.id = :video
                """)
                .param("video", videoId).param("viewer", viewerId, Types.OTHER)
                .query((row, n) -> new Stats(row.getLong(1), row.getLong(2), row.getLong(3), row.getLong(4),
                        row.getString(5), row.getBoolean(6))).single();
    }
}
