package com.hetanshi.streamtube.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

class ChannelTest extends IntegrationTest {

    @Autowired
    JdbcClient jdbc;

    @Test
    void channelPageIsPublicAndHandleIsFlexible() throws Exception {
        String handle = register().handle();

        for (String variant : List.of(handle, "@" + handle, handle.toUpperCase())) {
            mvc.perform(get("/api/channels/{handle}", variant))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.name").value("My Channel"))
                    .andExpect(jsonPath("$.subscriberCount").value(0))
                    .andExpect(jsonPath("$.email").doesNotExist());
        }
    }

    @Test
    void unknownChannelIsNotFound() throws Exception {
        mvc.perform(get("/api/channels/nobody_here"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("CHANNEL_NOT_FOUND"));
    }

    @Test
    void takenHandleLeavesNoHalfCreatedUser() throws Exception {
        Account account = register();

        post("/api/auth/register", registration("orphan@example.com", account.handle().toUpperCase()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("HANDLE_TAKEN"));

        assertThat(jdbc.sql("SELECT count(*) FROM users WHERE email = 'orphan@example.com'")
                .query(Long.class).single()).isZero();
    }

    @Test
    void ownerCanUpdateOnlyTheFieldsSent() throws Exception {
        Account account = register();

        send(patch("/api/channels/me").header("Authorization", "Bearer " + account.accessToken()),
                "{\"description\":\"Cricket and code\"}")
                .andExpect(status().isOk());

        mvc.perform(get("/api/channels/" + account.handle()))
                .andExpect(jsonPath("$.description").value("Cricket and code"))
                .andExpect(jsonPath("$.name").value("My Channel"));
    }

    @Test
    void blankNameIsRejected() throws Exception {
        Account account = register();

        send(patch("/api/channels/me").header("Authorization", "Bearer " + account.accessToken()),
                "{\"name\":\"   \"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    void updatingWithoutATokenUsesTheStandardErrorFormat() throws Exception {
        send(patch("/api/channels/me"), "{\"name\":\"Hacked\"}")
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"))
                .andExpect(jsonPath("$.path").value("/api/channels/me"))
                .andExpect(jsonPath("$.timestamp").isString());
    }

    @Test
    void frameworkErrorsUseTheStandardErrorFormat() throws Exception {
        Account account = register();

        mvc.perform(delete("/api/channels/me").header("Authorization", "Bearer " + account.accessToken()))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"));
        post("/api/auth/login", "{broken")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
    }

    @Test
    void apiDocsArePublic() throws Exception {
        mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.info.title").value("StreamTube API"));
    }
}
