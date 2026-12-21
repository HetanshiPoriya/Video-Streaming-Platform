package com.hetanshi.streamtube.api.auth;

import com.hetanshi.streamtube.api.auth.AuthDtos.LoginRequest;
import com.hetanshi.streamtube.api.auth.AuthDtos.RegisterRequest;
import com.hetanshi.streamtube.api.auth.AuthDtos.RegisterResponse;
import com.hetanshi.streamtube.api.auth.AuthDtos.TokenResponse;
import com.hetanshi.streamtube.api.channel.ChannelResponse;
import com.hetanshi.streamtube.api.channel.ChannelService;
import com.hetanshi.streamtube.api.common.ApiException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {

    private static final int BCRYPT_MAX_BYTES = 72;

    private final UserRepository users;
    private final ChannelService channels;
    private final TokenService tokens;
    private final PasswordEncoder passwords;
    private final String dummyHash;

    public AuthService(UserRepository users, ChannelService channels, TokenService tokens, PasswordEncoder passwords) {
        this.users = users;
        this.channels = channels;
        this.tokens = tokens;
        this.passwords = passwords;
        this.dummyHash = passwords.encode("no-such-user");
    }

    /** The user, their channel and the first refresh token are saved together or not at all. */
    @Transactional
    public RegisterResponse register(RegisterRequest request) {
        requireSupportedLength(request.password());
        String email = normalize(request.email());
        if (users.existsByEmail(email)) {
            throw ApiException.conflict("EMAIL_TAKEN", "An account with this email already exists");
        }
        User user = users.saveAndFlush(new User(email, passwords.encode(request.password())));
        ChannelResponse channel = channels.create(user.getId(), request.handle(), request.channelName());
        return new RegisterResponse(channel, tokens.issue(user));
    }

    public TokenResponse login(LoginRequest request) {
        User user = users.findByEmail(normalize(request.email())).orElse(null);
        // Always run BCrypt, so response time does not reveal which emails are registered.
        boolean matches = passwords.matches(request.password(), user == null ? dummyHash : user.getPasswordHash());
        if (user == null || !matches) {
            throw ApiException.unauthorized("INVALID_CREDENTIALS", "Email or password is incorrect");
        }
        return tokens.issue(user);
    }

    /** Rotation: the old refresh token stops working as soon as a new pair is issued. */
    @Transactional
    public TokenResponse refresh(String refreshToken) {
        User user = tokens.consumeRefreshToken(refreshToken)
                .flatMap(users::findById)
                .orElseThrow(() -> ApiException.unauthorized(
                        "INVALID_REFRESH_TOKEN", "Refresh token is invalid or expired"));
        return tokens.issue(user);
    }

    public void logout(String refreshToken) {
        tokens.consumeRefreshToken(refreshToken);
    }

    /** BCrypt cannot hash more than 72 bytes, and non-ASCII characters take several bytes each. */
    private static void requireSupportedLength(String password) {
        if (password.getBytes(StandardCharsets.UTF_8).length > BCRYPT_MAX_BYTES) {
            throw ApiException.badRequest("VALIDATION_FAILED", "password: is too long");
        }
    }

    private static String normalize(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }
}
