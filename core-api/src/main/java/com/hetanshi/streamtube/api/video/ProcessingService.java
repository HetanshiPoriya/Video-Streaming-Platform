package com.hetanshi.streamtube.api.video;

import com.hetanshi.streamtube.api.channel.ChannelService;
import com.hetanshi.streamtube.api.common.ApiException;
import com.hetanshi.streamtube.api.outbox.Outbox;
import com.hetanshi.streamtube.common.events.Topics;
import com.hetanshi.streamtube.common.events.VideoFailed;
import com.hetanshi.streamtube.common.events.VideoProgress;
import com.hetanshi.streamtube.common.events.VideoPublished;
import com.hetanshi.streamtube.common.events.VideoReady;
import com.hetanshi.streamtube.common.events.VideoUploaded;
import java.util.UUID;
import java.util.function.Predicate;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Applies what the workers report. Repeated or late reports are ignored, because Kafka may deliver them twice. */
@Service
public class ProcessingService {

    /** Announced inside the application whenever a video's processing status changed. */
    public record StatusChanged(UUID ownerId, ProcessingStatus status) {
    }

    private final VideoRepository videos;
    private final ChannelService channels;
    private final Outbox outbox;
    private final ApplicationEventPublisher events;

    public ProcessingService(VideoRepository videos, ChannelService channels, Outbox outbox,
                             ApplicationEventPublisher events) {
        this.videos = videos;
        this.channels = channels;
        this.outbox = outbox;
        this.events = events;
    }

    @Transactional
    public void onProgress(VideoProgress event) {
        apply(event.videoId(), video -> video.updateProgress(event.percent()));
    }

    @Transactional
    public void onReady(VideoReady event) {
        apply(event.videoId(), video -> {
            boolean changed = video.markReady(event);
            if (changed && video.getVisibility() == Visibility.PUBLIC) {
                outbox.add(Topics.VIDEO_PUBLISHED, video.getId(), new VideoPublished(video.getId()));
            }
            return changed;
        });
    }

    @Transactional
    public void onFailed(VideoFailed event) {
        apply(event.videoId(), video -> video.markFailed(event.reason()));
    }

    @Transactional(readOnly = true)
    public ProcessingStatus status(UUID userId, UUID videoId) {
        return ProcessingStatus.of(videos.findOwned(videoId, userId).orElseThrow(this::notFound));
    }

    @Transactional
    public ProcessingStatus retry(UUID userId, UUID videoId) {
        Video video = videos.lockOwned(videoId, userId).orElseThrow(this::notFound);
        if (video.getStatus() != VideoStatus.FAILED) {
            throw ApiException.conflict("INVALID_STATE", "Only failed videos can be processed again");
        }
        video.retry();
        outbox.add(Topics.VIDEO_UPLOADED, videoId, new VideoUploaded(videoId, video.getRawKey(), video.getSizeBytes()));
        return ProcessingStatus.of(video);
    }

    private void apply(UUID videoId, Predicate<Video> change) {
        videos.lockById(videoId).filter(change).ifPresent(video -> events.publishEvent(
                new StatusChanged(channels.ownerOf(video.getChannelId()), ProcessingStatus.of(video))));
    }

    private ApiException notFound() {
        return ApiException.notFound("VIDEO_NOT_FOUND", "Video not found");
    }
}
