package com.hetanshi.streamtube.worker.ffmpeg;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ProcessRunnerTest {

    private final ProcessRunner runner = new ProcessRunner();

    @TempDir
    Path directory;

    @Test
    void aHangingProgramIsStoppedAtTheTimeLimit() throws Exception {
        Files.writeString(directory.resolve("input"), "width=1\nheight=1\nduration=1\nmode=hang\n");
        long started = System.nanoTime();

        assertThatThrownBy(() -> convert(Duration.ofSeconds(2))).hasMessageContaining("did not finish within");

        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(20));
    }

    @Test
    void aFailureCarriesTheProgramsOwnMessage() throws Exception {
        Files.writeString(directory.resolve("input"), "width=1\nheight=1\nduration=1\nmode=fail\n");

        assertThatThrownBy(() -> convert(Duration.ofSeconds(30)))
                .isInstanceOf(ProcessFailedException.class).hasMessageContaining("Conversion failed!");
    }

    private void convert(Duration timeout) {
        List<String> command = new ArrayList<>(FakeFfmpeg.command());
        Stream.of("-i", "input", "-f", "hls", "-var_stream_map", "v:0").forEach(command::add);
        runner.run(command, directory, directory.resolve("log"), timeout, line -> { });
    }
}
