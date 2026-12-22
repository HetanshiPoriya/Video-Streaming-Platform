package com.hetanshi.streamtube.api.engagement;

import com.hetanshi.streamtube.api.engagement.ReactionService.Reaction;
import com.hetanshi.streamtube.api.engagement.ReactionService.ReactionResponse;
import com.hetanshi.streamtube.api.engagement.SubscriptionService.SubscriptionResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Views, reactions and subscriptions. */
@RestController
public class EngagementController {

    public record ReactionRequest(@NotNull Reaction reaction) {
    }

    private final ViewService views;
    private final ReactionService reactions;
    private final SubscriptionService subscriptions;

    public EngagementController(ViewService views, ReactionService reactions, SubscriptionService subscriptions) {
        this.views = views;
        this.reactions = reactions;
        this.subscriptions = subscriptions;
    }

    /** The player calls this after 30 seconds of watching. Guests count too. */
    @PostMapping("/api/videos/{id}/views")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void view(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, HttpServletRequest request) {
        views.count(jwt == null ? null : userId(jwt), request.getRemoteAddr(),
                request.getHeader(HttpHeaders.USER_AGENT), id);
    }

    @PutMapping("/api/videos/{id}/reaction")
    public ReactionResponse react(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                                  @Valid @RequestBody ReactionRequest request) {
        return reactions.react(userId(jwt), id, request.reaction());
    }

    @PostMapping("/api/channels/{handle}/subscribe")
    public SubscriptionResponse subscribe(@AuthenticationPrincipal Jwt jwt, @PathVariable String handle) {
        return subscriptions.subscribe(userId(jwt), handle);
    }

    @DeleteMapping("/api/channels/{handle}/subscribe")
    public SubscriptionResponse unsubscribe(@AuthenticationPrincipal Jwt jwt, @PathVariable String handle) {
        return subscriptions.unsubscribe(userId(jwt), handle);
    }

    private static UUID userId(Jwt jwt) {
        return UUID.fromString(jwt.getSubject());
    }
}
