package com.hetanshi.streamtube.api.playlist;

import com.hetanshi.streamtube.api.playlist.PlaylistDtos.AddVideoRequest;
import com.hetanshi.streamtube.api.playlist.PlaylistDtos.EditPlaylistRequest;
import com.hetanshi.streamtube.api.playlist.PlaylistDtos.NewPlaylistRequest;
import com.hetanshi.streamtube.api.playlist.PlaylistDtos.PlaylistList;
import com.hetanshi.streamtube.api.playlist.PlaylistDtos.PlaylistResponse;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/playlists")
public class PlaylistController {

    private final PlaylistService playlists;

    public PlaylistController(PlaylistService playlists) {
        this.playlists = playlists;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public PlaylistResponse create(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody NewPlaylistRequest request) {
        return playlists.create(userId(jwt), request.title(), request.visibility());
    }

    @GetMapping
    public PlaylistList own(@AuthenticationPrincipal Jwt jwt, @RequestParam(required = false) UUID videoId) {
        return new PlaylistList(playlists.own(userId(jwt), videoId));
    }

    /** Works without signing in, so there may be no token. */
    @GetMapping("/{id}")
    public PlaylistResponse read(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return playlists.read(jwt == null ? null : userId(jwt), id);
    }

    @PatchMapping("/{id}")
    public PlaylistResponse edit(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                                 @Valid @RequestBody EditPlaylistRequest request) {
        return playlists.edit(userId(jwt), id, request.title(), request.visibility());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        playlists.delete(userId(jwt), id);
    }

    @PostMapping("/{id}/items")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void add(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                    @Valid @RequestBody AddVideoRequest request) {
        playlists.add(userId(jwt), id, request.videoId());
    }

    @DeleteMapping("/{id}/items/{videoId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remove(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @PathVariable UUID videoId) {
        playlists.remove(userId(jwt), id, videoId);
    }

    private static UUID userId(Jwt jwt) {
        return UUID.fromString(jwt.getSubject());
    }
}
