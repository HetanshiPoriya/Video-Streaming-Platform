package com.hetanshi.streamtube.api.video;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public final class VideoDtos {

    private VideoDtos() {
    }

    /**
     * @param mine        whether the viewer owns the video
     * @param playbackUrl null while the video cannot be played
     * @param resumeAt    seconds where this viewer stopped, or null to start from the beginning
     */
    public record VideoResponse(
            UUID id, String title, String description, Category category, Set<String> tags,
            Visibility visibility, VideoStatus status, ChannelSummary channel, boolean mine,
            BigDecimal durationSec, List<String> renditions, String playbackUrl, String thumbnailUrl,
            Instant createdAt, Instant publishedAt, Integer resumeAt,
            long viewCount, long likeCount, long dislikeCount, long commentCount, String myReaction) {
    }

    public record ChannelSummary(String handle, String name, long subscriberCount, boolean subscribed) {
    }

    /** Fields that are missing stay as they are. */
    public record UpdateVideoRequest(
            @Size(max = 200) @Pattern(regexp = "(?s).*\\S.*", message = "must not be blank") String title,
            @Size(max = 5000) String description,
            Category category,
            Visibility visibility,
            @Size(max = 15) Set<@NotBlank @Size(max = 50) String> tags) {
    }

    public record WatchPositionRequest(@NotNull @PositiveOrZero Integer positionSec) {
    }

    public record StudioVideo(
            UUID id, String title, Visibility visibility, VideoStatus status, int progress, String failureReason,
            BigDecimal durationSec, String thumbnailUrl, Instant createdAt) {
    }

    /** @param nextCursor pass it back to get the next page; null on the last page */
    public record StudioPage(List<StudioVideo> videos, String nextCursor) {
    }
}
