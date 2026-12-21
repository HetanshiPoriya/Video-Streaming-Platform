package com.hetanshi.streamtube.api.video;

import com.hetanshi.streamtube.api.common.ApiException;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

@Entity
@Table(name = "videos")
public class Video {

    @Id
    private UUID id;

    @Column(nullable = false, updatable = false)
    private UUID channelId;

    @Column(nullable = false, length = 200)
    private String title;

    @Column(columnDefinition = "text")
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(length = 30)
    private Category category;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private Visibility visibility;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 15)
    private VideoStatus status;

    @ElementCollection
    @CollectionTable(name = "video_tags", joinColumns = @JoinColumn(name = "video_id"))
    @Column(name = "tag", length = 50)
    private Set<String> tags = new HashSet<>();

    private String originalFileName;
    private Long sizeBytes;
    @Column(length = 500)
    private String rawKey;
    private String uploadId;
    private Long partSizeBytes;
    private Integer totalParts;

    @Column(columnDefinition = "text")
    private String failureReason;

    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Column(nullable = false)
    private Instant updatedAt = createdAt;

    @Version
    private Long version;

    protected Video() {
    }

    public static Video newUpload(UUID id, UUID channelId, String title, String fileName, long sizeBytes,
                                  String rawKey, String uploadId, long partSizeBytes) {
        Video video = new Video();
        video.id = id;
        video.channelId = channelId;
        video.title = title;
        video.visibility = Visibility.PRIVATE;
        video.status = VideoStatus.UPLOADING;
        video.originalFileName = fileName;
        video.sizeBytes = sizeBytes;
        video.rawKey = rawKey;
        video.uploadId = uploadId;
        video.partSizeBytes = partSizeBytes;
        video.totalParts = Math.toIntExact(Math.ceilDiv(sizeBytes, partSizeBytes));
        return video;
    }

    public void describe(String description, Category category, Visibility visibility, Set<String> tags) {
        this.description = description;
        this.category = category;
        this.visibility = visibility;
        this.tags = new HashSet<>(tags);
    }

    public void markUploaded() {
        moveTo(VideoStatus.UPLOADED);
    }

    public void markAborted(String reason) {
        moveTo(VideoStatus.ABORTED);
        this.failureReason = reason;
    }

    private void moveTo(VideoStatus next) {
        if (!status.canBecome(next)) {
            throw ApiException.conflict("INVALID_STATE", "Video is " + status + "; it cannot become " + next);
        }
        this.status = next;
        this.updatedAt = Instant.now();
    }

    public void requireUploading() {
        if (status != VideoStatus.UPLOADING) {
            throw ApiException.conflict("INVALID_STATE", "Video is " + status + "; the upload is closed");
        }
    }

    /** Every part has the full part size except the last, which holds the remainder. */
    public long sizeOfPart(int partNumber) {
        return partNumber < totalParts ? partSizeBytes : sizeBytes - (totalParts - 1) * partSizeBytes;
    }

    public UUID getId() {
        return id;
    }

    public VideoStatus getStatus() {
        return status;
    }

    public String getOriginalFileName() {
        return originalFileName;
    }

    public long getSizeBytes() {
        return sizeBytes;
    }

    public String getRawKey() {
        return rawKey;
    }

    public String getUploadId() {
        return uploadId;
    }

    public long getPartSizeBytes() {
        return partSizeBytes;
    }

    public int getTotalParts() {
        return totalParts;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
