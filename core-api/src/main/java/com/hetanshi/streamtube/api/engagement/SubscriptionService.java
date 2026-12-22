package com.hetanshi.streamtube.api.engagement;

import com.hetanshi.streamtube.api.channel.ChannelResponse;
import com.hetanshi.streamtube.api.channel.ChannelService;
import com.hetanshi.streamtube.api.common.ApiException;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Subscribing twice, or unsubscribing twice, has the same result as doing it once. */
@Service
public class SubscriptionService {

    public record SubscriptionResponse(boolean subscribed, long subscriberCount) {
    }

    private final JdbcClient jdbc;
    private final ChannelService channels;

    public SubscriptionService(JdbcClient jdbc, ChannelService channels) {
        this.jdbc = jdbc;
        this.channels = channels;
    }

    @Transactional
    public SubscriptionResponse subscribe(UUID userId, String handle) {
        ChannelResponse channel = channels.getByHandle(handle);
        if (channels.ownerOf(channel.id()).equals(userId)) {
            throw ApiException.badRequest("OWN_CHANNEL", "You cannot subscribe to your own channel");
        }
        int added = jdbc.sql("""
                INSERT INTO subscriptions (subscriber_id, channel_id) VALUES (?, ?) ON CONFLICT DO NOTHING
                """).params(userId, channel.id()).update();
        return new SubscriptionResponse(true, addToCount(channel.id(), added));
    }

    @Transactional
    public SubscriptionResponse unsubscribe(UUID userId, String handle) {
        UUID channelId = channels.getByHandle(handle).id();
        int removed = jdbc.sql("DELETE FROM subscriptions WHERE subscriber_id = ? AND channel_id = ?")
                .params(userId, channelId).update();
        return new SubscriptionResponse(false, addToCount(channelId, -removed));
    }

    private long addToCount(UUID channelId, int change) {
        return jdbc.sql("""
                UPDATE channels SET subscriber_count = subscriber_count + ? WHERE id = ? RETURNING subscriber_count
                """).params(change, channelId).query(Long.class).single();
    }
}
