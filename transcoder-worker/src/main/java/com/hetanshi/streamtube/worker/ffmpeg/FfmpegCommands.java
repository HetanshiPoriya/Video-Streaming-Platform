package com.hetanshi.streamtube.worker.ffmpeg;

import com.hetanshi.streamtube.worker.Rendition;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/** Builds the arguments for FFmpeg and ffprobe. Output paths are relative to the working directory. */
public final class FfmpegCommands {

    /** Some formats can point to other files or URLs. Only the uploaded file itself may be opened. */
    private static final List<String> LOCAL_FILES_ONLY = List.of("-protocol_whitelist", "file,pipe");

    private FfmpegCommands() {
    }

    public static List<String> probe(Path input) {
        List<String> args = new ArrayList<>(List.of("-v", "error", "-print_format", "json",
                "-show_format", "-show_streams"));
        args.addAll(LOCAL_FILES_ONLY);
        args.add(input.toString());
        return args;
    }

    /** One run creates every quality, so the source is decoded only once. */
    public static List<String> hls(Path input, ProbeResult probe, List<Rendition> renditions) {
        List<String> args = new ArrayList<>(List.of("-y", "-nostdin"));
        args.addAll(LOCAL_FILES_ONLY);
        args.addAll(List.of("-i", input.toString(), "-filter_complex", filter(probe, renditions)));
        for (int i = 0; i < renditions.size(); i++) {
            int kbps = renditions.get(i).videoKbps();
            args.addAll(List.of("-map", "[out" + i + "]",
                    "-c:v:" + i, "libx264",
                    "-b:v:" + i, kbps + "k",
                    "-maxrate:v:" + i, kbps * 107 / 100 + "k",
                    "-bufsize:v:" + i, kbps * 3 / 2 + "k"));
        }
        if (probe.hasAudio()) {
            for (int i = 0; i < renditions.size(); i++) {
                args.addAll(List.of("-map", "0:a:0", "-c:a:" + i, "aac",
                        "-b:a:" + i, renditions.get(i).audioKbps() + "k"));
            }
            args.addAll(List.of("-ac", "2"));
        }
        args.addAll(List.of(
                "-preset", "veryfast", "-profile:v", "main", "-pix_fmt", "yuv420p",
                // A keyframe every 2 seconds and nowhere else, so all qualities can switch at the same points.
                "-force_key_frames", "expr:gte(t,n_forced*2)", "-sc_threshold", "0",
                "-f", "hls", "-hls_time", "6", "-hls_playlist_type", "vod",
                "-hls_flags", "independent_segments",
                "-hls_segment_filename", "v%v/seg_%03d.ts",
                "-master_pl_name", "master.m3u8",
                "-var_stream_map", IntStream.range(0, renditions.size())
                        .mapToObj(i -> probe.hasAudio() ? "v:" + i + ",a:" + i : "v:" + i)
                        .collect(Collectors.joining(" ")),
                "-progress", "pipe:1", "-nostats",
                "v%v/index.m3u8"));
        return args;
    }

    public static List<String> thumbnail(Path input, ProbeResult probe, String output) {
        // -ss before -i jumps straight to the position instead of decoding everything before it.
        List<String> args = new ArrayList<>(List.of("-y", "-nostdin",
                "-ss", String.format(Locale.ROOT, "%.2f", probe.durationSec() * 0.1)));
        args.addAll(LOCAL_FILES_ONLY);
        args.addAll(List.of("-i", input.toString(), "-map", "0:" + probe.videoStream(),
                "-frames:v", "1", "-vf", "scale=640:-2", "-q:v", "3", "-update", "1", output));
        return args;
    }

    /** Splits the video into one copy per quality and resizes each. -2 keeps the shape, with an even length. */
    private static String filter(ProbeResult probe, List<Rendition> renditions) {
        String copies = IntStream.range(0, renditions.size()).mapToObj(i -> "[in" + i + "]")
                .collect(Collectors.joining());
        String scales = IntStream.range(0, renditions.size()).mapToObj(i -> {
            int size = renditions.get(i).size();
            return "[in" + i + "]scale=" + (probe.isPortrait() ? size + ":-2" : "-2:" + size) + "[out" + i + "]";
        }).collect(Collectors.joining(";"));
        return "[0:" + probe.videoStream() + "]split=" + renditions.size() + copies + ";" + scales;
    }
}
