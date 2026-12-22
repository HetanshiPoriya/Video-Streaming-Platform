package com.hetanshi.streamtube.api.discovery;

import com.hetanshi.streamtube.api.common.PageCursor;
import com.hetanshi.streamtube.api.discovery.DiscoveryDtos.FeedPage;
import com.hetanshi.streamtube.api.discovery.DiscoveryDtos.VideoCard;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** New videos of the channels someone follows. Collected when the feed is opened, not when a video is published. */
@Service
public class FeedService {

    private static final int PAGE_SIZE = 20;

    private final JdbcClient jdbc;

    public FeedService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public FeedPage of(UUID userId, String cursor) {
        PageCursor after = PageCursor.descending(cursor);
        List<VideoCard> found = jdbc.sql("SELECT" + VideoCards.COLUMNS + """
                FROM subscriptions s
                JOIN videos v ON v.channel_id = s.channel_id
                JOIN channels ch ON ch.id = v.channel_id
                WHERE s.subscriber_id = ? AND v.status = 'READY' AND v.visibility = 'PUBLIC'
                  AND (v.published_at, v.id) < (?, ?)
                ORDER BY v.published_at DESC, v.id DESC LIMIT ?
                """)
                .params(userId, after.createdAt().atOffset(ZoneOffset.UTC), after.id(), PAGE_SIZE + 1)
                .query(VideoCards::map).list();
        if (found.size() <= PAGE_SIZE) {
            return new FeedPage(found, null);
        }
        VideoCard last = found.get(PAGE_SIZE - 1);
        return new FeedPage(found.subList(0, PAGE_SIZE), new PageCursor(0, last.publishedAt(), last.id()).toString());
    }
}
