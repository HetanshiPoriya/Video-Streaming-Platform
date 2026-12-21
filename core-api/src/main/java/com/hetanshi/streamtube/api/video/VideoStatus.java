package com.hetanshi.streamtube.api.video;

import java.util.Set;

/** The life of a video. Each status knows which statuses may follow it. */
public enum VideoStatus {
    UPLOADING,
    UPLOADED,
    PROCESSING,
    READY,
    FAILED,
    ABORTED,
    DELETED;

    public boolean canBecome(VideoStatus next) {
        return next(this).contains(next);
    }

    private static Set<VideoStatus> next(VideoStatus status) {
        return switch (status) {
            case UPLOADING -> Set.of(UPLOADED, ABORTED);
            case UPLOADED -> Set.of(PROCESSING, DELETED);
            case PROCESSING -> Set.of(READY, FAILED, DELETED);
            case READY, ABORTED -> Set.of(DELETED);
            case FAILED -> Set.of(UPLOADED, DELETED);
            case DELETED -> Set.of();
        };
    }
}
