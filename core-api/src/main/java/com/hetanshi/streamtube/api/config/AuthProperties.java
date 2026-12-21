package com.hetanshi.streamtube.api.config;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("streamtube.auth")
public record AuthProperties(
        @NotNull @Size(min = 32, message = "must be at least 32 characters; set JWT_SECRET in .env")
        String jwtSecret,
        @NotBlank String issuer,
        @NotNull Duration accessTokenTtl,
        @NotNull Duration refreshTokenTtl) {

    /** Keeps the secret out of logs. */
    @Override
    public String toString() {
        return "AuthProperties[issuer=" + issuer + "]";
    }
}
