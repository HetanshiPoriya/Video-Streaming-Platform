package com.hetanshi.streamtube.common.events;

import java.util.UUID;

/** @param percent 0 to 100 */
public record VideoProgress(UUID videoId, int percent) {
}
