package com.hetanshi.streamtube.common.events;

import java.util.UUID;

/** A published video was deleted. */
public record VideoDeleted(UUID videoId) {
}
