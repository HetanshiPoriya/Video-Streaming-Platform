package com.hetanshi.streamtube.api.channel;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Fields left out of the request stay unchanged. */
public record UpdateChannelRequest(
        @Size(max = 100) @Pattern(regexp = "(?s).*\\S.*", message = "must not be blank") String name,
        @Size(max = 5000) String description) {
}
