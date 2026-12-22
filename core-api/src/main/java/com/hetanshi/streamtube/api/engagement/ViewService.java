package com.hetanshi.streamtube.api.engagement;

import com.hetanshi.streamtube.api.config.AuthProperties;
import com.hetanshi.streamtube.api.video.VideoService;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Counts a viewer at most once per video every 30 minutes. */
@Service
public class ViewService {

    private final JdbcClient jdbc;
    private final VideoService videos;
    private final SecretKeySpec guestKey;

    public ViewService(JdbcClient jdbc, VideoService videos, AuthProperties auth) {
        this.jdbc = jdbc;
        this.videos = videos;
        this.guestKey = new SecretKeySpec(auth.jwtSecret().getBytes(StandardCharsets.UTF_8), "HmacSHA256");
    }

    /** @param viewerId null for a guest, who is recognised by address and browser instead */
    @Transactional
    public void count(UUID viewerId, String address, String userAgent, UUID videoId) {
        videos.requireWatchable(viewerId, videoId);
        String viewer = viewerId != null ? "user:" + viewerId : "guest:" + hash(address + '\n' + userAgent);
        // One statement decides, so parallel requests of the same viewer cannot both be counted.
        int counted = jdbc.sql("""
                INSERT INTO video_viewers AS v (video_id, viewer_key) VALUES (?, ?)
                ON CONFLICT (video_id, viewer_key) DO UPDATE SET last_counted = now()
                WHERE v.last_counted < now() - INTERVAL '30 minutes'
                """).params(videoId, viewer).update();
        if (counted == 1) {
            jdbc.sql("INSERT INTO pending_views (video_id) VALUES (?)").param(videoId).update();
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

    /** Addresses are personal data, so only a hash that cannot be reversed without the key is stored. */
    private String hash(String value) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(guestKey);
            return HexFormat.of().formatHex(mac.doFinal(value.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
