package com.hetanshi.streamtube.api.auth;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class JdbcRefreshTokenStore implements RefreshTokenStore {

    private final JdbcClient jdbc;

    public JdbcRefreshTokenStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void save(String tokenHash, UUID userId, Duration ttl) {
        jdbc.sql("""
                INSERT INTO refresh_tokens (token_hash, user_id, expires_at)
                VALUES (:hash, :userId, now() + :seconds * INTERVAL '1 second')
                """)
                .param("hash", tokenHash)
                .param("userId", userId)
                .param("seconds", ttl.toSeconds())
                .update();
    }

    @Override
    public Optional<UUID> consume(String tokenHash) {
        return jdbc.sql("""
                DELETE FROM refresh_tokens
                WHERE token_hash = :hash AND expires_at > now()
                RETURNING user_id
                """)
                .param("hash", tokenHash)
                .query(UUID.class)
                .optional();
    }

    @Scheduled(fixedDelayString = "PT1H")
    void deleteExpired() {
        jdbc.sql("DELETE FROM refresh_tokens WHERE expires_at <= now()").update();
    }
}
