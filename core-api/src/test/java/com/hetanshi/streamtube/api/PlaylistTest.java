package com.hetanshi.streamtube.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

class PlaylistTest extends IntegrationTest {

    private Account owner;

    @BeforeEach
    void setUp() throws Exception {
        owner = register();
    }

    @Test
    void keepsVideosInTheOrderTheyWereAdded() throws Exception {
        String list = create("PUBLIC");
        List<UUID> videos = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            videos.add(video(owner, i == 0 ? "UNLISTED" : "PUBLIC", "READY"));
            add(owner, list, videos.getLast()).andExpect(status().isNoContent());
        }
        add(owner, list, videos.getFirst()).andExpect(status().isNoContent()); // changes nothing
        mvc.perform(as(owner, delete("/api/playlists/{id}/items/{video}", list, videos.remove(1))))
                .andExpect(status().isNoContent());

        assertThat(videosOf(list)).isEqualTo(videos);
        mvc.perform(as(owner, get("/api/playlists").param("videoId", videos.getFirst().toString())))
                .andExpect(jsonPath("$.playlists[0].videoCount").value(3))
                .andExpect(jsonPath("$.playlists[0].containsVideo").value(true));
        mvc.perform(as(owner, get("/api/playlists")))
                .andExpect(jsonPath("$.playlists[0].containsVideo").value(false));
    }

    @Test
    void videosAddedAtTheSameTimeAllGetAPlace() throws Exception {
        String list = create("PUBLIC");
        List<CompletableFuture<Void>> requests = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            UUID id = video(owner, "PUBLIC", "READY");
            requests.add(CompletableFuture.runAsync(() -> {
                try {
                    add(owner, list, id).andExpect(status().isNoContent());
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }));
        }
        requests.forEach(CompletableFuture::join);
        assertThat(jdbc.sql("SELECT position FROM playlist_items WHERE playlist_id = ?::uuid ORDER BY 1").param(list)
                .query(Integer.class).list()).containsExactly(1, 2, 3, 4, 5, 6, 7, 8, 9, 10);
    }

    @Test
    void privatePlaylistsLookMissingToOthers() throws Exception {
        String list = create(null);
        mvc.perform(as(owner, get("/api/playlists/{id}", list))).andExpect(jsonPath("$.visibility").value("PRIVATE"))
                .andExpect(jsonPath("$.mine").value(true));
        mvc.perform(get("/api/playlists/{id}", list)).andExpect(status().isNotFound());
        mvc.perform(as(register(), get("/api/playlists/{id}", list))).andExpect(status().isNotFound());

        send(as(owner, patch("/api/playlists/{id}", list)), "{\"visibility\":\"UNLISTED\"}")
                .andExpect(jsonPath("$.title").value("My list"));
        mvc.perform(get("/api/playlists/{id}", list)).andExpect(status().isOk())
                .andExpect(jsonPath("$.mine").value(false))
                .andExpect(jsonPath("$.ownerHandle").value("@" + owner.handle()));
    }

    @Test
    void onlyTheOwnerChangesAPlaylist() throws Exception {
        String list = create("PUBLIC");
        UUID id = video(owner, "PUBLIC", "READY");
        Account other = register();

        add(other, list, id).andExpect(status().isNotFound());
        send(as(other, patch("/api/playlists/{id}", list)), "{\"title\":\"Mine\"}").andExpect(status().isNotFound());
        mvc.perform(as(other, delete("/api/playlists/{id}/items/{video}", list, id))).andExpect(status().isNotFound());
        mvc.perform(as(other, delete("/api/playlists/{id}", list))).andExpect(status().isNotFound());
        mvc.perform(delete("/api/playlists/{id}", list)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/playlists")).andExpect(status().isUnauthorized());

        mvc.perform(as(owner, delete("/api/playlists/{id}", list))).andExpect(status().isNoContent());
        mvc.perform(get("/api/playlists/{id}", list)).andExpect(status().isNotFound());
    }

    @Test
    void hiddenVideosAreNotShown() throws Exception {
        String list = create("PUBLIC");
        add(owner, list, video(owner, "PRIVATE", "READY")).andExpect(status().isNotFound());
        UUID id = video(owner, "PUBLIC", "READY");
        add(owner, list, id);
        jdbc.sql("UPDATE videos SET visibility = 'PRIVATE' WHERE id = ?").param(id).update();
        assertThat(videosOf(list)).isEmpty();
        mvc.perform(as(owner, get("/api/playlists"))).andExpect(jsonPath("$.playlists[0].videoCount").value(0));
    }

    @Test
    void sizesAreLimited() throws Exception {
        String list = create("PUBLIC");
        jdbc.sql("""
                WITH added AS (
                  INSERT INTO videos (id, channel_id, title, visibility, status)
                  SELECT gen_random_uuid(), c.id, 'x', 'PRIVATE', 'READY' FROM channels c, generate_series(1, 200)
                  WHERE c.handle = ? RETURNING id)
                INSERT INTO playlist_items (playlist_id, video_id, position) SELECT ?::uuid, id, 1 FROM added
                """).params(owner.handle(), list).update();
        add(owner, list, video(owner, "PUBLIC", "READY")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PLAYLIST_FULL"));

        jdbc.sql("""
                INSERT INTO playlists (id, owner_id, title)
                SELECT gen_random_uuid(), owner_id, 'x' FROM channels, generate_series(1, 99) WHERE handle = ?
                """).param(owner.handle()).update();
        createWith("{\"title\":\"One more\"}").andExpect(status().isConflict());
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"title\":\"  \"}", "{\"title\":\"x\",\"visibility\":\"SECRET\"}"})
    void refusesBadPlaylists(String body) throws Exception {
        createWith(body).andExpect(status().isBadRequest());
    }

    private String create(String visibility) throws Exception {
        return read(createWith("{\"title\":\" My list \",\"visibility\":"
                + (visibility == null ? "null" : "\"" + visibility + "\"") + "}").andExpect(status().isCreated()))
                .get("id").asString();
    }

    private ResultActions createWith(String body) throws Exception {
        return send(as(owner, MockMvcRequestBuilders.post("/api/playlists")), body);
    }

    private ResultActions add(Account account, String list, UUID video) throws Exception {
        return send(as(account, MockMvcRequestBuilders.post("/api/playlists/{id}/items", list)),
                "{\"videoId\":\"" + video + "\"}");
    }

    private List<UUID> videosOf(String list) throws Exception {
        List<UUID> found = new ArrayList<>();
        read(mvc.perform(get("/api/playlists/{id}", list))).get("videos")
                .forEach(video -> found.add(UUID.fromString(video.get("id").asString())));
        return found;
    }
}
