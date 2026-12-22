package com.hetanshi.streamtube.api.video;

import com.hetanshi.streamtube.api.common.ApiException;
import com.hetanshi.streamtube.api.common.Signer;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Addresses that open a private video for a few hours. The token is part of the path instead of a query
 * parameter, because players find the segments relative to the playlist and would lose a parameter.
 */
@Component
public class PrivateLinks {

    private static final String PURPOSE = "playback";
    private static final Duration LIFETIME = Duration.ofHours(6);
    private static final Pattern TOKEN = Pattern.compile("(\\d{1,12})-([0-9a-f]{64})");

    private final Signer signer;

    public PrivateLinks(Signer signer) {
        this.signer = signer;
    }

    /** The folder with the video's files. It stays the same for an hour, so browsers can reuse what they loaded. */
    public String folder(UUID videoId) {
        return folder(videoId, Instant.now());
    }

    String folder(UUID videoId, Instant now) {
        long expires = now.truncatedTo(ChronoUnit.HOURS).plus(LIFETIME).plus(1, ChronoUnit.HOURS).getEpochSecond();
        return "/private/" + videoId + "/" + expires + "-" + signer.sign(PURPOSE, videoId + ":" + expires);
    }

    public void check(UUID videoId, String token) {
        Matcher parts = TOKEN.matcher(token);
        if (!parts.matches() || !signer.matches(PURPOSE, videoId + ":" + parts.group(1), parts.group(2))
                || Instant.now().getEpochSecond() >= Long.parseLong(parts.group(1))) {
            throw new ApiException(HttpStatus.FORBIDDEN, "INVALID_LINK", "This link is not valid or has expired");
        }
    }
}
