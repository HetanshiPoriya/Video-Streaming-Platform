package com.hetanshi.streamtube.api.auth;

import com.hetanshi.streamtube.api.channel.ChannelResponse;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public final class AuthDtos {

    private AuthDtos() {
    }

    public record RegisterRequest(
            @NotBlank @Email @Size(max = 255) String email,
            @NotBlank @Size(min = 8, max = 72) String password,
            @NotNull @Pattern(regexp = "@?[A-Za-z0-9_]{3,30}",
                    message = "must be 3-30 letters, digits or underscores") String handle,
            @NotBlank @Size(max = 100) String channelName) {
    }

    public record LoginRequest(@NotBlank String email, @NotBlank String password) {
    }

    public record RefreshRequest(@NotBlank String refreshToken) {
    }

    public record TokenResponse(String accessToken, String refreshToken, String tokenType, long expiresIn) {
    }

    public record RegisterResponse(ChannelResponse channel, TokenResponse tokens) {
    }
}
