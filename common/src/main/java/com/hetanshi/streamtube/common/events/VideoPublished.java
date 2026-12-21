package com.hetanshi.streamtube.common.events;

import java.util.UUID;

/** The video is ready and public. */
public record VideoPublished(UUID videoId) {
}
