package com.hetanshi.streamtube.api.engagement;

import com.hetanshi.streamtube.api.common.Signer;
import com.hetanshi.streamtube.api.video.VideoService;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Counts a viewer at most once per video every 30 minutes. */
@Service
public class ViewService {

    private final JdbcClient jdbc;
    private final VideoService videos;
    private final Signer signer;
    private final Counter countedViews;
    private final Counter ignoredViews;

    public ViewService(JdbcClient jdbc, VideoService videos, Signer signer, MeterRegistry meters) {
        this.jdbc = jdbc;
        this.videos = videos;
        this.signer = signer;
        this.countedViews = meters.counter("streamtube.views", "result", "counted");
        this.ignoredViews = meters.counter("streamtube.views", "result", "ignored");
    }

    /** @param viewerId null for a guest, who is recognised by address and browser instead */
    @Transactional
    public void count(UUID viewerId, String address, String userAgent, UUID videoId) {
        videos.requireWatchable(viewerId, videoId);
        // Addresses are personal data, so only a signature that cannot be reversed is stored.
        String viewer = viewerId != null ? "user:" + viewerId
                : "guest:" + signer.sign("guest", address + '\n' + userAgent);
        // One statement decides, so parallel requests of the same viewer cannot both be counted.
        int counted = jdbc.sql("""
                INSERT INTO video_viewers AS v (video_id, viewer_key) VALUES (?, ?)
                ON CONFLICT (video_id, viewer_key) DO UPDATE SET last_counted = now()
                WHERE v.last_counted < now() - INTERVAL '30 minutes'
                """).params(videoId, viewer).update();
        if (counted == 1) {
            jdbc.sql("INSERT INTO pending_views (video_id) VALUES (?)").param(videoId).update();
            countedViews.increment();
        } else {
            ignoredViews.increment();
        }
    }

    /**
     * Adds the waiting views to the videos and to the current hour, for the trending list.
     * If this fails, nothing is removed and the next run tries again.
     */
    @Scheduled(fixedDelayString = "${streamtube.views.flush-interval}")
    @Transactional
    public void flush() {
        boolean alone = jdbc.sql("SELECT pg_try_advisory_xact_lock(hashtext('views.flush'))")
                .query(Boolean.class).single();
        if (!alone) {
            return; // another instance is doing it
        }
        jdbc.sql("""
                WITH taken AS (DELETE FROM pending_views RETURNING video_id),
                     counts AS (SELECT video_id, count(*) AS views FROM taken GROUP BY video_id),
                     added AS (UPDATE videos SET view_count = view_count + counts.views
                               FROM counts WHERE videos.id = counts.video_id)
                INSERT INTO hourly_views (video_id, hour, views)
                SELECT video_id, date_trunc('hour', now()), views FROM counts
                ON CONFLICT (video_id, hour) DO UPDATE SET views = hourly_views.views + EXCLUDED.views
                """).update();
    }
}
