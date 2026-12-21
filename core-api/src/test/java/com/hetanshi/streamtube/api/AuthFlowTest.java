package com.hetanshi.streamtube.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.hetanshi.streamtube.api.auth.RefreshTokenStore;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

class AuthFlowTest extends IntegrationTest {

    @Autowired
    JdbcClient jdbc;

    @Autowired
    RefreshTokenStore store;

    @Autowired
    JwtEncoder encoder;

    @Test
    void registerReturnsTokensThatWork() throws Exception {
        Account account = register();

        mvc.perform(get("/api/channels/me").header("Authorization", "Bearer " + account.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.handle").value("@" + account.handle()));
    }

    @Test
    void loginIgnoresEmailCase() throws Exception {
        Account account = register();

        post("/api/auth/login", login(account.email().toUpperCase(), "correct-horse"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.expiresIn").value(900));
    }

    @Test
    void wrongPasswordAndUnknownEmailLookTheSame() throws Exception {
        Account account = register();

        for (String email : List.of(account.email(), "nobody@example.com")) {
            post("/api/auth/login", login(email, "wrong-password"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
        }
    }

    @Test
    void duplicateEmailIsRejected() throws Exception {
        Account account = register();

        post("/api/auth/register", registration(account.email(), "another_handle"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EMAIL_TAKEN"));
    }

    @Test
    void invalidRegistrationListsTheBadFields() throws Exception {
        post("/api/auth/register", """
                {"email":"not-an-email","password":"short","handle":"no spaces","channelName":""}
                """)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.path").value("/api/auth/register"))
                .andExpect(result -> assertThat(result.getResponse().getContentAsString())
                        .contains("email:", "password:", "handle:", "channelName:"));
    }

    @Test
    void passwordOverBcryptByteLimitIsRejected() throws Exception {
        post("/api/auth/register", """
                {"email":"long@example.com","password":"%s","handle":"long_password","channelName":"X"}
                """.formatted("\u00e9".repeat(40)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    void refreshRotatesTheToken() throws Exception {
        Account account = register();

        String next = read(post("/api/auth/refresh", refreshBody(account.refreshToken()))
                .andExpect(status().isOk())).get("refreshToken").asString();

        assertThat(next).isNotEqualTo(account.refreshToken());
        post("/api/auth/refresh", refreshBody(account.refreshToken()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_REFRESH_TOKEN"));
        post("/api/auth/refresh", refreshBody(next)).andExpect(status().isOk());
    }

    @Test
    void refreshWorksWhileSendingAnExpiredAccessToken() throws Exception {
        Account account = register();
        String expired = "Bearer " + expiredAccessToken();

        mvc.perform(get("/api/channels/me").header("Authorization", expired))
                .andExpect(status().isUnauthorized());
        send(MockMvcRequestBuilders.post("/api/auth/refresh").header("Authorization", expired),
                refreshBody(account.refreshToken()))
                .andExpect(status().isOk());
    }

    @Test
    void logoutEndsTheSession() throws Exception {
        Account account = register();

        post("/api/auth/logout", refreshBody(account.refreshToken())).andExpect(status().isNoContent());
        post("/api/auth/refresh", refreshBody(account.refreshToken())).andExpect(status().isUnauthorized());
    }

    @Test
    void expiredRefreshTokenIsNotAccepted() throws Exception {
        register();
        String hash = "e".repeat(64);
        store.save(hash, anyUserId(), Duration.ZERO);

        assertThat(store.consume(hash)).isEmpty();
    }

    @Test
    void refreshTokenUsedConcurrentlySucceedsOnce() throws Exception {
        register();
        String hash = "c".repeat(64);
        store.save(hash, anyUserId(), Duration.ofMinutes(1));

        int winners = 0;
        try (var pool = Executors.newFixedThreadPool(8)) {
            List<Callable<Boolean>> attempts = IntStream.range(0, 50)
                    .<Callable<Boolean>>mapToObj(i -> () -> store.consume(hash).isPresent())
                    .toList();
            for (var attempt : pool.invokeAll(attempts)) {
                winners += attempt.get() ? 1 : 0;
            }
        }
        assertThat(winners).isEqualTo(1);
    }

    @Test
    void secretsAreNeverStoredInPlainText() throws Exception {
        Account account = register();

        String passwordHash = jdbc.sql("SELECT password_hash FROM users WHERE email = ?")
                .param(account.email()).query(String.class).single();
        long rawTokens = jdbc.sql("SELECT count(*) FROM refresh_tokens WHERE token_hash = ?")
                .param(account.refreshToken()).query(Long.class).single();

        assertThat(passwordHash).startsWith("$2").doesNotContain("correct-horse");
        assertThat(rawTokens).isZero();
    }

    private UUID anyUserId() {
        return jdbc.sql("SELECT id FROM users LIMIT 1").query(UUID.class).single();
    }

    private String expiredAccessToken() {
        Instant past = Instant.now().minus(Duration.ofHours(1));
        JwtClaimsSet claims = JwtClaimsSet.builder().issuer("streamtube").subject(UUID.randomUUID().toString())
                .issuedAt(past).expiresAt(past.plusSeconds(60)).claim("role", "USER").build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                .getTokenValue();
    }

    private static String login(String email, String password) {
        return "{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, password);
    }
}
