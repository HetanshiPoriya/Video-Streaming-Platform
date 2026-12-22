package com.hetanshi.streamtube.api.discovery;

import com.hetanshi.streamtube.api.discovery.DiscoveryDtos.VideoCard;
import com.hetanshi.streamtube.api.video.Category;
import java.sql.Types;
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

    /** Quiet days are filled up with the newest videos. */
    @Transactional(readOnly = true)
    public List<VideoCard> list(Category category) {
        return jdbc.sql("SELECT" + VideoCards.COLUMNS + """
                FROM videos v JOIN channels ch ON ch.id = v.channel_id LEFT JOIN trending t ON t.video_id = v.id
                WHERE v.status = 'READY' AND v.visibility = 'PUBLIC'
                  AND (CAST(:category AS text) IS NULL OR v.category = :category)
                  AND (t.video_id IS NOT NULL OR v.id IN (
                         SELECT n.id FROM videos n WHERE n.status = 'READY' AND n.visibility = 'PUBLIC'
                           AND (CAST(:category AS text) IS NULL OR n.category = :category)
                         ORDER BY n.published_at DESC, n.id DESC LIMIT :limit))
                ORDER BY t.score DESC NULLS LAST, v.published_at DESC, v.id DESC LIMIT :limit
                """)
                .param("category", category == null ? null : category.name(), Types.VARCHAR)
                .param("limit", LIST_SIZE).query(VideoCards::map).list();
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
