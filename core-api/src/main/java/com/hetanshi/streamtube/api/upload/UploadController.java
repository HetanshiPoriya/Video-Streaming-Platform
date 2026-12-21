package com.hetanshi.streamtube.api.upload;

import com.hetanshi.streamtube.api.upload.UploadDtos.CompleteUploadRequest;
import com.hetanshi.streamtube.api.upload.UploadDtos.CompleteUploadResponse;
import com.hetanshi.streamtube.api.upload.UploadDtos.InitUploadRequest;
import com.hetanshi.streamtube.api.upload.UploadDtos.InitUploadResponse;
import com.hetanshi.streamtube.api.upload.UploadDtos.PartUrl;
import com.hetanshi.streamtube.api.upload.UploadDtos.PartUrlsRequest;
import com.hetanshi.streamtube.api.upload.UploadDtos.UploadStatusResponse;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/videos")
public class UploadController {

    private final UploadService uploads;

    public UploadController(UploadService uploads) {
        this.uploads = uploads;
    }

    @PostMapping("/uploads")
    @ResponseStatus(HttpStatus.CREATED)
    public InitUploadResponse start(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody InitUploadRequest request) {
        return uploads.start(userId(jwt), request);
    }

    @PostMapping("/{id}/uploads/parts/urls")
    public List<PartUrl> partUrls(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                                  @Valid @RequestBody PartUrlsRequest request) {
        return uploads.presignParts(userId(jwt), id, request.partNumbers());
    }

    @GetMapping("/{id}/uploads/status")
    public UploadStatusResponse status(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return uploads.status(userId(jwt), id);
    }

    @PostMapping("/{id}/uploads/complete")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public CompleteUploadResponse complete(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                                           @Valid @RequestBody CompleteUploadRequest request) {
        return new CompleteUploadResponse(id, uploads.complete(userId(jwt), id, request.parts()));
    }

    @DeleteMapping("/{id}/uploads")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancel(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        uploads.cancel(userId(jwt), id);
    }

    private static UUID userId(Jwt jwt) {
        return UUID.fromString(jwt.getSubject());
    }
}
