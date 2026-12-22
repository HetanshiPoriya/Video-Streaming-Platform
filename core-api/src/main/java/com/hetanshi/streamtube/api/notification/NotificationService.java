package com.hetanshi.streamtube.api.notification;

import com.hetanshi.streamtube.api.common.PageCursor;
import com.hetanshi.streamtube.api.notification.NotificationDtos.NotificationPage;
import com.hetanshi.streamtube.api.notification.NotificationDtos.NotificationResponse;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Notifications about videos that were deleted or hidden since are left out. */
@Service
public class NotificationService {

    private static final int PAGE_SIZE = 20;

    static final String SELECT = """
            SELECT n.id, n.user_id, n.created_at, n.read_at, v.id AS video_id, v.title, ch.handle, ch.name
            FROM notifications n JOIN videos v ON v.id = n.video_id JOIN channels ch ON ch.id = v.channel_id
            """;

    private final JdbcClient jdbc;

    public NotificationService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public NotificationPage of(UUID userId, String cursor) {
        PageCursor after = PageCursor.descending(cursor);
        List<NotificationResponse> found = jdbc.sql(SELECT + """
                WHERE n.user_id = ? AND v.status = 'READY' AND v.visibility = 'PUBLIC' AND (n.created_at, n.id) < (?, ?)
                ORDER BY n.created_at DESC, n.id DESC LIMIT ?
                """)
                .params(userId, after.createdAt().atOffset(ZoneOffset.UTC), after.id(), PAGE_SIZE + 1)
                .query(NotificationService::map).list();
        if (found.size() <= PAGE_SIZE) {
            return new NotificationPage(found, null);
        }
        NotificationResponse last = found.get(PAGE_SIZE - 1);
        return new NotificationPage(found.subList(0, PAGE_SIZE),
                new PageCursor(0, last.createdAt(), last.id()).toString());
    }

    @Transactional(readOnly = true)
    public long unread(UUID userId) {
        return jdbc.sql("""
                SELECT count(*) FROM notifications n JOIN videos v ON v.id = n.video_id
                WHERE n.user_id = ? AND n.read_at IS NULL AND v.status = 'READY' AND v.visibility = 'PUBLIC'
                """).param(userId).query(Long.class).single();
    }

    @Transactional
    public void markAllRead(UUID userId) {
        jdbc.sql("UPDATE notifications SET read_at = now() WHERE user_id = ? AND read_at IS NULL")
                .param(userId).update();
    }

    static NotificationResponse map(ResultSet row, int number) throws SQLException {
        UUID videoId = row.getObject("video_id", UUID.class);
        return new NotificationResponse(row.getObject("id", UUID.class), videoId, row.getString("title"),
                "/thumbs/" + videoId + ".jpg", "@" + row.getString("handle"), row.getString("name"),
                row.getObject("created_at", OffsetDateTime.class).toInstant(), row.getObject("read_at") != null);
    }
}
