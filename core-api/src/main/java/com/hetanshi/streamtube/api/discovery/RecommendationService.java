package com.hetanshi.streamtube.api.discovery;

import com.hetanshi.streamtube.api.discovery.DiscoveryDtos.VideoCard;
import com.hetanshi.streamtube.api.video.VideoService;
import java.sql.Types;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Picks what to watch next. Half of the score comes from what other viewers of this video also watched,
 * 30% from shared words, tags and channel, and 20% from popularity. Each part is scaled to 0..1 first.
 */
@Service
public class RecommendationService {

    private static final int LIST_SIZE = 12;

    private final JdbcClient jdbc;
    private final VideoService videos;

    public RecommendationService(JdbcClient jdbc, VideoService videos) {
        this.jdbc = jdbc;
        this.videos = videos;
    }

    /** Leaves out what the viewer has already seen. Only recent viewers are compared, so hits stay fast too. */
    @Transactional(readOnly = true)
    public List<VideoCard> upNext(UUID viewerId, UUID videoId) {
        videos.requireWatchable(viewerId, videoId);
        return jdbc.sql("""
                WITH topic AS (
                  SELECT string_agg('''' || word || '''', ' | ')::tsquery AS query
                  FROM video_search, unnest(tsvector_to_array(ts_filter(document, '{a,b}'))) word
                  WHERE video_id = :video AND word !~ '[''\\\\]'
                ), together AS (
                  SELECT other.video_id, count(*) AS points
                  FROM (SELECT user_id FROM watch_history WHERE video_id = :video
                        ORDER BY watched_at DESC LIMIT 500) fans
                  JOIN watch_history other ON other.user_id = fans.user_id
                  WHERE other.video_id <> :video
                  GROUP BY other.video_id ORDER BY points DESC LIMIT 100
                ), alike AS (
                  SELECT s.video_id, ts_rank(s.document, topic.query) AS points
                  FROM topic JOIN video_search s ON s.document @@ topic.query
                  ORDER BY points DESC LIMIT 100
                ), popular AS (
                  (SELECT video_id FROM trending ORDER BY score DESC LIMIT 50)
                  UNION
                  (SELECT id FROM videos WHERE status = 'READY' AND visibility = 'PUBLIC'
                   ORDER BY published_at DESC, id DESC LIMIT 50)
                ), candidates AS (
                  SELECT video_id FROM together UNION SELECT video_id FROM alike UNION SELECT video_id FROM popular
                )
                """ + "SELECT" + VideoCards.COLUMNS + """
                FROM candidates c
                JOIN videos v ON v.id = c.video_id
                JOIN channels ch ON ch.id = v.channel_id
                LEFT JOIN together ON together.video_id = v.id
                LEFT JOIN alike ON alike.video_id = v.id
                WHERE v.id <> :video AND v.status = 'READY' AND v.visibility = 'PUBLIC'
                  AND NOT EXISTS (SELECT 1 FROM watch_history seen
                                  WHERE seen.video_id = v.id AND seen.user_id = CAST(:viewer AS uuid))
                ORDER BY 0.5 * COALESCE(together.points::float8 / max(together.points) OVER (), 0)
                       + 0.3 * COALESCE(alike.points::float8 / max(alike.points) OVER (), 0)
                       + 0.2 * COALESCE(ln(1 + v.view_count)::float8
                                        / NULLIF(max(ln(1 + v.view_count)) OVER (), 0), 0) DESC,
                         v.published_at DESC, v.id
                LIMIT :limit
                """)
                .param("video", videoId).param("viewer", viewerId, Types.OTHER).param("limit", LIST_SIZE)
                .query(VideoCards::map).list();
    }
}
