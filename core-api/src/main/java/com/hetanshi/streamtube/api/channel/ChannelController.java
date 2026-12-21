package com.hetanshi.streamtube.api.channel;

import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/channels")
public class ChannelController {

    private final ChannelService channels;

    public ChannelController(ChannelService channels) {
        this.channels = channels;
    }

    @GetMapping("/{handle}")
    public ChannelResponse get(@PathVariable String handle) {
        return channels.getByHandle(handle);
    }

    @GetMapping("/me")
    public ChannelResponse getMine(@AuthenticationPrincipal Jwt jwt) {
        return channels.getOwn(UUID.fromString(jwt.getSubject()));
    }

    @PatchMapping("/me")
    public ChannelResponse updateMine(@AuthenticationPrincipal Jwt jwt,
                                      @Valid @RequestBody UpdateChannelRequest request) {
        return channels.updateOwn(UUID.fromString(jwt.getSubject()), request);
    }
}
