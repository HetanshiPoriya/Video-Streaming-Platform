package com.hetanshi.streamtube.api.playlist;

import com.hetanshi.streamtube.api.discovery.DiscoveryDtos.VideoCard;
import com.hetanshi.streamtube.api.video.Visibility;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

public final class PlaylistDtos {

    private PlaylistDtos() {
    }

    /** @param visibility private if missing */
    public record NewPlaylistRequest(@NotBlank @Size(max = 150) String title, Visibility visibility) {
    }

    /** Fields that are missing stay as they are. */
    public record EditPlaylistRequest(
            @Size(max = 150) @Pattern(regexp = "(?s).*\\S.*", message = "must not be blank") String title,
            Visibility visibility) {
    }

    public record AddVideoRequest(@NotNull UUID videoId) {
    }

    /** @param containsVideo whether the video that was asked about is in it */
    public record PlaylistSummary(UUID id, String title, Visibility visibility, int videoCount, boolean containsVideo) {
    }

    public record PlaylistList(List<PlaylistSummary> playlists) {
    }

    /** @param mine whether the reader owns the playlist */
    public record PlaylistResponse(
            UUID id, String title, Visibility visibility, String ownerHandle, String ownerName, boolean mine,
            List<VideoCard> videos) {
    }
}
