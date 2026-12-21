package com.hetanshi.streamtube.worker.ffmpeg;

/**
 * What ffprobe found in a file.
 *
 * @param videoStream index of the video stream
 * @param width       width as displayed, after applying the rotation phones store
 */
public record ProbeResult(int videoStream, int width, int height, double durationSec, boolean hasAudio) {

    public boolean isPortrait() {
        return height > width;
    }
}
