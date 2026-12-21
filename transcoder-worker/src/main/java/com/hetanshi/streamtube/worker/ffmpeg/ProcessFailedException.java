package com.hetanshi.streamtube.worker.ffmpeg;

/** An external program failed or was stopped. */
public class ProcessFailedException extends RuntimeException {

    public ProcessFailedException(String message) {
        super(message);
    }
}
