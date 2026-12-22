package com.hetanshi.streamtube.api.discovery;

import com.hetanshi.streamtube.api.common.PageCursor;
import com.hetanshi.streamtube.api.discovery.DiscoveryDtos.HistoryItem;
import com.hetanshi.streamtube.api.discovery.DiscoveryDtos.HistoryPage;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Videos someone watched, last watched first. The player adds them when it saves the position. */
@Service
public class HistoryService {

    private static final int PAGE_SIZE = 20;

    private final JdbcClient jdbc;

    public HistoryService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Videos that were deleted or made private since are left out. */
    @Transactional(readOnly = true)
    public HistoryPage of(UUID userId, String cursor) {
        PageCursor after = PageCursor.descending(cursor);
        List<HistoryItem> found = jdbc.sql("SELECT h.last_position_sec, h.watched_at," + VideoCards.COLUMNS + """
                FROM watch_history h JOIN videos v ON v.id = h.video_id JOIN channels ch ON ch.id = v.channel_id
                WHERE h.user_id = ? AND v.status = 'READY' AND v.visibility <> 'PRIVATE'
                  AND (h.watched_at, h.video_id) < (?, ?)
                ORDER BY h.watched_at DESC, h.video_id DESC LIMIT ?
                """)
                .params(userId, after.createdAt().atOffset(ZoneOffset.UTC), after.id(), PAGE_SIZE + 1)
                .query((row, n) -> new HistoryItem(VideoCards.map(row, n), row.getInt("last_position_sec"),
                        row.getObject("watched_at", OffsetDateTime.class).toInstant())).list();
        if (found.size() <= PAGE_SIZE) {
            return new HistoryPage(found, null);
        }
        HistoryItem last = found.get(PAGE_SIZE - 1);
        return new HistoryPage(found.subList(0, PAGE_SIZE),
                new PageCursor(0, last.watchedAt(), last.video().id()).toString());
    }

    /** Also forgets where the viewer stopped. */
    @Transactional
    public void remove(UUID userId, UUID videoId) {
        jdbc.sql("DELETE FROM watch_history WHERE user_id = ? AND video_id = ?").params(userId, videoId).update();
    }
}
