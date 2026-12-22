package com.hetanshi.streamtube.worker.ffmpeg;

import com.hetanshi.streamtube.worker.InvalidMediaException;
import com.hetanshi.streamtube.worker.Rendition;
import com.hetanshi.streamtube.worker.WorkerProperties;
import jakarta.annotation.PostConstruct;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.function.DoubleConsumer;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;

/** Reads and converts videos with the ffprobe and ffmpeg programs. */
@Component
public class Ffmpeg {

    private static final Duration SHORT_TASK = Duration.ofMinutes(2);

    private final ProcessRunner runner;
    private final ProbeParser parser;
    private final WorkerProperties props;

    public Ffmpeg(ProcessRunner runner, ProbeParser parser, WorkerProperties props) {
        this.runner = runner;
        this.parser = parser;
        this.props = props;
    }

    /** Better to refuse to start than to accept jobs and fail every one of them. */
    @PostConstruct
    void requireInstalled() throws IOException {
        Path directory = Files.createTempDirectory("ffmpeg-check");
        Path log = directory.resolve("check.log");
        try {
            for (List<String> program : List.of(props.ffmpeg(), props.ffprobe())) {
                runner.run(with(program, List.of("-version")), directory, log, SHORT_TASK, line -> { });
            }
        } catch (UncheckedIOException e) {
            throw new IllegalStateException(
                    "FFmpeg was not found. Install it, or set FFMPEG_PATH and FFPROBE_PATH in .env", e);
        } finally {
            Files.deleteIfExists(log);
            Files.deleteIfExists(directory);
        }
    }

    public ProbeResult probe(Path input) {
        StringBuilder output = new StringBuilder();
        try {
            runner.run(with(props.ffprobe(), FfmpegCommands.probe(input)), input.getParent(), log(input, "probe"),
                    SHORT_TASK, line -> output.append(line).append('\n'));
        } catch (ProcessFailedException e) {
            throw new InvalidMediaException("This file could not be read as a video");
        }
        return parser.parse(output.toString());
    }

    /** @param onProgress receives values from 0 to 1 that never go down, although FFmpeg's own times sometimes do */
    public void convertToHls(Path input, ProbeResult probe, List<Rendition> renditions, Path outputDirectory,
                             DoubleConsumer onProgress) throws IOException {
        for (int i = 0; i < renditions.size(); i++) {
            Files.createDirectories(outputDirectory.resolve("v" + i));
        }
        double[] furthest = {0};
        runner.run(with(props.ffmpeg(), FfmpegCommands.hls(input, probe, renditions)), outputDirectory,
                log(input, "convert"), props.transcodeTimeout(), line -> {
                    double seconds = secondsDone(line);
                    if (seconds >= furthest[0]) {
                        furthest[0] = seconds;
                        onProgress.accept(Math.min(1, seconds / probe.durationSec()));
                    }
                });
        if (!Files.exists(outputDirectory.resolve("master.m3u8"))) {
            throw new ProcessFailedException("FFmpeg finished without writing a master playlist");
        }
    }

    public Path thumbnail(Path input, ProbeResult probe) {
        Path output = input.resolveSibling("thumb.jpg");
        runner.run(with(props.ffmpeg(), FfmpegCommands.thumbnail(input, probe, "thumb.jpg")), input.getParent(),
                log(input, "thumbnail"), SHORT_TASK, line -> { });
        if (!Files.exists(output)) {
            throw new ProcessFailedException("FFmpeg finished without writing a thumbnail");
        }
        return output;
    }

    /** FFmpeg reports "out_time_us=1500000", or "N/A" before the first frame. Returns -1 for other lines. */
    static double secondsDone(String line) {
        String prefix = "out_time_us=";
        if (!line.startsWith(prefix)) {
            return -1;
        }
        try {
            return Long.parseLong(line.substring(prefix.length()).trim()) / 1_000_000.0;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static Path log(Path input, String step) {
        return input.resolveSibling(step + ".log");
    }

    private static List<String> with(List<String> program, List<String> args) {
        return Stream.concat(program.stream(), args.stream()).toList();
    }
}
