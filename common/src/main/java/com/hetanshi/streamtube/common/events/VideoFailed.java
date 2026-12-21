package com.hetanshi.streamtube.common.events;

import java.util.UUID;

/** @param reason shown to the uploader, so it must not contain technical details */
public record VideoFailed(UUID videoId, String reason) {
}
