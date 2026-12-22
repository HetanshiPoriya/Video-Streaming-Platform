package com.hetanshi.streamtube.api.common;

import java.time.DateTimeException;
import java.time.Instant;
import java.util.UUID;

/**
 * Points at the last item of a page, and the next page starts right after it. Unlike a page number,
 * it stays correct when new items are added, and the database does not have to skip earlier pages.
 *
 * @param rank the first sort key for lists that are not sorted by time alone, otherwise 0
 */
public record PageCursor(long rank, Instant createdAt, UUID id) {

    private static final PageCursor NEWEST =
            new PageCursor(Long.MAX_VALUE, Instant.parse("9999-01-01T00:00:00Z"), new UUID(0, 0));
    private static final PageCursor OLDEST = new PageCursor(0, Instant.EPOCH, new UUID(0, 0));

    /** For lists that start with the newest or highest item. */
    public static PageCursor descending(String text) {
        return text == null ? NEWEST : parse(text);
    }

    /** For lists that start with the oldest item. */
    public static PageCursor ascending(String text) {
        return text == null ? OLDEST : parse(text);
    }

    private static PageCursor parse(String text) {
        String[] parts = text.split("_", 3);
        try {
            return new PageCursor(Long.parseLong(parts[0]), Instant.parse(parts[1]), UUID.fromString(parts[2]));
        } catch (DateTimeException | IllegalArgumentException | ArrayIndexOutOfBoundsException e) {
            throw ApiException.badRequest("INVALID_CURSOR", "The cursor is not valid");
        }
    }

    @Override
    public String toString() {
        return rank + "_" + createdAt + "_" + id;
    }
}
