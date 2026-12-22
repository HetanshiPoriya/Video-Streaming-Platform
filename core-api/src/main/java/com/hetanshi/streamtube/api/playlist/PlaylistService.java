package com.hetanshi.streamtube.api.playlist;

import com.hetanshi.streamtube.api.common.ApiException;
import com.hetanshi.streamtube.api.discovery.DiscoveryDtos.VideoCard;
import com.hetanshi.streamtube.api.discovery.VideoCards;
import com.hetanshi.streamtube.api.playlist.PlaylistDtos.PlaylistResponse;
import com.hetanshi.streamtube.api.playlist.PlaylistDtos.PlaylistSummary;
import com.hetanshi.streamtube.api.video.VideoService;
import com.hetanshi.streamtube.api.video.Visibility;
import java.sql.Types;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Playlists with public and unlisted videos. A video that becomes private is hidden until it is shown again. */
@Service
public class PlaylistService {

    private static final int MAX_PLAYLISTS = 100;
    private static final int MAX_VIDEOS = 200;

    private record Playlist(UUID id, UUID ownerId, String title, Visibility visibility, String handle, String name) {
    }

    private final JdbcClient jdbc;
    private final VideoService videos;

    public PlaylistService(JdbcClient jdbc, VideoService videos) {
        this.jdbc = jdbc;
        this.videos = videos;
    }

    @Transactional
    public PlaylistResponse create(UUID userId, String title, Visibility visibility) {
        // Parallel requests of one user take turns, so none slips past the limit.
        jdbc.sql("SELECT 1 FROM users WHERE id = ? FOR NO KEY UPDATE").param(userId).query(Integer.class).single();
        int existing = jdbc.sql("SELECT count(*) FROM playlists WHERE owner_id = ?")
                .param(userId).query(Integer.class).single();
        if (existing >= MAX_PLAYLISTS) {
            throw ApiException.conflict("TOO_MANY_PLAYLISTS", "You can have up to " + MAX_PLAYLISTS + " playlists");
        }
        UUID id = UUID.randomUUID();
        Visibility chosen = visibility == null ? Visibility.PRIVATE : visibility;
        jdbc.sql("INSERT INTO playlists (id, owner_id, title, visibility) VALUES (?, ?, ?, ?)")
                .params(id, userId, title.trim(), chosen.name()).update();
        return read(userId, id);
    }

    /** @param videoId tells for each playlist whether it contains this video; may be null */
    @Transactional(readOnly = true)
    public List<PlaylistSummary> own(UUID userId, UUID videoId) {
        return jdbc.sql("""
                SELECT p.id, p.title, p.visibility, count(v.id) AS video_count,
                       EXISTS (SELECT 1 FROM playlist_items i WHERE i.playlist_id = p.id
                               AND i.video_id = CAST(:video AS uuid)) AS contains_video
                FROM playlists p
                LEFT JOIN playlist_items i ON i.playlist_id = p.id
                LEFT JOIN videos v ON v.id = i.video_id AND v.status = 'READY' AND v.visibility <> 'PRIVATE'
                WHERE p.owner_id = :user GROUP BY p.id ORDER BY p.created_at DESC, p.id
                """).param("user", userId).param("video", videoId, Types.OTHER).query(PlaylistSummary.class).list();
    }

    /** @param viewerId null for a guest */
    @Transactional(readOnly = true)
    public PlaylistResponse read(UUID viewerId, UUID id) {
        Playlist playlist = find(id);
        boolean mine = playlist.ownerId().equals(viewerId);
        if (!mine && playlist.visibility() == Visibility.PRIVATE) {
            throw notFound(); // do not reveal that it exists
        }
        List<VideoCard> cards = jdbc.sql("SELECT" + VideoCards.COLUMNS + """
                FROM playlist_items i JOIN videos v ON v.id = i.video_id JOIN channels ch ON ch.id = v.channel_id
                WHERE i.playlist_id = ? AND v.status = 'READY' AND v.visibility <> 'PRIVATE' ORDER BY i.position
                """).param(id).query(VideoCards::map).list();
        return new PlaylistResponse(id, playlist.title(), playlist.visibility(), "@" + playlist.handle(),
                playlist.name(), mine, cards);
    }

    @Transactional
    public PlaylistResponse edit(UUID userId, UUID id, String title, Visibility visibility) {
        lockOwn(userId, id);
        jdbc.sql("UPDATE playlists SET title = COALESCE(:title, title), visibility = COALESCE(:visibility, visibility)"
                        + " WHERE id = :id")
                .param("title", title == null ? null : title.trim(), Types.VARCHAR)
                .param("visibility", visibility == null ? null : visibility.name(), Types.VARCHAR)
                .param("id", id).update();
        return read(userId, id);
    }

    @Transactional
    public void delete(UUID userId, UUID id) {
        lockOwn(userId, id);
        jdbc.sql("DELETE FROM playlists WHERE id = ?").param(id).update();
    }

    /** Adds the video at the end. Adding it again changes nothing. */
    @Transactional
    public void add(UUID userId, UUID id, UUID videoId) {
        lockOwn(userId, id);
        videos.requireStreamable(videoId);
        boolean full = jdbc.sql("SELECT count(*) >= ? FROM playlist_items WHERE playlist_id = ? AND video_id <> ?")
                .params(MAX_VIDEOS, id, videoId).query(Boolean.class).single();
        if (full) {
            throw ApiException.conflict("PLAYLIST_FULL", "A playlist can have up to " + MAX_VIDEOS + " videos");
        }
        jdbc.sql("""
                INSERT INTO playlist_items (playlist_id, video_id, position)
                SELECT :id, :video, COALESCE(max(position), 0) + 1 FROM playlist_items WHERE playlist_id = :id
                ON CONFLICT DO NOTHING
                """).param("id", id).param("video", videoId).update();
    }

    @Transactional
    public void remove(UUID userId, UUID id, UUID videoId) {
        lockOwn(userId, id);
        jdbc.sql("DELETE FROM playlist_items WHERE playlist_id = ? AND video_id = ?").params(id, videoId).update();
    }

    /** Changes to one playlist take turns, so two videos never get the same position. */
    private void lockOwn(UUID userId, UUID id) {
        jdbc.sql("SELECT 1 FROM playlists WHERE id = ? AND owner_id = ? FOR UPDATE").params(id, userId)
                .query(Integer.class).optional().orElseThrow(PlaylistService::notFound);
    }

    private Playlist find(UUID id) {
        return jdbc.sql("""
                SELECT p.id, p.owner_id, p.title, p.visibility, ch.handle, ch.name
                FROM playlists p JOIN channels ch ON ch.owner_id = p.owner_id WHERE p.id = ?
                """).param(id).query(Playlist.class).optional().orElseThrow(PlaylistService::notFound);
    }

    private static ApiException notFound() {
        return ApiException.notFound("PLAYLIST_NOT_FOUND", "Playlist not found");
    }
}
