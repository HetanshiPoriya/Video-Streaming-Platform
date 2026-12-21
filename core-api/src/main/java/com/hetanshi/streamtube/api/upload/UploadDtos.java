package com.hetanshi.streamtube.api.upload;

import com.hetanshi.streamtube.api.video.Category;
import com.hetanshi.streamtube.api.video.VideoStatus;
import com.hetanshi.streamtube.api.video.Visibility;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public final class UploadDtos {

    private UploadDtos() {
    }

    /** Only the file details are required; the rest can be filled in later. */
    public record InitUploadRequest(
            @NotBlank @Size(max = 255) String fileName,
            @Positive long sizeBytes,
            @NotNull @Pattern(regexp = "video/[A-Za-z0-9.+-]{1,100}", message = "must be a video type")
            String contentType,
            @Size(max = 200) String title,
            @Size(max = 5000) String description,
            Category category,
            Visibility visibility,
            @Size(max = 15) Set<@NotBlank @Size(max = 50) String> tags) {
    }

    public record InitUploadResponse(UUID videoId, String uploadId, long partSize, int totalParts) {
    }

    public record PartUrlsRequest(@NotEmpty @Size(max = 100) Set<@NotNull @Positive Integer> partNumbers) {
    }

    public record PartUrl(int partNumber, String url) {
    }

    public record UploadedPart(int partNumber, String etag, long sizeBytes) {
    }

    public record UploadStatusResponse(
            UUID videoId, String fileName, long sizeBytes, long partSize, int totalParts,
            List<UploadedPart> uploadedParts) {
    }

    public record CompletedPartRequest(@NotNull @Positive Integer partNumber, @NotBlank String etag) {
    }

    public record CompleteUploadRequest(@NotEmpty @Size(max = 10_000) List<@NotNull @Valid CompletedPartRequest> parts) {
    }

    public record CompleteUploadResponse(UUID videoId, VideoStatus status) {
    }
}
