package com.hetanshi.streamtube.api.discovery;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class DiscoveryDtos {

    private DiscoveryDtos() {
    }

    /** What a list shows about a video. */
    public record VideoCard(
            UUID id, String title, String channelHandle, String channelName, BigDecimal durationSec,
            String thumbnailUrl, long viewCount, Instant publishedAt) {
    }

    public record VideoList(List<VideoCard> videos) {
    }

    /** @param nextCursor pass it back to get the next page; null on the last page */
    public record FeedPage(List<VideoCard> videos, String nextCursor) {
    }

    /**
     * @param similar true when nothing contains the words, so these are videos with a similar spelling
     * @param hasMore whether another page follows
     */
    public record SearchPage(List<VideoCard> videos, boolean similar, boolean hasMore) {
    }

    public record Suggestions(List<String> suggestions) {
    }

    public record HistoryItem(VideoCard video, int positionSec, Instant watchedAt) {
    }

    /** @param nextCursor pass it back to get the next page; null on the last page */
    public record HistoryPage(List<HistoryItem> items, String nextCursor) {
    }
}
