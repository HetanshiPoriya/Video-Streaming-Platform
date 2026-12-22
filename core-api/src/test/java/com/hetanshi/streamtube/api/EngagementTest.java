package com.hetanshi.streamtube.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.hetanshi.streamtube.api.engagement.ViewService;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.IntFunction;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.JsonNode;

class EngagementTest extends IntegrationTest {

    @Autowired
    ViewService views;

    private Account owner;
    private Account viewer;
    private UUID video;

    @BeforeEach
    void setUp() throws Exception {
        owner = register();
        viewer = register();
        video = video(owner, "PUBLIC", "READY");
    }

    // Views

    @Test
    void countsEachViewerOncePerHalfHour() throws Exception {
        view(as(viewer, viewRequest(video)));
        view(as(viewer, viewRequest(video)));
        view(guest("10.0.0.1", "Firefox"));
        view(guest("10.0.0.1", "Firefox"));
        view(guest("10.0.0.1", "Chrome"));
        view(guest("10.0.0.2", "Firefox"));
        assertThat(shownViews()).isEqualTo(4);

        jdbc.sql("UPDATE video_viewers SET last_counted = now() - INTERVAL '31 minutes' WHERE video_id = ?")
                .param(video).update();
        view(as(viewer, viewRequest(video)));
        assertThat(shownViews()).isEqualTo(5);
    }

    @Test
    void addsWaitingViewsInBatches() throws Exception {
        view(as(viewer, viewRequest(video)));
        view(guest("10.0.0.1", "Firefox"));
        assertThat(storedViews()).isZero();

        views.flush();
        assertThat(storedViews()).isEqualTo(2);
        assertThat(shownViews()).isEqualTo(2);

        views.flush();
        assertThat(storedViews()).isEqualTo(2);
    }

    @Test
    void noViewIsLostOrDoubledUnderLoad() throws Exception {
        // 40 guests who each report twice, while the batch job keeps running
        inParallel(100, i -> () -> {
            if (i % 5 == 4) {
                views.flush();
            } else {
                view(guest("10.1.0." + i % 40, "Firefox"));
            }
            return null;
        });
        long guests = IntStream.range(0, 100).filter(i -> i % 5 != 4).map(i -> i % 40).distinct().count();

        assertThat(shownViews()).isEqualTo(guests);
        views.flush();
        assertThat(storedViews()).isEqualTo(guests);
    }

    @Test
    void addressesOfGuestsAreNotStored() throws Exception {
        view(guest("10.9.8.7", "Firefox"));
        assertThat(jdbc.sql("SELECT viewer_key FROM video_viewers WHERE video_id = ?").param(video)
                .query(String.class).single()).startsWith("guest:").doesNotContain("10.9.8.7");
    }

    // Reactions

    @Test
    void changesAndRemovesAReaction() throws Exception {
        react(viewer, "LIKE").andExpect(status().isOk())
                .andExpect(jsonPath("$.likeCount").value(1)).andExpect(jsonPath("$.dislikeCount").value(0));
        react(owner, "LIKE").andExpect(jsonPath("$.likeCount").value(2));
        react(viewer, "DISLIKE")
                .andExpect(jsonPath("$.likeCount").value(1)).andExpect(jsonPath("$.dislikeCount").value(1));
        details(viewer).andExpect(jsonPath("$.myReaction").value("DISLIKE"));
        react(viewer, "NONE")
                .andExpect(jsonPath("$.likeCount").value(1)).andExpect(jsonPath("$.dislikeCount").value(0));
        react(viewer, "NONE").andExpect(jsonPath("$.dislikeCount").value(0));

        details(viewer).andExpect(jsonPath("$.myReaction").value("NONE"));
        mvc.perform(get("/api/videos/{id}", video)).andExpect(jsonPath("$.likeCount").value(1))
                .andExpect(jsonPath("$.myReaction").value("NONE"));
    }

    @Test
    void likingManyTimesAtOnceCountsOnce() throws Exception {
        inParallel(20, i -> () -> react(viewer, "LIKE").andExpect(status().isOk()));
        details(viewer).andExpect(jsonPath("$.likeCount").value(1));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"reaction\":\"LOVE\"}", "{\"reaction\":null}", "{}"})
    void refusesUnknownReactions(String body) throws Exception {
        send(as(viewer, put("/api/videos/{id}/reaction", video)), body).andExpect(status().isBadRequest());
    }

    // Subscriptions

    @Test
    void subscribingTwiceCountsOnce() throws Exception {
        inParallel(10, i -> () -> subscribe(viewer, owner).andExpect(status().isOk()));
        details(viewer).andExpect(jsonPath("$.channel.subscribed").value(true))
                .andExpect(jsonPath("$.channel.subscriberCount").value(1))
                .andExpect(jsonPath("$.mine").value(false));
        details(owner).andExpect(jsonPath("$.channel.subscribed").value(false))
                .andExpect(jsonPath("$.mine").value(true));

        for (int i = 0; i < 2; i++) {
            mvc.perform(as(viewer, delete("/api/channels/{handle}/subscribe", "@" + owner.handle())))
                    .andExpect(jsonPath("$.subscribed").value(false))
                    .andExpect(jsonPath("$.subscriberCount").value(0));
        }
    }

    @Test
    void editingAChannelKeepsItsSubscribers() throws Exception {
        subscribe(viewer, owner);
        send(as(owner, patch("/api/channels/me")), "{\"name\":\"Renamed\"}")
                .andExpect(jsonPath("$.subscriberCount").value(1));
        mvc.perform(get("/api/channels/{handle}", owner.handle())).andExpect(jsonPath("$.subscriberCount").value(1));
    }

    @Test
    void nobodySubscribesToThemselvesOrToNothing() throws Exception {
        subscribe(owner, owner).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("OWN_CHANNEL"));
        mvc.perform(as(viewer, MockMvcRequestBuilders.post("/api/channels/nobody_here/subscribe")))
                .andExpect(status().isNotFound());
    }

    // Comments

    @Test
    void repliesBelongToAComment() throws Exception {
        String comment = comment(viewer, "First!", null);
        String reply = comment(owner, " Thanks ", comment);

        comments("new", null, viewer).andExpect(jsonPath("$.comments.length()").value(1))
                .andExpect(jsonPath("$.comments[0].body").value("First!"))
                .andExpect(jsonPath("$.comments[0].authorHandle").value("@" + viewer.handle()))
                .andExpect(jsonPath("$.comments[0].mine").value(true))
                .andExpect(jsonPath("$.comments[0].editedAt").isEmpty())
                .andExpect(jsonPath("$.comments[0].replyCount").value(1));
        mvc.perform(get("/api/comments/{id}/replies", comment)).andExpect(status().isOk())
                .andExpect(jsonPath("$.comments[0].id").value(reply))
                .andExpect(jsonPath("$.comments[0].body").value("Thanks"))
                .andExpect(jsonPath("$.comments[0].mine").value(false));
        details(viewer).andExpect(jsonPath("$.commentCount").value(2));

        addComment(viewer, video, "Deeper", reply).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("NESTED_REPLY"));
        addComment(viewer, video(owner, "PUBLIC", "READY"), "Wrong video", comment).andExpect(status().isNotFound());
    }

    @ParameterizedTest
    @CsvSource({"new", "top"})
    void pagesDoNotSkipOrRepeatComments(String sort) throws Exception {
        // Many comments share a time and a like count, which is where paging usually goes wrong.
        jdbc.sql("""
                INSERT INTO comments (id, video_id, user_id, body, like_count, created_at)
                SELECT gen_random_uuid(), ?, u.id, 'c' || n, n % 3, TIMESTAMPTZ '2026-01-01' + n / 10 * INTERVAL '1 second'
                FROM users u, generate_series(1, 45) n WHERE u.email = ?
                """).params(video, viewer.email()).update();

        List<JsonNode> found = new ArrayList<>();
        String cursor = null;
        do {
            JsonNode page = read(comments(sort, cursor, viewer));
            page.get("comments").forEach(found::add);
            cursor = page.get("nextCursor").isNull() ? null : page.get("nextCursor").asString();
            if (found.size() == 20) {
                comment(viewer, "Added while reading", null); // must not shift the next page
            }
        } while (cursor != null);

        List<String> bodies = found.stream().map(c -> c.get("body").asString()).filter(b -> b.startsWith("c")).toList();
        assertThat(bodies).hasSize(45).doesNotHaveDuplicates();
        if (sort.equals("top")) {
            assertThat(found.stream().map(c -> -c.get("likeCount").asLong()).toList()).isSorted();
        } else {
            assertThat(found.stream().map(c -> c.get("createdAt").asString()).toList().reversed()).isSorted();
        }
    }

    @Test
    void repliesArePagedOldestFirst() throws Exception {
        String parent = comment(viewer, "Parent", null);
        jdbc.sql("""
                INSERT INTO comments (id, video_id, user_id, parent_id, body, created_at)
                SELECT gen_random_uuid(), ?, u.id, ?::uuid, n::text, TIMESTAMPTZ '2026-01-01' + n * INTERVAL '1 second'
                FROM users u, generate_series(1, 25) n WHERE u.email = ?
                """).params(video, parent, viewer.email()).update();

        JsonNode first = read(mvc.perform(get("/api/comments/{id}/replies", parent)));
        JsonNode second = read(mvc.perform(get("/api/comments/{id}/replies", parent)
                .param("cursor", first.get("nextCursor").asString())));
        assertThat(first.get("comments").get(0).get("body").asString()).isEqualTo("1");
        assertThat(second.get("comments").get(0).get("body").asString()).isEqualTo("21");
        assertThat(second.get("comments").size()).isEqualTo(5);
        assertThat(second.get("nextCursor").isNull()).isTrue();
    }

    @Test
    void onlyTheAuthorEdits() throws Exception {
        String comment = comment(viewer, "Tpyo", null);
        editComment(owner, comment, "Changed").andExpect(status().isForbidden());
        editComment(viewer, comment, "Typo").andExpect(status().isOk())
                .andExpect(jsonPath("$.body").value("Typo")).andExpect(jsonPath("$.editedAt").isNotEmpty());
        editComment(viewer, comment, "  ").andExpect(status().isBadRequest());
    }

    @Test
    void theAuthorOrTheVideoOwnerDeletes() throws Exception {
        String first = comment(viewer, "One", null);
        String second = comment(viewer, "Two", null);

        deleteComment(register(), first).andExpect(status().isForbidden());
        deleteComment(viewer, first).andExpect(status().isNoContent());
        deleteComment(viewer, first).andExpect(status().isNotFound());
        deleteComment(owner, second).andExpect(status().isNoContent());

        editComment(viewer, first, "Back").andExpect(status().isNotFound());
        comments("new", null, viewer).andExpect(jsonPath("$.comments.length()").value(0));
        details(viewer).andExpect(jsonPath("$.commentCount").value(0));
    }

    @Test
    void aDeletedCommentStaysAsAPlaceholderForItsReplies() throws Exception {
        String comment = comment(viewer, "Secret", null);
        String reply = comment(owner, "Reply", comment);
        deleteComment(viewer, comment).andExpect(status().isNoContent());

        comments("new", null, viewer).andExpect(jsonPath("$.comments[0].deleted").value(true))
                .andExpect(jsonPath("$.comments[0].body").isEmpty())
                .andExpect(jsonPath("$.comments[0].authorHandle").isEmpty());
        assertThat(jdbc.sql("SELECT body FROM comments WHERE id = ?::uuid").param(comment)
                .query(String.class).single()).isEmpty();
        mvc.perform(get("/api/comments/{id}/replies", comment)).andExpect(jsonPath("$.comments.length()").value(1));

        deleteComment(owner, reply).andExpect(status().isNoContent());
        comments("new", null, viewer).andExpect(jsonPath("$.comments.length()").value(0));
    }

    @Test
    void likingACommentManyTimesCountsOnce() throws Exception {
        String comment = comment(viewer, "Like me", null);
        inParallel(10, i -> () -> mvc.perform(as(owner, put("/api/comments/{id}/like", comment)))
                .andExpect(status().isOk()));
        comments("top", null, owner).andExpect(jsonPath("$.comments[0].likeCount").value(1))
                .andExpect(jsonPath("$.comments[0].likedByMe").value(true));
        for (int i = 0; i < 2; i++) {
            mvc.perform(as(owner, delete("/api/comments/{id}/like", comment)))
                    .andExpect(jsonPath("$.liked").value(false)).andExpect(jsonPath("$.likeCount").value(0));
        }
    }

    @Test
    void allowsFiveCommentsPerMinuteEvenInParallel() throws Exception {
        List<Integer> statuses = inParallel(12, i -> () -> addComment(viewer, video, "Spam " + i, null)
                .andReturn().getResponse().getStatus());
        assertThat(statuses).filteredOn(s -> s == 201).hasSize(5);
        assertThat(statuses).filteredOn(s -> s == 429).hasSize(7);
        details(viewer).andExpect(jsonPath("$.commentCount").value(5));

        addComment(owner, video, "Someone else", null).andExpect(status().isCreated());
        jdbc.sql("UPDATE comments SET created_at = created_at - INTERVAL '2 minutes' WHERE video_id = ?")
                .param(video).update();
        addComment(viewer, video, "Later", null).andExpect(status().isCreated());
    }

    @Test
    void refusesBadCommentsAndBadParameters() throws Exception {
        addComment(viewer, video, "   ", null).andExpect(status().isBadRequest());
        addComment(viewer, video, "x".repeat(2001), null).andExpect(status().isBadRequest());
        addComment(viewer, video, "x", UUID.randomUUID().toString()).andExpect(status().isNotFound());
        comments("best", null, viewer).andExpect(status().isBadRequest());
        comments("new", "nonsense", viewer).andExpect(status().isBadRequest());
    }

    // Access

    @Test
    void guestsCanReadButNotTakePart() throws Exception {
        String comment = comment(viewer, "Hello", null);
        mvc.perform(get("/api/videos/{id}/comments", video)).andExpect(status().isOk())
                .andExpect(jsonPath("$.comments[0].mine").value(false))
                .andExpect(jsonPath("$.comments[0].likedByMe").value(false));

        send(put("/api/videos/{id}/reaction", video), "{\"reaction\":\"LIKE\"}").andExpect(status().isUnauthorized());
        send(MockMvcRequestBuilders.post("/api/videos/{id}/comments", video), "{\"body\":\"Hi\"}")
                .andExpect(status().isUnauthorized());
        mvc.perform(put("/api/comments/{id}/like", comment)).andExpect(status().isUnauthorized());
        mvc.perform(delete("/api/comments/{id}", comment)).andExpect(status().isUnauthorized());
        mvc.perform(MockMvcRequestBuilders.post("/api/channels/{handle}/subscribe", owner.handle()))
                .andExpect(status().isUnauthorized());
    }

    @ParameterizedTest
    @CsvSource({"PRIVATE, READY", "PUBLIC, PROCESSING", "PUBLIC, DELETED"})
    void hiddenVideosLookMissing(String visibility, String status) throws Exception {
        String comment = comment(viewer, "Hello", null);
        jdbc.sql("UPDATE videos SET visibility = ?, status = ? WHERE id = ?")
                .params(visibility, status, video).update();

        mvc.perform(as(viewer, viewRequest(video))).andExpect(status().isNotFound());
        react(viewer, "LIKE").andExpect(status().isNotFound());
        comments("new", null, viewer).andExpect(status().isNotFound());
        addComment(viewer, video, "Hi", null).andExpect(status().isNotFound());
        mvc.perform(get("/api/comments/{id}/replies", comment)).andExpect(status().isNotFound());
        mvc.perform(as(viewer, put("/api/comments/{id}/like", comment))).andExpect(status().isNotFound());
    }

    /** Runs all tasks at the same time and fails if one of them fails. */
    private static <T> List<T> inParallel(int count, IntFunction<Callable<T>> task) throws Exception {
        try (ExecutorService threads = Executors.newFixedThreadPool(10)) {
            List<Callable<T>> tasks = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                tasks.add(task.apply(i));
            }
            List<T> results = new ArrayList<>();
            for (Future<T> future : threads.invokeAll(tasks)) {
                results.add(future.get());
            }
            return results;
        }
    }

    private static MockHttpServletRequestBuilder viewRequest(UUID id) {
        return MockMvcRequestBuilders.post("/api/videos/{id}/views", id);
    }

    private MockHttpServletRequestBuilder guest(String address, String browser) {
        return viewRequest(video).header("User-Agent", browser).with(request -> {
            request.setRemoteAddr(address);
            return request;
        });
    }

    private void view(MockHttpServletRequestBuilder request) throws Exception {
        mvc.perform(request).andExpect(status().isNoContent());
    }

    private long shownViews() throws Exception {
        return read(mvc.perform(get("/api/videos/{id}", video))).get("viewCount").asLong();
    }

    private long storedViews() {
        return jdbc.sql("SELECT view_count FROM videos WHERE id = ?").param(video).query(Long.class).single();
    }

    private ResultActions details(Account account) throws Exception {
        return mvc.perform(as(account, get("/api/videos/{id}", video)));
    }

    private ResultActions react(Account account, String reaction) throws Exception {
        return send(as(account, put("/api/videos/{id}/reaction", video)), "{\"reaction\":\"" + reaction + "\"}");
    }

    private ResultActions subscribe(Account account, Account channel) throws Exception {
        return mvc.perform(as(account,
                MockMvcRequestBuilders.post("/api/channels/{handle}/subscribe", channel.handle())));
    }

    private ResultActions comments(String sort, String cursor, Account reader) throws Exception {
        MockHttpServletRequestBuilder request = get("/api/videos/{id}/comments", video).param("sort", sort);
        return mvc.perform(as(reader, cursor == null ? request : request.param("cursor", cursor)));
    }

    private String comment(Account author, String body, String parentId) throws Exception {
        return read(addComment(author, video, body, parentId).andExpect(status().isCreated())).get("id").asString();
    }

    private ResultActions addComment(Account author, UUID videoId, String body, String parentId) throws Exception {
        return send(as(author, MockMvcRequestBuilders.post("/api/videos/{id}/comments", videoId)),
                "{\"body\":\"" + body + "\",\"parentId\":"
                + (parentId == null ? "null" : "\"" + parentId + "\"") + "}");
    }

    private ResultActions editComment(Account account, String id, String body) throws Exception {
        return send(as(account, patch("/api/comments/{id}", id)), "{\"body\":\"" + body + "\"}");
    }

    private ResultActions deleteComment(Account account, String id) throws Exception {
        return mvc.perform(as(account, delete("/api/comments/{id}", id)));
    }
}
