package com.hetanshi.streamtube.api.notification;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class NotificationDtos {

    private NotificationDtos() {
    }

    /** "This channel has a new video." */
    public record NotificationResponse(
            UUID id, UUID videoId, String videoTitle, String thumbnailUrl, String channelHandle, String channelName,
            Instant createdAt, boolean read) {
    }

    /** @param nextCursor pass it back to get the next page; null on the last page */
    public record NotificationPage(List<NotificationResponse> notifications, String nextCursor) {
    }

    public record UnreadCount(long unread) {
    }
}
