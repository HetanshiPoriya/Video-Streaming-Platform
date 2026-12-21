package com.hetanshi.streamtube.common.events;

/** Kafka topic names. The message key is always the video id, which keeps each video's events in order. */
public final class Topics {

    public static final String VIDEO_UPLOADED = "video.uploaded";

    private Topics() {
    }
}
