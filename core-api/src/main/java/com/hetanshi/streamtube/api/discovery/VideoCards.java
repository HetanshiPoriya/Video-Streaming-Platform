package com.hetanshi.streamtube.api.discovery;

import com.hetanshi.streamtube.api.discovery.DiscoveryDtos.VideoCard;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.UUID;

/** The part that all video lists have in common. */
public final class VideoCards {

    public static final String COLUMNS =
            " v.id, v.title, ch.handle, ch.name, v.duration_sec, v.view_count, v.published_at ";

    private VideoCards() {
    }

    public static VideoCard map(ResultSet row, int number) throws SQLException {
        UUID id = row.getObject("id", UUID.class);
        OffsetDateTime published = row.getObject("published_at", OffsetDateTime.class);
        return new VideoCard(id, row.getString("title"), "@" + row.getString("handle"), row.getString("name"),
                row.getBigDecimal("duration_sec"), "/thumbs/" + id + ".jpg", row.getLong("view_count"),
                published == null ? null : published.toInstant()); // unlisted videos in the history have no date
    }
}
