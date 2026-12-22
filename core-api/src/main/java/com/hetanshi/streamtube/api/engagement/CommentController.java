package com.hetanshi.streamtube.api.engagement;

import com.hetanshi.streamtube.api.common.ApiException;
import com.hetanshi.streamtube.api.engagement.CommentDtos.CommentLikeResponse;
import com.hetanshi.streamtube.api.engagement.CommentDtos.CommentPage;
import com.hetanshi.streamtube.api.engagement.CommentDtos.CommentResponse;
import com.hetanshi.streamtube.api.engagement.CommentDtos.CommentSort;
import com.hetanshi.streamtube.api.engagement.CommentDtos.EditCommentRequest;
import com.hetanshi.streamtube.api.engagement.CommentDtos.NewCommentRequest;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Anyone can read comments, so the token may be missing on GET requests. */
@RestController
public class CommentController {

    private final CommentService comments;

    public CommentController(CommentService comments) {
        this.comments = comments;
    }

    @GetMapping("/api/videos/{id}/comments")
    public CommentPage ofVideo(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                               @RequestParam(defaultValue = "new") String sort,
                               @RequestParam(required = false) String cursor) {
        return comments.ofVideo(userId(jwt), id, switch (sort) {
            case "new" -> CommentSort.NEW;
            case "top" -> CommentSort.TOP;
            default -> throw ApiException.badRequest("INVALID_SORT", "sort must be new or top");
        }, cursor);
    }

    @PostMapping("/api/videos/{id}/comments")
    @ResponseStatus(HttpStatus.CREATED)
    public CommentResponse add(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                               @Valid @RequestBody NewCommentRequest request) {
        return comments.add(userId(jwt), id, request.body(), request.parentId());
    }

    @GetMapping("/api/comments/{id}/replies")
    public CommentPage replies(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                               @RequestParam(required = false) String cursor) {
        return comments.replies(userId(jwt), id, cursor);
    }

    @PatchMapping("/api/comments/{id}")
    public CommentResponse edit(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                                @Valid @RequestBody EditCommentRequest request) {
        return comments.edit(userId(jwt), id, request.body());
    }

    @DeleteMapping("/api/comments/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        comments.delete(userId(jwt), id);
    }

    @PutMapping("/api/comments/{id}/like")
    public CommentLikeResponse like(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return comments.like(userId(jwt), id, true);
    }

    @DeleteMapping("/api/comments/{id}/like")
    public CommentLikeResponse unlike(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return comments.like(userId(jwt), id, false);
    }

    private static UUID userId(Jwt jwt) {
        return jwt == null ? null : UUID.fromString(jwt.getSubject());
    }
}
