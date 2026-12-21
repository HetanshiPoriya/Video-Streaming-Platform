package com.hetanshi.streamtube.api.channel;

import com.hetanshi.streamtube.api.common.ApiException;
import java.util.Locale;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ChannelService {

    private final ChannelRepository channels;

    public ChannelService(ChannelRepository channels) {
        this.channels = channels;
    }

    @Transactional
    public ChannelResponse create(UUID ownerId, String rawHandle, String name) {
        String handle = normalize(rawHandle);
        if (channels.existsByHandle(handle)) {
            throw ApiException.conflict("HANDLE_TAKEN", "This channel handle is already in use");
        }
        return ChannelResponse.from(channels.saveAndFlush(new Channel(ownerId, handle, name.trim())));
    }

    @Transactional(readOnly = true)
    public ChannelResponse getByHandle(String handle) {
        return channels.findByHandle(normalize(handle)).map(ChannelResponse::from).orElseThrow(this::notFound);
    }

    @Transactional(readOnly = true)
    public ChannelResponse getOwn(UUID ownerId) {
        return channels.findByOwnerId(ownerId).map(ChannelResponse::from).orElseThrow(this::notFound);
    }

    @Transactional(readOnly = true)
    public ChannelResponse getById(UUID channelId) {
        return channels.findById(channelId).map(ChannelResponse::from).orElseThrow(this::notFound);
    }

    @Transactional(readOnly = true)
    public UUID idOfOwner(UUID ownerId) {
        return channels.findByOwnerId(ownerId).map(Channel::getId).orElseThrow(this::notFound);
    }

    @Transactional(readOnly = true)
    public UUID ownerOf(UUID channelId) {
        return channels.findById(channelId).map(Channel::getOwnerId).orElseThrow(this::notFound);
    }

    @Transactional
    public ChannelResponse updateOwn(UUID ownerId, UpdateChannelRequest request) {
        Channel channel = channels.findByOwnerId(ownerId).orElseThrow(this::notFound);
        if (request.name() != null) {
            channel.rename(request.name().trim());
        }
        if (request.description() != null) {
            channel.describe(request.description());
        }
        return ChannelResponse.from(channel);
    }

    private ApiException notFound() {
        return ApiException.notFound("CHANNEL_NOT_FOUND", "Channel not found");
    }

    private static String normalize(String handle) {
        String bare = handle.startsWith("@") ? handle.substring(1) : handle;
        return bare.toLowerCase(Locale.ROOT);
    }
}
