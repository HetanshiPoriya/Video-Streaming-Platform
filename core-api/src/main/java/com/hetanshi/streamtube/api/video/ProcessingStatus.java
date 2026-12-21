package com.hetanshi.streamtube.api.video;

import java.util.UUID;

public record ProcessingStatus(UUID videoId, String title, VideoStatus status, int progress, String failureReason) {

    static ProcessingStatus of(Video video) {
        return new ProcessingStatus(video.getId(), video.getTitle(), video.getStatus(),
                video.getProcessingProgress(), video.getFailureReason());
    }
}
