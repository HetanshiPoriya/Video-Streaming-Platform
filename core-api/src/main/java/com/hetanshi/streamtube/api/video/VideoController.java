package com.hetanshi.streamtube.api.video;

import com.hetanshi.streamtube.api.video.VideoDtos.StudioPage;
import com.hetanshi.streamtube.api.video.VideoDtos.UpdateVideoRequest;
import com.hetanshi.streamtube.api.video.VideoDtos.VideoResponse;
import com.hetanshi.streamtube.api.video.VideoDtos.WatchPositionRequest;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class VideoController {

    private final VideoService videos;

    public VideoController(VideoService videos) {
        this.videos = videos;
    }

    /** Works without signing in, so there may be no token. */
    @GetMapping("/api/videos/{id}")
    public VideoResponse details(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return videos.details(jwt == null ? null : userId(jwt), id);
    }

    @PatchMapping("/api/videos/{id}")
    public VideoResponse update(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                                @Valid @RequestBody UpdateVideoRequest request) {
        return videos.update(userId(jwt), id, request);
    }

    @DeleteMapping("/api/videos/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        videos.delete(userId(jwt), id);
    }

    @PutMapping("/api/videos/{id}/progress")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void savePosition(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                             @Valid @RequestBody WatchPositionRequest request) {
        videos.savePosition(userId(jwt), id, request.positionSec());
    }

    @GetMapping("/api/studio/videos")
    public StudioPage studio(@AuthenticationPrincipal Jwt jwt, @RequestParam(required = false) String cursor) {
        return videos.studio(userId(jwt), cursor);
    }

    private static UUID userId(Jwt jwt) {
        return UUID.fromString(jwt.getSubject());
    }
}
