package com.hetanshi.streamtube.api.discovery;

import com.hetanshi.streamtube.api.discovery.DiscoveryDtos.VideoCard;
import com.hetanshi.streamtube.api.video.Category;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** What is popular right now. Everything loses 10% of its weight per hour, so old hits make room for new ones. */
@Service
public class TrendingService {

    private static final int LIST_SIZE = 50;

    private final JdbcClient jdbc;

    public TrendingService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Quiet days are filled up with the newest videos. The list size is part of the text and not a parameter:
     * PostgreSQL would otherwise expect a long list and read every video.
     */
    @Transactional(readOnly = true)
    public List<VideoCard> list(Category category) {
        String inCategory = category == null ? "" : " AND category = :category";
        return jdbc.sql("SELECT" + VideoCards.COLUMNS + """
                FROM (SELECT video_id, score FROM trending
                      UNION ALL
                      (SELECT id, NULL FROM videos WHERE status = 'READY' AND visibility = 'PUBLIC'%1$s
                         AND NOT EXISTS (SELECT 1 FROM trending WHERE video_id = videos.id)
                       ORDER BY published_at DESC, id DESC LIMIT %2$d)) t
                JOIN videos v ON v.id = t.video_id JOIN channels ch ON ch.id = v.channel_id
                WHERE v.status = 'READY' AND v.visibility = 'PUBLIC'%1$s
                ORDER BY t.score DESC NULLS LAST, v.published_at DESC, v.id DESC LIMIT %2$d
                """.formatted(inCategory, LIST_SIZE))
                .param("category", category == null ? "" : category.name())
                .query(VideoCards::map).list();
    }

    /** A like or a comment counts as half a view, and several comments of one person as one. */
    @Scheduled(fixedDelayString = "${streamtube.trending.refresh-interval}")
    @Transactional
    public void refresh() {
        boolean alone = jdbc.sql("SELECT pg_try_advisory_xact_lock(hashtext('trending.refresh'))")
                .query(Boolean.class).single();
        if (!alone) {
            return; // another instance is doing it
        }
        jdbc.sql("DELETE FROM hourly_views WHERE hour <= now() - INTERVAL '24 hours'").update();
        jdbc.sql("DELETE FROM trending").update();
        jdbc.sql("""
                WITH activity AS (
                  SELECT video_id, views::float8 AS points, hour AS at FROM hourly_views
                  UNION ALL
                  SELECT video_id, 0.5, created_at FROM video_reactions
                  WHERE reaction = 'LIKE' AND created_at > now() - INTERVAL '24 hours'
                  UNION ALL
                  SELECT video_id, 0.5, max(created_at) FROM comments
                  WHERE NOT deleted AND created_at > now() - INTERVAL '24 hours' GROUP BY video_id, user_id
                )
                INSERT INTO trending (video_id, score)
                SELECT a.video_id, sum(a.points * power(0.9::float8, EXTRACT(EPOCH FROM now() - a.at)::float8 / 3600))
                FROM activity a JOIN videos v ON v.id = a.video_id
                WHERE v.status = 'READY' AND v.visibility = 'PUBLIC'
                GROUP BY a.video_id ORDER BY 2 DESC LIMIT 500
                """).update();
    }
}
