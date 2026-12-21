package com.hetanshi.streamtube.common.error;

import java.time.Instant;

/** The single error shape returned by every endpoint. */
public record ApiError(Instant timestamp, int status, String code, String message, String path) {

    public static ApiError of(int status, String code, String message, String path) {
        return new ApiError(Instant.now(), status, code, message, path);
    }
}
