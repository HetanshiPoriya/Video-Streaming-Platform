package com.hetanshi.streamtube.api.engagement;

import com.hetanshi.streamtube.api.common.ApiException;
import com.hetanshi.streamtube.api.common.PageCursor;
import com.hetanshi.streamtube.api.engagement.CommentDtos.CommentLikeResponse;
import com.hetanshi.streamtube.api.engagement.CommentDtos.CommentPage;
import com.hetanshi.streamtube.api.engagement.CommentDtos.CommentResponse;
import com.hetanshi.streamtube.api.engagement.CommentDtos.CommentSort;
import com.hetanshi.streamtube.api.video.VideoService;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Comments with one level of replies. */
@Service
public class CommentService {

    private static final int PAGE_SIZE = 20;
    private static final int MAX_PER_MINUTE = 5;

    private static final String SELECT = """
            SELECT c.*, ch.handle, ch.name, c.user_id = CAST(:viewer AS uuid) AS mine,
                   EXISTS (SELECT 1 FROM comment_likes l
                           WHERE l.comment_id = c.id AND l.user_id = CAST(:viewer AS uuid)) AS liked
            FROM comments c JOIN channels ch ON ch.owner_id = c.user_id
            """;
    private static final String TOP_LEVEL = SELECT + """
            WHERE c.video_id = :video AND c.parent_id IS NULL AND (NOT c.deleted OR c.reply_count > 0)
            """;

    /** The parts of a comment that decide what may be done with it. */
    private record Comment(UUID id, UUID videoId, UUID authorId, UUID parentId) {
    }

    private final JdbcClient jdbc;
    private final VideoService videos;

    public CommentService(JdbcClient jdbc, VideoService videos) {
        this.jdbc = jdbc;
        this.videos = videos;
    }

    @Transactional(readOnly = true)
    public CommentPage ofVideo(UUID viewerId, UUID videoId, CommentSort sort, String cursor) {
        videos.requireWatchable(viewerId, videoId);
        PageCursor after = PageCursor.descending(cursor);
        if (sort == CommentSort.TOP) {
            return page(select(TOP_LEVEL + """
                    AND (c.like_count, c.created_at, c.id) < (:rank, :at, :id)
                    ORDER BY c.like_count DESC, c.created_at DESC, c.id DESC LIMIT :limit
                    """, viewerId, after).param("video", videoId).param("rank", after.rank()));
        }
        return page(select(TOP_LEVEL + """
                AND (c.created_at, c.id) < (:at, :id)
                ORDER BY c.created_at DESC, c.id DESC LIMIT :limit
                """, viewerId, after).param("video", videoId));
    }

    /** Oldest first, so a conversation reads from top to bottom. */
    @Transactional(readOnly = true)
    public CommentPage replies(UUID viewerId, UUID commentId, String cursor) {
        videos.requireWatchable(viewerId, find(commentId, true).videoId());
        return page(select(SELECT + """
                WHERE c.parent_id = :parent AND NOT c.deleted AND (c.created_at, c.id) > (:at, :id)
                ORDER BY c.created_at, c.id LIMIT :limit
                """, viewerId, PageCursor.ascending(cursor)).param("parent", commentId));
    }

    @Transactional
    public CommentResponse add(UUID userId, UUID videoId, String body, UUID parentId) {
        videos.requireWatchable(userId, videoId);
        if (parentId != null) {
            Comment parent = find(parentId, false);
            if (!parent.videoId().equals(videoId)) {
                throw notFound();
            }
            if (parent.parentId() != null) {
                throw ApiException.badRequest("NESTED_REPLY", "Replies cannot be answered; answer the comment instead");
            }
        }
        limitRate(userId);

        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO comments (id, video_id, user_id, parent_id, body)
                VALUES (:id, :video, :user, :parent, :body)
                """)
                .param("id", id).param("video", videoId).param("user", userId)
                .param("parent", parentId, Types.OTHER).param("body", body.trim()).update();
        changeCounts(videoId, parentId, 1);
        return read(userId, id);
    }

    @Transactional
    public CommentResponse edit(UUID userId, UUID commentId, String body) {
        Comment comment = find(commentId, false);
        videos.requireWatchable(userId, comment.videoId());
        if (!comment.authorId().equals(userId)) {
            throw ApiException.forbidden("NOT_THE_AUTHOR", "You can only edit your own comments");
        }
        int edited = jdbc.sql("UPDATE comments SET body = ?, updated_at = now() WHERE id = ? AND NOT deleted")
                .params(body.trim(), commentId).update();
        if (edited == 0) {
            throw notFound(); // deleted in the meantime
        }
        return read(userId, commentId);
    }

    /** Allowed for the author and for the owner of the video. The text is erased, not just hidden. */
    @Transactional
    public void delete(UUID userId, UUID commentId) {
        Comment comment = find(commentId, false);
        if (!comment.authorId().equals(userId) && !videos.ownerOf(comment.videoId()).equals(userId)) {
            throw ApiException.forbidden("NOT_ALLOWED", "You can only delete your own comments");
        }
        int deleted = jdbc.sql("""
                UPDATE comments SET deleted = true, body = '', updated_at = now() WHERE id = ? AND NOT deleted
                """).param(commentId).update();
        if (deleted == 1) {
            changeCounts(comment.videoId(), comment.parentId(), -1);
        }
    }

    @Transactional
    public CommentLikeResponse like(UUID userId, UUID commentId, boolean liked) {
        videos.requireWatchable(userId, find(commentId, false).videoId());
        int change = liked
                ? jdbc.sql("INSERT INTO comment_likes (comment_id, user_id) VALUES (?, ?) ON CONFLICT DO NOTHING")
                        .params(commentId, userId).update()
                : -jdbc.sql("DELETE FROM comment_likes WHERE comment_id = ? AND user_id = ?")
                        .params(commentId, userId).update();
        long count = jdbc.sql("UPDATE comments SET like_count = like_count + ? WHERE id = ? RETURNING like_count")
                .params(change, commentId).query(Long.class).single();
        return new CommentLikeResponse(liked, count);
    }

    /** Locking the user's row makes parallel requests of one user take turns, so none slips past the limit. */
    private void limitRate(UUID userId) {
        jdbc.sql("SELECT 1 FROM users WHERE id = ? FOR NO KEY UPDATE").param(userId).query(Integer.class).single();
        int recent = jdbc.sql("""
                SELECT count(*) FROM comments WHERE user_id = ? AND created_at > now() - INTERVAL '1 minute'
                """).param(userId).query(Integer.class).single();
        if (recent >= MAX_PER_MINUTE) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_COMMENTS",
                    "You are commenting too fast, please wait a minute");
        }
    }

    /** The video's count includes replies. */
    private void changeCounts(UUID videoId, UUID parentId, int change) {
        if (parentId != null) {
            jdbc.sql("UPDATE comments SET reply_count = reply_count + ? WHERE id = ?").params(change, parentId).update();
        }
        jdbc.sql("UPDATE videos SET comment_count = comment_count + ? WHERE id = ?").params(change, videoId).update();
    }

    private Comment find(UUID id, boolean evenIfDeleted) {
        return jdbc.sql("SELECT id, video_id, user_id, parent_id FROM comments WHERE id = ? AND (NOT deleted OR ?)")
                .params(id, evenIfDeleted)
                .query((row, n) -> new Comment(row.getObject(1, UUID.class), row.getObject(2, UUID.class),
                        row.getObject(3, UUID.class), row.getObject(4, UUID.class)))
                .optional().orElseThrow(CommentService::notFound);
    }

    private CommentResponse read(UUID viewerId, UUID id) {
        return jdbc.sql(SELECT + "WHERE c.id = :id").param("viewer", viewerId).param("id", id)
                .query(CommentService::map).single();
    }

    private JdbcClient.StatementSpec select(String sql, UUID viewerId, PageCursor after) {
        return jdbc.sql(sql)
                .param("viewer", viewerId, Types.OTHER)
                .param("at", after.createdAt().atOffset(ZoneOffset.UTC))
                .param("id", after.id())
                .param("limit", PAGE_SIZE + 1);
    }

    private static CommentPage page(JdbcClient.StatementSpec query) {
        List<CommentResponse> found = query.query(CommentService::map).list();
        if (found.size() <= PAGE_SIZE) {
            return new CommentPage(found, null);
        }
        CommentResponse last = found.get(PAGE_SIZE - 1);
        return new CommentPage(found.subList(0, PAGE_SIZE),
                new PageCursor(last.likeCount(), last.createdAt(), last.id()).toString());
    }

    private static CommentResponse map(ResultSet row, int number) throws SQLException {
        boolean deleted = row.getBoolean("deleted");
        return new CommentResponse(row.getObject("id", UUID.class), row.getObject("parent_id", UUID.class),
                deleted ? null : row.getString("body"),
                deleted ? null : "@" + row.getString("handle"), deleted ? null : row.getString("name"),
                !deleted && row.getBoolean("mine"), row.getLong("like_count"), row.getBoolean("liked"),
                row.getInt("reply_count"), deleted, time(row, "created_at"), deleted ? null : time(row, "updated_at"));
    }

    private static Instant time(ResultSet row, String column) throws SQLException {
        OffsetDateTime value = row.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static ApiException notFound() {
        return ApiException.notFound("COMMENT_NOT_FOUND", "Comment not found");
    }
}
