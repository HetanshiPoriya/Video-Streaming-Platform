package com.hetanshi.streamtube.worker;

import java.util.List;

/** Chooses the qualities for a video. It never upscales, which would add bytes but no detail. */
public final class RenditionPlanner {

    private static final List<Rendition> LADDER = List.of(
            new Rendition(360, 800, 96),
            new Rendition(480, 1400, 128),
            new Rendition(720, 2800, 128),
            new Rendition(1080, 5000, 192));

    private RenditionPlanner() {
    }

    public static List<Rendition> plan(int width, int height) {
        int shorterSide = Math.min(width, height);
        List<Rendition> fitting = LADDER.stream().filter(r -> r.size() <= shorterSide).toList();
        if (!fitting.isEmpty()) {
            return fitting;
        }
        Rendition lowest = LADDER.getFirst();
        int evenSize = Math.max(2, shorterSide - shorterSide % 2); // the encoder needs even sizes
        return List.of(new Rendition(evenSize, lowest.videoKbps(), lowest.audioKbps()));
    }
}
