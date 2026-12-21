package com.hetanshi.streamtube.worker;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class RenditionPlannerTest {

    @ParameterizedTest
    @CsvSource({
            "3840, 2160, 360p 480p 720p 1080p",
            "1920, 1080, 360p 480p 720p 1080p",
            "1280,  720, 360p 480p 720p",
            "1280,  719, 360p 480p",
            "1080, 1920, 360p 480p 720p 1080p", // portrait
            " 426,  240, 240p",                  // small videos keep their size
            " 321,  241, 240p"                   // but always get an even one
    })
    void neverUpscales(int width, int height, String expected) {
        List<String> names = RenditionPlanner.plan(width, height).stream().map(Rendition::name).toList();
        assertThat(String.join(" ", names)).isEqualTo(expected);
    }

    @Test
    void progressIsPassedOnInStepsOfFivePercent() {
        List<Integer> passedOn = new ArrayList<>();
        ProgressThrottle throttle = new ProgressThrottle(passedOn::add);
        for (int percent = 0; percent <= 90; percent++) {
            throttle.update(percent);
            throttle.update(percent);
        }
        assertThat(passedOn).hasSize(19).startsWith(0, 5, 10).endsWith(85, 90);
    }
}
