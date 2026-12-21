package com.hetanshi.streamtube.api.upload;

import com.hetanshi.streamtube.api.upload.UploadDtos.UploadedPart;
import com.hetanshi.streamtube.api.video.Video;
import com.hetanshi.streamtube.common.storage.StorageProperties;
import java.util.List;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CompletedPart;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.NoSuchUploadException;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/** The S3 multipart calls behind an upload. */
@Component
class UploadStorage {

    private final S3Client s3;
    private final S3Presigner presigner;
    private final UploadProperties props;
    private final String bucket;

    UploadStorage(S3Client s3, S3Presigner presigner, StorageProperties storage, UploadProperties props) {
        this.s3 = s3;
        this.presigner = presigner;
        this.props = props;
        this.bucket = storage.rawBucket();
    }

    String start(String key, String contentType) {
        return s3.createMultipartUpload(r -> r.bucket(bucket).key(key).contentType(contentType)).uploadId();
    }

    /** The signed content length means storage refuses a part of any other size. */
    String presign(Video video, int partNumber) {
        return presigner.presignUploadPart(p -> p
                .signatureDuration(props.urlTtl())
                .uploadPartRequest(r -> r
                        .bucket(bucket)
                        .key(video.getRawKey())
                        .uploadId(video.getUploadId())
                        .partNumber(partNumber)
                        .contentLength(video.sizeOfPart(partNumber))))
                .url().toString();
    }

    List<UploadedPart> parts(Video video) {
        return s3.listPartsPaginator(r -> r
                        .bucket(bucket).key(video.getRawKey()).uploadId(video.getUploadId()))
                .parts().stream()
                .map(part -> new UploadedPart(part.partNumber(), part.eTag(), part.size()))
                .toList();
    }

    void complete(Video video, List<UploadedPart> parts) {
        List<CompletedPart> completed = parts.stream()
                .map(part -> CompletedPart.builder().partNumber(part.partNumber()).eTag(part.etag()).build())
                .toList();
        s3.completeMultipartUpload(r -> r
                .bucket(bucket)
                .key(video.getRawKey())
                .uploadId(video.getUploadId())
                .multipartUpload(m -> m.parts(completed)));
    }

    /** True when the parts were already joined, for example by a request whose response got lost. */
    boolean isAssembled(Video video) {
        try {
            return s3.headObject(r -> r.bucket(bucket).key(video.getRawKey())).contentLength() == video.getSizeBytes();
        } catch (NoSuchKeyException e) {
            return false;
        }
    }

    byte[] firstBytes(Video video, int count) {
        return s3.getObjectAsBytes(r -> r
                .bucket(bucket).key(video.getRawKey()).range("bytes=0-" + (count - 1))).asByteArray();
    }

    void abort(String key, String uploadId) {
        try {
            s3.abortMultipartUpload(r -> r.bucket(bucket).key(key).uploadId(uploadId));
        } catch (NoSuchUploadException e) {
            // Already gone, which is the goal.
        }
    }

    void delete(Video video) {
        s3.deleteObject(r -> r.bucket(bucket).key(video.getRawKey()));
    }
}
