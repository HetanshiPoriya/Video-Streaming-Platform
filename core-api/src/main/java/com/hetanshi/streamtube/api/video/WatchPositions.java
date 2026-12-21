package com.hetanshi.streamtube.api.video;

import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Remembers where each user stopped watching. */
@Component
class WatchPositions {

    private final JdbcClient jdbc;

    WatchPositions(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    void save(UUID userId, UUID videoId, int positionSec) {
        jdbc.sql("""
                INSERT INTO watch_history (user_id, video_id, last_position_sec) VALUES (?, ?, ?)
                ON CONFLICT (user_id, video_id)
                DO UPDATE SET last_position_sec = EXCLUDED.last_position_sec, watched_at = now()
                """).params(userId, videoId, positionSec).update();
    }

    /** Empty near the start and the end, where continuing makes no sense. */
    Optional<Integer> resumeAt(UUID userId, UUID videoId, double durationSec) {
        return jdbc.sql("SELECT last_position_sec FROM watch_history WHERE user_id = ? AND video_id = ?")
                .params(userId, videoId).query(Integer.class).optional()
                .filter(position -> position > durationSec * 0.05 && position < durationSec * 0.95);
    }
}
