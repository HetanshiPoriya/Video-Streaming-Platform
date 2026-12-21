package com.hetanshi.streamtube.api.video;

import com.hetanshi.streamtube.api.common.ApiException;
import com.hetanshi.streamtube.common.events.VideoReady;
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
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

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

    @Column(nullable = false)
    private short processingProgress;

    @Column(columnDefinition = "text")
    private String failureReason;

    @Column(precision = 10, scale = 2)
    private BigDecimal durationSec;
    private Integer sourceWidth;
    private Integer sourceHeight;

    /** Names of the available qualities, such as "720p". */
    @JdbcTypeCode(SqlTypes.JSON)
    private List<String> renditions;

    @Column(length = 500)
    private String hlsPrefix;
    @Column(length = 500)
    private String thumbnailKey;

    private Instant publishedAt;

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
        this.tags = normalize(tags);
    }

    /** Changes the given fields and leaves those that are null. */
    public void edit(String title, String description, Category category, Visibility visibility, Set<String> tags) {
        this.title = title == null ? this.title : title.trim();
        this.description = description == null ? this.description : description;
        this.category = category == null ? this.category : category;
        this.visibility = visibility == null ? this.visibility : visibility;
        if (tags != null) {
            this.tags.clear();
            this.tags.addAll(normalize(tags));
        }
        this.updatedAt = Instant.now();
        publishIfPublic();
    }

    private static Set<String> normalize(Set<String> tags) {
        return tags.stream().map(tag -> tag.trim().toLowerCase(Locale.ROOT))
                .collect(Collectors.toCollection(HashSet::new));
    }

    /** The publishing date is set once, even if the video is hidden and shown again later. */
    private void publishIfPublic() {
        if (status == VideoStatus.READY && visibility == Visibility.PUBLIC && publishedAt == null) {
            this.publishedAt = Instant.now();
        }
    }

    public void markDeleted() {
        moveTo(VideoStatus.DELETED);
    }

    /** True when anyone who has the link may watch the video. */
    public boolean isStreamable() {
        return status == VideoStatus.READY && visibility != Visibility.PRIVATE;
    }

    public void markUploaded() {
        moveTo(VideoStatus.UPLOADED);
    }

    public void markAborted(String reason) {
        moveTo(VideoStatus.ABORTED);
        this.failureReason = reason;
    }

    /** Returns false when the update is out of date and was ignored. */
    public boolean updateProgress(int percent) {
        if (!isInProcessing()) {
            return false;
        }
        startProcessing();
        this.processingProgress = (short) Math.clamp(percent, 0, 100);
        return true;
    }

    /** Returns false when the result was already recorded, or the video has been deleted since. */
    public boolean markReady(VideoReady result) {
        if (!isInProcessing()) {
            return false;
        }
        startProcessing();
        moveTo(VideoStatus.READY);
        this.processingProgress = 100;
        this.durationSec = BigDecimal.valueOf(result.durationSec()).setScale(2, RoundingMode.HALF_UP);
        this.sourceWidth = result.width();
        this.sourceHeight = result.height();
        this.renditions = List.copyOf(result.renditions());
        this.hlsPrefix = result.hlsPrefix();
        this.thumbnailKey = result.thumbnailKey();
        publishIfPublic();
        return true;
    }

    public boolean markFailed(String reason) {
        if (!isInProcessing()) {
            return false;
        }
        startProcessing();
        moveTo(VideoStatus.FAILED);
        this.failureReason = reason;
        return true;
    }

    /** Puts a failed video back in the queue. */
    public void retry() {
        moveTo(VideoStatus.UPLOADED);
        this.processingProgress = 0;
        this.failureReason = null;
    }

    private boolean isInProcessing() {
        return status == VideoStatus.UPLOADED || status == VideoStatus.PROCESSING;
    }

    /** Progress and results come from different topics, so a result can arrive before any progress. */
    private void startProcessing() {
        if (status == VideoStatus.UPLOADED) {
            moveTo(VideoStatus.PROCESSING);
        }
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

    public UUID getChannelId() {
        return channelId;
    }

    public String getTitle() {
        return title;
    }

    public String getDescription() {
        return description;
    }

    public Category getCategory() {
        return category;
    }

    public Set<String> getTags() {
        return tags;
    }

    public BigDecimal getDurationSec() {
        return durationSec;
    }

    public List<String> getRenditions() {
        return renditions;
    }

    public Instant getPublishedAt() {
        return publishedAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Visibility getVisibility() {
        return visibility;
    }

    public int getProcessingProgress() {
        return processingProgress;
    }

    public String getFailureReason() {
        return failureReason;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
