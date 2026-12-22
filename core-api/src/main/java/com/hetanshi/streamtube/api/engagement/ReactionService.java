package com.hetanshi.streamtube.api.engagement;

import com.hetanshi.streamtube.api.video.VideoService;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ReactionService {

    public enum Reaction {
        LIKE, DISLIKE, NONE
    }

    public record ReactionResponse(Reaction reaction, long likeCount, long dislikeCount) {
    }

    private final JdbcClient jdbc;
    private final VideoService videos;

    public ReactionService(JdbcClient jdbc, VideoService videos) {
        this.jdbc = jdbc;
        this.videos = videos;
    }

    @Transactional
    public ReactionResponse react(UUID userId, UUID videoId, Reaction reaction) {
        videos.requireWatchable(userId, videoId);
        // Reactions to one video take turns, so the counters always match the rows.
        jdbc.sql("SELECT 1 FROM videos WHERE id = ? FOR NO KEY UPDATE").param(videoId).query(Integer.class).single();
        Reaction previous = jdbc.sql("SELECT reaction FROM video_reactions WHERE video_id = ? AND user_id = ?")
                .params(videoId, userId).query(String.class).optional().map(Reaction::valueOf).orElse(Reaction.NONE);

        if (reaction == Reaction.NONE) {
            jdbc.sql("DELETE FROM video_reactions WHERE video_id = ? AND user_id = ?")
                    .params(videoId, userId).update();
        } else if (reaction != previous) {
            jdbc.sql("""
                    INSERT INTO video_reactions (video_id, user_id, reaction) VALUES (?, ?, ?)
                    ON CONFLICT (video_id, user_id) DO UPDATE SET reaction = EXCLUDED.reaction, created_at = now()
                    """).params(videoId, userId, reaction.name()).update();
        }
        return jdbc.sql("""
                UPDATE videos SET like_count = like_count + ?, dislike_count = dislike_count + ? WHERE id = ?
                RETURNING like_count, dislike_count
                """)
                .params(change(Reaction.LIKE, previous, reaction), change(Reaction.DISLIKE, previous, reaction), videoId)
                .query((row, n) -> new ReactionResponse(reaction, row.getLong(1), row.getLong(2))).single();
    }

    private static int change(Reaction counted, Reaction before, Reaction after) {
        return (after == counted ? 1 : 0) - (before == counted ? 1 : 0);
    }
}
