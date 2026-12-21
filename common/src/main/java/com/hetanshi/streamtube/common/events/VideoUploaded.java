package com.hetanshi.streamtube.common.events;

import java.util.UUID;

/** The original file is complete in storage and ready to be transcoded. */
public record VideoUploaded(UUID videoId, String rawKey, long sizeBytes) {
}
