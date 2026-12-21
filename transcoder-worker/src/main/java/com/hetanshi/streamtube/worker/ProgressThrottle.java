package com.hetanshi.streamtube.worker;

import java.util.function.IntConsumer;

/** FFmpeg reports several times a second. Only steps of at least 5% are passed on. */
class ProgressThrottle {

    private static final int STEP = 5;

    private final IntConsumer target;
    private int last = -STEP;

    ProgressThrottle(IntConsumer target) {
        this.target = target;
    }

    void update(int percent) {
        if (percent - last >= STEP) {
            last = percent;
            target.accept(percent);
        }
    }
}
