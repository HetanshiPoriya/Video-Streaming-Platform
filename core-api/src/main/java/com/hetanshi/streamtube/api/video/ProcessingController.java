package com.hetanshi.streamtube.api.video;

import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/videos/{id}/processing")
public class ProcessingController {

    private final ProcessingService processing;

    public ProcessingController(ProcessingService processing) {
        this.processing = processing;
    }

    @GetMapping
    public ProcessingStatus status(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return processing.status(UUID.fromString(jwt.getSubject()), id);
    }

    @PostMapping("/retry")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ProcessingStatus retry(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return processing.retry(UUID.fromString(jwt.getSubject()), id);
    }
}
