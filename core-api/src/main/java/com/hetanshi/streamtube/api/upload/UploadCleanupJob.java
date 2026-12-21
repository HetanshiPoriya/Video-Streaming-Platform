package com.hetanshi.streamtube.api.upload;

import com.hetanshi.streamtube.api.video.VideoRepository;
import com.hetanshi.streamtube.api.video.VideoStatus;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Limit;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Unfinished parts keep using storage until the upload is aborted. */
@Component
public class UploadCleanupJob {

    private static final Logger log = LoggerFactory.getLogger(UploadCleanupJob.class);

    private final VideoRepository videos;
    private final UploadService uploads;
    private final UploadProperties props;

    public UploadCleanupJob(VideoRepository videos, UploadService uploads, UploadProperties props) {
        this.videos = videos;
        this.uploads = uploads;
        this.props = props;
    }

    @Scheduled(fixedDelayString = "PT1H", initialDelayString = "PT1M")
    public void abortAbandonedUploads() {
        Instant before = Instant.now().minus(props.abandonedAfter());
        for (UUID id : videos.findIdsNotTouchedSince(VideoStatus.UPLOADING, before, Limit.of(500))) {
            try {
                uploads.abortIfAbandoned(id, before);
            } catch (RuntimeException e) {
                log.warn("Could not abort abandoned upload {}: {}", id, e.toString());
            }
        }
    }
}
