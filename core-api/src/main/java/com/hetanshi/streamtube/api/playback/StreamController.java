package com.hetanshi.streamtube.api.playback;

import com.hetanshi.streamtube.api.common.ApiException;
import com.hetanshi.streamtube.api.video.VideoService;
import com.hetanshi.streamtube.common.storage.StorageProperties;
import java.time.Duration;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.S3Exception;

/**
 * Hands out playlists, segments and thumbnails. Nginx sits in front as a cache, so in production
 * each file is read here about once an hour, not once per viewer.
 */
@RestController
public class StreamController {

    /** The files never change, but a video can become private. Copies in caches then expire within the hour. */
    private static final CacheControl CACHE = CacheControl.maxAge(Duration.ofHours(1)).cachePublic();
    /** Only the viewer's own browser may keep these. */
    private static final CacheControl PRIVATE_CACHE = CacheControl.maxAge(Duration.ofHours(1)).cachePrivate();
    private static final Pattern SINGLE_RANGE = Pattern.compile("bytes=(\\d+-\\d*|-\\d+)");

    private final VideoService videos;
    private final S3Client s3;
    private final StorageProperties buckets;

    public StreamController(VideoService videos, S3Client s3, StorageProperties buckets) {
        this.videos = videos;
        this.s3 = s3;
        this.buckets = buckets;
    }

    @GetMapping("/stream/{id}/master.m3u8")
    public ResponseEntity<InputStreamResource> master(
            @PathVariable UUID id, @RequestHeader(name = HttpHeaders.RANGE, required = false) String range) {
        videos.requireStreamable(id);
        return file(buckets.processedBucket(), "videos/" + id + "/master.m3u8", range, CACHE);
    }

    /** The patterns allow only file names the worker creates, so nothing else in the bucket can be read. */
    @GetMapping("/stream/{id}/{quality:v[0-9]}/{file:index\\.m3u8|seg_[0-9]{3,6}\\.ts}")
    public ResponseEntity<InputStreamResource> segment(
            @PathVariable UUID id, @PathVariable String quality, @PathVariable String file,
            @RequestHeader(name = HttpHeaders.RANGE, required = false) String range) {
        videos.requireStreamable(id);
        return file(buckets.processedBucket(), "videos/" + id + "/" + quality + "/" + file, range, CACHE);
    }

    @GetMapping("/thumbs/{id}.jpg")
    public ResponseEntity<InputStreamResource> thumbnail(@PathVariable UUID id) {
        videos.requireStreamable(id);
        return file(buckets.thumbnailBucket(), "thumbs/" + id + ".jpg", null, CACHE);
    }

    @GetMapping("/private/{id}/{token}/master.m3u8")
    public ResponseEntity<InputStreamResource> privateMaster(
            @PathVariable UUID id, @PathVariable String token,
            @RequestHeader(name = HttpHeaders.RANGE, required = false) String range) {
        videos.requirePrivateLink(id, token);
        return file(buckets.processedBucket(), "videos/" + id + "/master.m3u8", range, PRIVATE_CACHE);
    }

    @GetMapping("/private/{id}/{token}/{quality:v[0-9]}/{file:index\\.m3u8|seg_[0-9]{3,6}\\.ts}")
    public ResponseEntity<InputStreamResource> privateSegment(
            @PathVariable UUID id, @PathVariable String token, @PathVariable String quality, @PathVariable String file,
            @RequestHeader(name = HttpHeaders.RANGE, required = false) String range) {
        videos.requirePrivateLink(id, token);
        return file(buckets.processedBucket(), "videos/" + id + "/" + quality + "/" + file, range, PRIVATE_CACHE);
    }

    @GetMapping("/private/{id}/{token}/thumb.jpg")
    public ResponseEntity<InputStreamResource> privateThumbnail(@PathVariable UUID id, @PathVariable String token) {
        videos.requirePrivateLink(id, token);
        return file(buckets.thumbnailBucket(), "thumbs/" + id + ".jpg", null, PRIVATE_CACHE);
    }

    /** The caller has already checked that the viewer may see the file. */
    private ResponseEntity<InputStreamResource> file(String bucket, String key, String range, CacheControl cache) {
        // A server may ignore a range it does not support and send the whole file.
        String part = range != null && SINGLE_RANGE.matcher(range).matches() ? range : null;
        ResponseInputStream<GetObjectResponse> content = open(bucket, key, part);
        GetObjectResponse object = content.response();
        var response = ResponseEntity.status(object.contentRange() == null ? HttpStatus.OK : HttpStatus.PARTIAL_CONTENT)
                .contentType(MediaType.parseMediaType(object.contentType()))
                .contentLength(object.contentLength())
                .cacheControl(cache)
                .header(HttpHeaders.ACCEPT_RANGES, "bytes");
        if (object.contentRange() != null) {
            response.header(HttpHeaders.CONTENT_RANGE, object.contentRange());
        }
        return response.body(new InputStreamResource(content));
    }

    private ResponseInputStream<GetObjectResponse> open(String bucket, String key, String range) {
        try {
            return s3.getObject(r -> r.bucket(bucket).key(key).range(range));
        } catch (NoSuchKeyException e) {
            throw ApiException.notFound("FILE_NOT_FOUND", "This part of the video does not exist");
        } catch (S3Exception e) {
            if (e.statusCode() == HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE.value()) {
                throw new ApiException(HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE, "INVALID_RANGE",
                        "The requested range is outside the file");
            }
            throw e;
        }
    }
}
