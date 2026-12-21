package com.hetanshi.streamtube.worker.ffmpeg;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;

/**
 * Stands in for ffmpeg and ffprobe, so the pipeline can be tested without them. It does not convert
 * anything: the "video" is a text file whose properties say how this program should behave.
 */
public final class FakeFfmpeg {

    private FakeFfmpeg() {
    }

    /** The command that starts this class as a separate program. */
    public static List<String> command() {
        return List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-Xshare:auto", "-XX:TieredStopAtLevel=1", "-cp", Path.of("target/test-classes").toAbsolutePath().toString(),
                FakeFfmpeg.class.getName());
    }

    public static void main(String[] argList) throws Exception {
        List<String> args = List.of(argList);
        if (args.contains("-version")) {
            return;
        }
        if (args.contains("-show_streams")) {
            probe(read(args.getLast()));
            return;
        }
        Properties video = read(args.get(args.indexOf("-i") + 1));
        if (args.contains("hls")) {
            convert(video, args.get(args.indexOf("-var_stream_map") + 1).split(" ").length);
        } else {
            Files.writeString(Path.of(args.getLast()), "thumbnail");
        }
    }

    private static Properties read(String file) throws IOException {
        Properties video = new Properties();
        try (var reader = Files.newBufferedReader(Path.of(file))) {
            video.load(reader);
        }
        if (!video.containsKey("width")) {
            System.err.println("Invalid data found when processing input");
            System.exit(1);
        }
        return video;
    }

    private static void probe(Properties video) {
        System.out.printf("""
                {"streams":[{"index":0,"codec_type":"video","width":%s,"height":%s},{"index":1,"codec_type":"audio"}],
                 "format":{"duration":"%s"}}
                """, video.get("width"), video.get("height"), video.get("duration"));
    }

    private static void convert(Properties video, int renditions) throws Exception {
        System.out.println("out_time_us=N/A");
        if ("fail".equals(video.get("mode"))) {
            System.err.println("Conversion failed!");
            System.exit(1);
        }
        if ("hang".equals(video.get("mode"))) {
            Thread.sleep(60_000);
        }
        for (int i = 0; i < renditions; i++) {
            Files.writeString(Path.of("v" + i, "index.m3u8"), "#EXTM3U\nseg_000.ts\n");
            Files.writeString(Path.of("v" + i, "seg_000.ts"), "segment");
        }
        long micros = (long) (Double.parseDouble((String) video.get("duration")) * 1_000_000);
        for (int percent = 1; percent <= 100; percent++) {
            System.out.println("out_time_us=" + micros * percent / 100);
        }
        Files.writeString(Path.of("master.m3u8"), "#EXTM3U\n");
    }
}
