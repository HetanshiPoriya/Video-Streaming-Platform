package com.hetanshi.streamtube.api.auth;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

/** Keeps refresh tokens by hash. Hides the storage technology from the auth logic. */
public interface RefreshTokenStore {

    void save(String tokenHash, UUID userId, Duration ttl);

    /**
     * Removes the token and returns its owner. Atomic: when the same token is used twice
     * at once, only one caller gets a result.
     */
    Optional<UUID> consume(String tokenHash);
}
