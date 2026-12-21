package com.hetanshi.streamtube.common.events;

import java.util.UUID;

/** A published video was edited. It may be private now, so consumers look up its current state. */
public record VideoUpdated(UUID videoId) {
}
