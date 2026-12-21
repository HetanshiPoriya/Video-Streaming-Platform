package com.hetanshi.streamtube.worker;

/**
 * One output quality.
 *
 * @param size length of the video's shorter side, so a portrait 1080x1920 video counts as 1080p
 */
public record Rendition(int size, int videoKbps, int audioKbps) {

    public String name() {
        return size + "p";
    }
}
