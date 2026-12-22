package com.hetanshi.streamtube.api.upload;

import com.hetanshi.streamtube.api.channel.ChannelService;
import com.hetanshi.streamtube.api.common.ApiException;
import com.hetanshi.streamtube.api.outbox.Outbox;
import com.hetanshi.streamtube.api.upload.UploadDtos.CompletedPartRequest;
import com.hetanshi.streamtube.api.upload.UploadDtos.InitUploadRequest;
import com.hetanshi.streamtube.api.upload.UploadDtos.InitUploadResponse;
import com.hetanshi.streamtube.api.upload.UploadDtos.PartUrl;
import com.hetanshi.streamtube.api.upload.UploadDtos.UploadStatusResponse;
import com.hetanshi.streamtube.api.upload.UploadDtos.UploadedPart;
import com.hetanshi.streamtube.api.video.Video;
import com.hetanshi.streamtube.api.video.VideoRepository;
import com.hetanshi.streamtube.api.video.VideoStatus;
import com.hetanshi.streamtube.api.video.Visibility;
import com.hetanshi.streamtube.common.events.Topics;
import com.hetanshi.streamtube.common.events.VideoUploaded;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import software.amazon.awssdk.services.s3.model.NoSuchUploadException;

/**
 * Resumable uploads. The browser sends the parts straight to storage with presigned URLs,
 * so the video's bytes never pass through this application.
 */
@Service
public class UploadService {

    private final VideoRepository videos;
    private final ChannelService channels;
    private final UploadStorage storage;
    private final Outbox outbox;
    private final UploadProperties props;
    private final MeterRegistry meters;

    UploadService(VideoRepository videos, ChannelService channels, UploadStorage storage, Outbox outbox,
                  UploadProperties props, MeterRegistry meters) {
        this.videos = videos;
        this.channels = channels;
        this.storage = storage;
        this.outbox = outbox;
        this.props = props;
        this.meters = meters;
    }

    public InitUploadResponse start(UUID userId, InitUploadRequest request) {
        if (request.sizeBytes() > props.maxFileSize().toBytes()) {
            throw new ApiException(HttpStatus.CONTENT_TOO_LARGE, "FILE_TOO_LARGE",
                    "Videos can be at most " + props.maxFileSize().toMegabytes() + " MB");
        }
        UUID channelId = channels.idOfOwner(userId);
        requireDailyAllowance(channelId);

        UUID videoId = UUID.randomUUID();
        String key = "raw/" + videoId + "/" + safeName(request.fileName());
        String uploadId = storage.start(key, request.contentType());
        try {
            Video video = Video.newUpload(videoId, channelId, title(request), request.fileName(),
                    request.sizeBytes(), key, uploadId, props.partSize().toBytes());
            video.describe(request.description(), request.category(),
                    request.visibility() == null ? Visibility.PRIVATE : request.visibility(),
                    request.tags() == null ? Set.of() : request.tags());
            videos.save(video);
            count("started");
            return new InitUploadResponse(videoId, uploadId, video.getPartSizeBytes(), video.getTotalParts());
        } catch (RuntimeException e) {
            storage.abort(key, uploadId); // do not leave an upload nobody knows about
            throw e;
        }
    }

    @Transactional
    public List<PartUrl> presignParts(UUID userId, UUID videoId, Collection<Integer> partNumbers) {
        Video video = uploading(videos.findOwned(videoId, userId).orElseThrow(this::notFound));
        if (partNumbers.stream().anyMatch(n -> n > video.getTotalParts())) {
            throw ApiException.badRequest("INVALID_PART", "This upload has " + video.getTotalParts() + " parts");
        }
        List<PartUrl> urls = partNumbers.stream().sorted()
                .map(n -> new PartUrl(n, storage.presign(video, n)))
                .toList();
        videos.touch(videoId, Instant.now()); // shows that the upload is still active
        return urls;
    }

    @Transactional(readOnly = true)
    public UploadStatusResponse status(UUID userId, UUID videoId) {
        Video video = uploading(videos.findOwned(videoId, userId).orElseThrow(this::notFound));
        return new UploadStatusResponse(videoId, video.getOriginalFileName(), video.getSizeBytes(),
                video.getPartSizeBytes(), video.getTotalParts(), storage.parts(video));
    }

    /**
     * Joins the parts, then saves the new status and the event together. A rejected file still
     * commits its ABORTED status, which is why ApiException does not roll back.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public VideoStatus complete(UUID userId, UUID videoId, List<CompletedPartRequest> sent) {
        Video video = uploading(videos.lockOwned(videoId, userId).orElseThrow(this::notFound));
        try {
            List<UploadedPart> stored = storage.parts(video);
            requireEveryPart(video, stored, sent);
            storage.complete(video, stored);
        } catch (NoSuchUploadException e) {
            if (!storage.isAssembled(video)) {
                throw ApiException.conflict("UPLOAD_NOT_FOUND", "The upload no longer exists, please start again");
            }
        }
        if (!VideoSignature.matches(storage.firstBytes(video, VideoSignature.BYTES_NEEDED))) {
            storage.delete(video);
            video.markAborted("Not a supported video file");
            count("rejected");
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "NOT_A_VIDEO",
                    "This file is not a supported video");
        }
        video.markUploaded();
        outbox.add(Topics.VIDEO_UPLOADED, videoId, new VideoUploaded(videoId, video.getRawKey(), video.getSizeBytes()));
        count("completed");
        return video.getStatus();
    }

    @Transactional
    public void cancel(UUID userId, UUID videoId) {
        Video video = uploading(videos.lockOwned(videoId, userId).orElseThrow(this::notFound));
        abort(video, "Cancelled by the user");
    }

    /** Checks again under a lock, because the user may have come back since the video was picked. */
    @Transactional
    public void abortIfAbandoned(UUID videoId, Instant before) {
        videos.lockById(videoId)
                .filter(video -> video.getStatus() == VideoStatus.UPLOADING && video.getUpdatedAt().isBefore(before))
                .ifPresent(video -> abort(video, "Upload was abandoned"));
    }

    private void abort(Video video, String reason) {
        storage.abort(video.getRawKey(), video.getUploadId());
        video.markAborted(reason);
        count("aborted");
    }

    private void count(String result) {
        meters.counter("streamtube.uploads", "result", result).increment();
    }

    private static void requireEveryPart(Video video, List<UploadedPart> stored, List<CompletedPartRequest> sent) {
        Map<Integer, UploadedPart> byNumber = stored.stream()
                .collect(Collectors.toMap(UploadedPart::partNumber, Function.identity()));
        for (int n = 1; n <= video.getTotalParts(); n++) {
            UploadedPart part = byNumber.get(n);
            if (part == null || part.sizeBytes() != video.sizeOfPart(n)) {
                throw ApiException.conflict("UPLOAD_INCOMPLETE", "Part " + n + " is missing or has the wrong size");
            }
        }
        Set<String> sentTags = sent.stream()
                .map(part -> part.partNumber() + ":" + unquote(part.etag())).collect(Collectors.toSet());
        for (UploadedPart part : stored) {
            if (!sentTags.contains(part.partNumber() + ":" + unquote(part.etag()))) {
                throw ApiException.conflict("PART_MISMATCH",
                        "Part " + part.partNumber() + " in storage is not the one you sent");
            }
        }
    }

    private void requireDailyAllowance(UUID channelId) {
        Instant dayAgo = Instant.now().minus(Duration.ofDays(1));
        if (videos.countByChannelIdAndCreatedAtAfter(channelId, dayAgo) >= props.maxUploadsPerDay()) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "UPLOAD_LIMIT",
                    "You can start " + props.maxUploadsPerDay() + " uploads per day");
        }
    }

    private static Video uploading(Video video) {
        video.requireUploading();
        return video;
    }

    /** Someone else's video looks the same as a missing one. */
    private ApiException notFound() {
        return ApiException.notFound("VIDEO_NOT_FOUND", "Video not found");
    }

    private static String title(InitUploadRequest request) {
        if (request.title() != null && !request.title().isBlank()) {
            return request.title().trim();
        }
        String name = request.fileName().replaceFirst("(?<=.)\\.[^.]*$", "").trim();
        return name.substring(0, Math.min(name.length(), 200));
    }

    /** Keeps only characters that are harmless in storage keys and file paths. */
    static String safeName(String fileName) {
        String safe = fileName.replaceAll("[^A-Za-z0-9._-]", "_").replaceAll("\\.{2,}", ".");
        return safe.substring(Math.max(0, safe.length() - 100));
    }

    private static String unquote(String etag) {
        return etag.replace("\"", "");
    }
}
