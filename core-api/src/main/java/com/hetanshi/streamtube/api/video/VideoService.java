package com.hetanshi.streamtube.api.video;

import com.hetanshi.streamtube.api.channel.ChannelResponse;
import com.hetanshi.streamtube.api.channel.ChannelService;
import com.hetanshi.streamtube.api.common.ApiException;
import com.hetanshi.streamtube.api.common.PageCursor;
import com.hetanshi.streamtube.api.outbox.Outbox;
import com.hetanshi.streamtube.api.video.VideoDtos.ChannelSummary;
import com.hetanshi.streamtube.api.video.VideoDtos.StudioPage;
import com.hetanshi.streamtube.api.video.VideoDtos.StudioVideo;
import com.hetanshi.streamtube.api.video.VideoDtos.UpdateVideoRequest;
import com.hetanshi.streamtube.api.video.VideoDtos.VideoResponse;
import com.hetanshi.streamtube.common.events.Topics;
import com.hetanshi.streamtube.common.events.VideoDeleted;
import com.hetanshi.streamtube.common.events.VideoPublished;
import com.hetanshi.streamtube.common.events.VideoUpdated;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Watching, editing and deleting videos. */
@Service
public class VideoService {

    private static final int PAGE_SIZE = 20;

    private final VideoRepository videos;
    private final ChannelService channels;
    private final WatchPositions positions;
    private final VideoStats stats;
    private final PrivateLinks privateLinks;
    private final Outbox outbox;

    public VideoService(VideoRepository videos, ChannelService channels, WatchPositions positions,
                        VideoStats stats, PrivateLinks privateLinks, Outbox outbox) {
        this.videos = videos;
        this.channels = channels;
        this.positions = positions;
        this.stats = stats;
        this.privateLinks = privateLinks;
        this.outbox = outbox;
    }

    /** @param viewerId null for a visitor who is not signed in */
    @Transactional(readOnly = true)
    public VideoResponse details(UUID viewerId, UUID videoId) {
        return respond(viewerId, visible(viewerId, videoId));
    }

    @Transactional
    public VideoResponse update(UUID ownerId, UUID videoId, UpdateVideoRequest request) {
        Video video = lockOwned(ownerId, videoId);
        boolean wasPublished = video.getPublishedAt() != null;
        video.edit(request.title(), request.description(), request.category(), request.visibility(), request.tags());
        if (wasPublished) {
            outbox.add(Topics.VIDEO_UPDATED, videoId, new VideoUpdated(videoId));
        } else if (video.getPublishedAt() != null) {
            outbox.add(Topics.VIDEO_PUBLISHED, videoId, new VideoPublished(videoId));
        }
        return respond(ownerId, video);
    }

    @Transactional
    public void delete(UUID ownerId, UUID videoId) {
        Video video = lockOwned(ownerId, videoId);
        video.markDeleted();
        if (video.getPublishedAt() != null) {
            outbox.add(Topics.VIDEO_DELETED, videoId, new VideoDeleted(videoId));
        }
    }

    @Transactional
    public void savePosition(UUID viewerId, UUID videoId, int positionSec) {
        Video video = watchable(viewerId, videoId);
        positions.save(viewerId, videoId, Math.min(positionSec, video.getDurationSec().intValue()));
    }

    /** All of the owner's videos in any status, newest first. */
    @Transactional(readOnly = true)
    public StudioPage studio(UUID ownerId, String cursor) {
        PageCursor after = PageCursor.descending(cursor);
        List<Video> found = videos.findStudioPage(channels.idOfOwner(ownerId),
                Set.of(VideoStatus.ABORTED, VideoStatus.DELETED), after.createdAt(), after.id(), Limit.of(PAGE_SIZE + 1));
        List<Video> page = found.subList(0, Math.min(found.size(), PAGE_SIZE));
        String next = found.size() > PAGE_SIZE
                ? new PageCursor(0, page.getLast().getCreatedAt(), page.getLast().getId()).toString() : null;
        return new StudioPage(page.stream().map(this::studioVideo).toList(), next);
    }

    /** Fails unless anyone with the link may watch the video. */
    @Transactional(readOnly = true)
    public void requireStreamable(UUID videoId) {
        videos.findById(videoId).filter(Video::isStreamable).orElseThrow(VideoService::notFound);
    }

    /** Fails unless the video is processed and the token was signed for it. This is how owners watch private videos. */
    @Transactional(readOnly = true)
    public void requirePrivateLink(UUID videoId, String token) {
        privateLinks.check(videoId, token);
        videos.findById(videoId).filter(video -> video.getStatus() == VideoStatus.READY)
                .orElseThrow(VideoService::notFound);
    }

    /** Fails unless the viewer may see the video and it has been processed. */
    @Transactional(readOnly = true)
    public void requireWatchable(UUID viewerId, UUID videoId) {
        watchable(viewerId, videoId);
    }

    @Transactional(readOnly = true)
    public UUID ownerOf(UUID videoId) {
        return channels.ownerOf(videos.findById(videoId).orElseThrow(VideoService::notFound).getChannelId());
    }

    private Video watchable(UUID viewerId, UUID videoId) {
        Video video = visible(viewerId, videoId);
        if (video.getStatus() != VideoStatus.READY) {
            throw ApiException.conflict("INVALID_STATE", "The video cannot be watched yet");
        }
        return video;
    }

    private Video visible(UUID viewerId, UUID videoId) {
        Video video = videos.findById(videoId).orElseThrow(VideoService::notFound);
        boolean owner = viewerId != null && video.getStatus() != VideoStatus.DELETED
                && viewerId.equals(channels.ownerOf(video.getChannelId()));
        if (!owner && !video.isStreamable()) {
            throw notFound(); // do not reveal that a private video exists
        }
        return video;
    }

    private Video lockOwned(UUID ownerId, UUID videoId) {
        return videos.lockOwned(videoId, ownerId)
                .filter(video -> video.getStatus() != VideoStatus.DELETED && video.getStatus() != VideoStatus.ABORTED)
                .orElseThrow(VideoService::notFound);
    }

    private VideoResponse respond(UUID viewerId, Video video) {
        ChannelResponse channel = channels.getById(video.getChannelId());
        Integer resumeAt = viewerId == null || video.getStatus() != VideoStatus.READY ? null
                : positions.resumeAt(viewerId, video.getId(), video.getDurationSec().doubleValue()).orElse(null);
        VideoStats.Stats counts = stats.of(video.getId(), viewerId);
        return new VideoResponse(video.getId(), video.getTitle(), video.getDescription(), video.getCategory(),
                Set.copyOf(video.getTags()), video.getVisibility(), video.getStatus(),
                new ChannelSummary(channel.handle(), channel.name(), channel.subscriberCount(), counts.subscribed()),
                channels.ownerOf(channel.id()).equals(viewerId), video.getDurationSec(), video.getRenditions(),
                playbackUrl(video), thumbnailUrl(video),
                video.getCreatedAt(), video.getPublishedAt(), resumeAt,
                counts.views(), counts.likes(), counts.dislikes(), counts.comments(), counts.reaction());
    }

    private StudioVideo studioVideo(Video video) {
        return new StudioVideo(video.getId(), video.getTitle(), video.getVisibility(), video.getStatus(),
                video.getProcessingProgress(), video.getFailureReason(), video.getDurationSec(), thumbnailUrl(video),
                video.getCreatedAt());
    }

    /** Private videos reach this point only for their owner, who gets a signed link. */
    private String playbackUrl(Video video) {
        if (video.getStatus() != VideoStatus.READY) {
            return null;
        }
        String folder = video.isStreamable() ? "/stream/" + video.getId() : privateLinks.folder(video.getId());
        return folder + "/master.m3u8";
    }

    private String thumbnailUrl(Video video) {
        if (video.getStatus() != VideoStatus.READY) {
            return null;
        }
        return video.isStreamable() ? "/thumbs/" + video.getId() + ".jpg"
                : privateLinks.folder(video.getId()) + "/thumb.jpg";
    }

    private static ApiException notFound() {
        return ApiException.notFound("VIDEO_NOT_FOUND", "Video not found");
    }
}
