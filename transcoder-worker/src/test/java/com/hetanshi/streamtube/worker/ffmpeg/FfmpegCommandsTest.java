package com.hetanshi.streamtube.worker.ffmpeg;

import static org.assertj.core.api.Assertions.assertThat;

import com.hetanshi.streamtube.worker.RenditionPlanner;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

class FfmpegCommandsTest {

    private static final Path INPUT = Path.of("input");

    @Test
    void buildsTheFullCommandForAVideoWithSound() {
        assertThat(hls(new ProbeResult(0, 854, 480, 60, true))).containsExactly(
                "-y", "-nostdin", "-protocol_whitelist", "file,pipe", "-i", "input",
                "-filter_complex", "[0:0]split=2[in0][in1];[in0]scale=-2:360[out0];[in1]scale=-2:480[out1]",
                "-map", "[out0]", "-c:v:0", "libx264", "-b:v:0", "800k", "-maxrate:v:0", "856k", "-bufsize:v:0", "1200k",
                "-map", "[out1]", "-c:v:1", "libx264", "-b:v:1", "1400k", "-maxrate:v:1", "1498k", "-bufsize:v:1", "2100k",
                "-map", "0:a:0", "-c:a:0", "aac", "-b:a:0", "96k",
                "-map", "0:a:0", "-c:a:1", "aac", "-b:a:1", "128k",
                "-ac", "2",
                "-preset", "veryfast", "-profile:v", "main", "-pix_fmt", "yuv420p",
                "-force_key_frames", "expr:gte(t,n_forced*2)", "-sc_threshold", "0",
                "-f", "hls", "-hls_time", "6", "-hls_playlist_type", "vod", "-hls_flags", "independent_segments",
                "-hls_segment_filename", "v%v/seg_%03d.ts", "-master_pl_name", "master.m3u8",
                "-var_stream_map", "v:0,a:0 v:1,a:1",
                "-progress", "pipe:1", "-nostats", "v%v/index.m3u8");
    }

    @Test
    void aSilentVideoHasNoAudioArguments() {
        List<String> args = hls(new ProbeResult(0, 1920, 1080, 60, false));
        assertThat(args).contains("v:0 v:1 v:2 v:3").doesNotContain("0:a:0", "aac", "-ac");
    }

    @Test
    void portraitVideosAreScaledByWidth() {
        assertThat(hls(new ProbeResult(1, 360, 640, 60, true)))
                .contains("[0:1]split=1[in0];[in0]scale=360:-2[out0]");
    }

    @Test
    void theThumbnailComesFromTenPercentIntoTheVideo() {
        assertThat(FfmpegCommands.thumbnail(INPUT, new ProbeResult(0, 1280, 720, 125, true), "thumb.jpg"))
                .containsSubsequence("-ss", "12.50", "-i", "input", "-frames:v", "1", "thumb.jpg");
    }

    private static List<String> hls(ProbeResult probe) {
        return FfmpegCommands.hls(INPUT, probe, RenditionPlanner.plan(probe.width(), probe.height()));
    }
}
