package com.hetanshi.streamtube.worker.ffmpeg;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.hetanshi.streamtube.worker.Rendition;
import com.hetanshi.streamtube.worker.RenditionPlanner;
import com.hetanshi.streamtube.worker.WorkerProperties;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;

/** Converts generated clips with the real FFmpeg. Skipped where FFmpeg is not installed. */
class RealFfmpegTest {

    private static final List<String> FFMPEG = program("FFMPEG_PATH", "ffmpeg");
    private static final List<String> FFPROBE = program("FFPROBE_PATH", "ffprobe");

    private final ProcessRunner runner = new ProcessRunner();
    private final Ffmpeg ffmpeg = new Ffmpeg(runner, new ProbeParser(JsonMapper.shared()), new WorkerProperties(
            FFMPEG, FFPROBE, Duration.ofHours(1), Duration.ofMinutes(5), Duration.ZERO));

    @TempDir
    Path directory;

    @BeforeAll
    static void requireFfmpeg() {
        assumeTrue(isInstalled(FFMPEG) && isInstalled(FFPROBE), "FFmpeg is not installed");
    }

    @ParameterizedTest
    @CsvSource({"1280, 720, true, 3", "720, 1280, false, 3", "320, 240, true, 1"})
    void createsAlignedRenditions(int width, int height, boolean sound, int expected) throws IOException {
        Path input = directory.resolve("input");
        clip(input, width, height, sound);

        ProbeResult probe = ffmpeg.probe(input);
        assertThat(probe.width()).isEqualTo(width);
        assertThat(probe.height()).isEqualTo(height);
        assertThat(probe.hasAudio()).isEqualTo(sound);
        assertThat(probe.durationSec()).isBetween(12.5, 13.5);

        Path hls = Files.createDirectory(directory.resolve("hls"));
        List<Rendition> renditions = RenditionPlanner.plan(width, height);
        List<Double> progress = new ArrayList<>();
        ffmpeg.convertToHls(input, probe, renditions, hls, progress::add);

        assertThat(progress).isNotEmpty().isSorted();
        assertThat(Files.readString(hls.resolve("master.m3u8")).split("#EXT-X-STREAM-INF")).hasSize(expected + 1);
        List<String> first = segmentLengths(hls.resolve("v0/index.m3u8"));
        assertThat(first).hasSize(3); // 6 + 6 + 1 seconds
        for (int i = 0; i < expected; i++) {
            assertThat(segmentLengths(hls.resolve("v" + i + "/index.m3u8"))).isEqualTo(first);
            assertThat(hls.resolve("v" + i + "/seg_002.ts")).isNotEmptyFile();
        }
        assertThat(ffmpeg.thumbnail(input, probe)).isNotEmptyFile();
    }

    private void clip(Path target, int width, int height, boolean sound) {
        List<String> command = new ArrayList<>(FFMPEG);
        command.addAll(List.of("-y", "-f", "lavfi", "-i", "testsrc2=size=" + width + "x" + height + ":rate=25"));
        if (sound) {
            command.addAll(List.of("-f", "lavfi", "-i", "sine=frequency=440"));
        }
        command.addAll(List.of("-t", "13", "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p",
                "-f", "mp4", target.toString()));
        runner.run(command, directory, directory.resolve("clip.log"), Duration.ofMinutes(1), line -> { });
    }

    private static List<String> segmentLengths(Path playlist) throws IOException {
        return Files.readAllLines(playlist).stream().filter(line -> line.startsWith("#EXTINF")).toList();
    }

    private static List<String> program(String variable, String fallback) {
        return List.of(Optional.ofNullable(System.getenv(variable)).orElse(fallback));
    }

    private static boolean isInstalled(List<String> program) {
        try {
            Process process = new ProcessBuilder(program.getFirst(), "-version")
                    .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            return process.waitFor() == 0;
        } catch (IOException e) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
