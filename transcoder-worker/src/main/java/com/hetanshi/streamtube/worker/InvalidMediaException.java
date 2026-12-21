package com.hetanshi.streamtube.worker;

/** The file itself is the problem, so trying again cannot help. The message is shown to the uploader. */
public class InvalidMediaException extends RuntimeException {

    public InvalidMediaException(String message) {
        super(message);
    }
}
