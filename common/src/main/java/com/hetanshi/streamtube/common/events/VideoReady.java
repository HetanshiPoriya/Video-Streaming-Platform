package com.hetanshi.streamtube.common.events;

import java.util.List;
import java.util.UUID;

/** Transcoding is done. The playlists, segments and thumbnail are in storage. */
public record VideoReady(UUID videoId, double durationSec, int width, int height, List<String> renditions,
                         String hlsPrefix, String thumbnailKey) {
}
