package com.hetanshi.streamtube.common.events;

/** Kafka topic names. The message key is always the video id, which keeps each video's events in order. */
public final class Topics {

    public static final String VIDEO_UPLOADED = "video.uploaded";
    /** Jobs that kept failing, kept for inspection. */
    public static final String VIDEO_UPLOADED_DLT = "video.uploaded.DLT";
    public static final String VIDEO_PROGRESS = "video.progress";
    public static final String VIDEO_READY = "video.ready";
    public static final String VIDEO_FAILED = "video.failed";
    public static final String VIDEO_PUBLISHED = "video.published";
    public static final String VIDEO_UPDATED = "video.updated";
    public static final String VIDEO_DELETED = "video.deleted";

    private Topics() {
    }
}
