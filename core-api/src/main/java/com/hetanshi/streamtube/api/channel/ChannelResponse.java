package com.hetanshi.streamtube.api.channel;

import java.time.Instant;
import java.util.UUID;

public record ChannelResponse(
        UUID id, String handle, String name, String description, long subscriberCount, Instant createdAt) {

    static ChannelResponse from(Channel channel) {
        return new ChannelResponse(channel.getId(), "@" + channel.getHandle(), channel.getName(),
                channel.getDescription(), channel.getSubscriberCount(), channel.getCreatedAt());
    }
}
