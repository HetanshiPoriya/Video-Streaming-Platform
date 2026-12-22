package com.hetanshi.streamtube.api.engagement;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class CommentDtos {

    private CommentDtos() {
    }

    public enum CommentSort {
        NEW, TOP
    }

    /** @param parentId the comment being answered, or null for a comment on the video itself */
    public record NewCommentRequest(@NotBlank @Size(max = 2000) String body, UUID parentId) {
    }

    public record EditCommentRequest(@NotBlank @Size(max = 2000) String body) {
    }

    /**
     * A deleted comment stays in the list while it has replies, but without its text and author.
     *
     * @param mine whether the reader wrote it
     */
    public record CommentResponse(
            UUID id, UUID parentId, String body, String authorHandle, String authorName, boolean mine,
            long likeCount, boolean likedByMe, int replyCount, boolean deleted, Instant createdAt, Instant editedAt) {
    }

    /** @param nextCursor pass it back to get the next page; null on the last page */
    public record CommentPage(List<CommentResponse> comments, String nextCursor) {
    }

    public record CommentLikeResponse(boolean liked, long likeCount) {
    }
}
