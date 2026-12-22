package com.hetanshi.streamtube.worker;

import com.hetanshi.streamtube.common.events.VideoReady;
import com.hetanshi.streamtube.common.events.VideoUploaded;
import com.hetanshi.streamtube.worker.ffmpeg.Ffmpeg;
import com.hetanshi.streamtube.worker.ffmpeg.ProbeResult;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.FileSystemUtils;

/** Turns one uploaded file into HLS playlists, segments and a thumbnail. */
@Service
public class TranscodeService {

    private static final Logger log = LoggerFactory.getLogger(TranscodeService.class);

    private final WorkerStorage storage;
    private final WorkerEvents events;
    private final Ffmpeg ffmpeg;
    private final WorkFolders folders;
    private final WorkerProperties props;
    private final MeterRegistry meters;

    TranscodeService(WorkerStorage storage, WorkerEvents events, Ffmpeg ffmpeg, WorkFolders folders,
                     WorkerProperties props, MeterRegistry meters) {
        this.storage = storage;
        this.events = events;
        this.ffmpeg = ffmpeg;
        this.folders = folders;
        this.props = props;
        this.meters = meters;
    }

    public void process(VideoUploaded job) throws IOException {
        UUID videoId = job.videoId();
        // Kafka may deliver a job twice. The work is not repeated, but the outcome is announced
        // again because the previous worker may have crashed just before doing so.
        Optional<VideoReady> earlier = storage.findResult(videoId);
        if (earlier.isPresent()) {
            log.info("Video {} was already transcoded", videoId);
            events.ready(earlier.get());
            return;
        }

        Timer.Sample time = Timer.start(meters);
        String outcome = "error";
        Path work = folders.create();
        try {
            VideoReady result = transcode(job, work);
            storage.saveResult(result);
            events.ready(result);
            outcome = "ready";
            meters.counter("streamtube.transcode.media.seconds").increment(result.durationSec());
            log.info("Video {} is ready in {}", videoId, result.renditions());
        } catch (InvalidMediaException e) {
            log.info("Video {} was rejected: {}", videoId, e.getMessage());
            events.failed(videoId, e.getMessage());
            outcome = "rejected";
        } finally {
            time.stop(meters.timer("streamtube.transcode", "result", outcome));
            FileSystemUtils.deleteRecursively(work);
        }
    }

    private VideoReady transcode(VideoUploaded job, Path work) throws IOException {
        UUID videoId = job.videoId();
        ProgressThrottle progress = new ProgressThrottle(percent -> events.progress(videoId, percent));
        progress.update(0);

        Path input = work.resolve("input");
        storage.downloadRaw(job.rawKey(), input);
        ProbeResult probe = ffmpeg.probe(input);
        if (probe.durationSec() > props.maxDuration().toSeconds()) {
            throw new InvalidMediaException(
                    "Videos can be at most " + props.maxDuration().toMinutes() + " minutes long");
        }
        progress.update(10);

        Path hls = Files.createDirectory(work.resolve("hls"));
        List<Rendition> renditions = RenditionPlanner.plan(probe.width(), probe.height());
        ffmpeg.convertToHls(input, probe, renditions, hls, done -> progress.update(10 + (int) (done * 80)));
        Path thumbnail = ffmpeg.thumbnail(input, probe);

        String prefix = "videos/" + videoId + "/";
        String thumbnailKey = "thumbs/" + videoId + ".jpg";
        storage.uploadHls(hls, prefix);
        storage.uploadThumbnail(thumbnail, thumbnailKey);
        return new VideoReady(videoId, probe.durationSec(), probe.width(), probe.height(),
                renditions.stream().map(Rendition::name).toList(), prefix, thumbnailKey);
    }
}
