package com.hetanshi.streamtube.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.hetanshi.streamtube.api.discovery.TrendingService;
import com.hetanshi.streamtube.api.engagement.ViewService;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.JsonNode;

class DiscoveryTest extends IntegrationTest {

    @Autowired
    ViewService views;
    @Autowired
    TrendingService trending;

    private Account owner;
    private Account viewer;

    @BeforeEach
    void setUp() throws Exception {
        jdbc.sql("DELETE FROM videos").update(); // lists show the videos of everyone, so other tests would interfere
        owner = register();
        viewer = register();
    }

    // Search

    @Test
    void findsOtherFormsOfAWordAndRanksTitlesFirst() throws Exception {
        UUID inDescription = published("Holiday", 0);
        edit(inDescription, "{\"description\":\"We also went running\"}");
        UUID inTags = published("Morning", 0);
        edit(inTags, "{\"tags\":[\"running\"]}");
        UUID inTitle = published("How to run faster", 0);
        published("Cooking rice", 0);

        assertThat(search("runs")).containsExactly(inTitle, inTags, inDescription);
        assertThat(search("run faster")).containsExactly(inTitle);
        assertThat(search("\"run faster\"")).containsExactly(inTitle);
        assertThat(search("run -faster")).containsExactly(inTags, inDescription);
    }

    @ParameterizedTest
    @ValueSource(strings = {"crciket", "criket", "Cricket highlihgts", "crickett", "highlihgts"})
    void forgivesTypos(String typed) throws Exception {
        UUID cricket = published("Cricket highlights", 0);
        published("Guitar lesson", 0);
        published("Critical thinking", 0);

        JsonNode page = read(mvc.perform(get("/api/search").param("q", typed)));
        assertThat(ids(page.get("videos"))).containsExactly(cricket);
        assertThat(page.get("similar").asBoolean()).isTrue();
    }

    @Test
    void aCorrectedWordFindsEveryVideoWithIt() throws Exception {
        UUID train = published("Mountain train", 0);
        UUID city = published("City near the mountain", 0);
        published("Fountain pens", 0);
        assertThat(search("montain")).containsExactlyInAnyOrder(train, city);
        assertThat(search("montain xqzwv")).containsExactlyInAnyOrder(train, city); // nothing resembles the second
        assertThat(search("the montain cty")).containsExactly(city);
    }

    @Test
    void videosWithSomeOfTheWordsAreShownIfNoneHasAll() throws Exception {
        UUID chess = published("Chess openings", 0);
        UUID yoga = published("Yoga at home", 0);
        published("Cooking rice", 0);
        assertThat(search("chess yoga")).containsExactlyInAnyOrder(chess, yoga);
        assertThat(search("chess -openings")).doesNotContain(yoga);
    }

    @Test
    void wordsOfDeletedVideosAreNotUsedForCorrections() throws Exception {
        UUID gone = published("Crickett", 0);
        UUID cricket = published("Cricket", 0);
        jdbc.sql("UPDATE videos SET visibility = 'PRIVATE' WHERE id = ?").param(gone).update();
        assertThat(search("crickettt")).containsExactly(cricket);
    }

    @Test
    void popularVideosRankHigherAmongEqualMatches() throws Exception {
        UUID unknown = published("Java course", 0);
        UUID popular = published("Java course", 100_000);
        assertThat(search("java")).containsExactly(popular, unknown);
    }

    @Test
    void filtersAndSorts() throws Exception {
        UUID small = published("Java basics", 5);
        UUID large = published("Java in depth", 1);
        jdbc.sql("UPDATE videos SET duration_sec = 3000, category = 'EDUCATION', published_at = now() - INTERVAL '3 days'"
                + " WHERE id = ?").param(large).update();

        assertThat(search("java", "duration", "short")).containsExactly(small);
        assertThat(search("java", "duration", "long")).containsExactly(large);
        assertThat(search("java", "duration", "medium")).isEmpty();
        assertThat(search("java", "uploaded", "day")).containsExactly(small);
        assertThat(search("java", "uploaded", "week")).hasSize(2);
        assertThat(search("java", "category", "EDUCATION")).containsExactly(large);
        assertThat(search("java", "sort", "newest")).containsExactly(small, large);
        assertThat(search("java", "sort", "views")).containsExactly(small, large);
    }

    @Test
    void searchPagesDoNotOverlap() throws Exception {
        for (int i = 0; i < 25; i++) {
            published("Same title", 0);
        }
        JsonNode first = read(mvc.perform(get("/api/search").param("q", "title")));
        JsonNode second = read(mvc.perform(get("/api/search").param("q", "title").param("page", "1")));
        assertThat(first.get("hasMore").asBoolean()).isTrue();
        assertThat(second.get("hasMore").asBoolean()).isFalse();
        List<UUID> all = new ArrayList<>(ids(first.get("videos")));
        all.addAll(ids(second.get("videos")));
        assertThat(all).hasSize(25).doesNotHaveDuplicates();
    }

    @Test
    void theIndexFollowsEveryChange() throws Exception {
        UUID id = published("Oldname", 0);
        edit(id, "{\"title\":\"Zebra\",\"tags\":[\"stripes\"]}");
        assertThat(search("oldname")).isEmpty();
        assertThat(search("zebra")).containsExactly(id);
        assertThat(search("stripes")).containsExactly(id);

        edit(id, "{\"tags\":[]}");
        assertThat(search("stripes")).isEmpty();
        send(as(owner, patch("/api/channels/me")), "{\"name\":\"Wildlife\"}").andExpect(status().isOk());
        assertThat(search("wildlife")).containsExactly(id);

        for (String visibility : List.of("UNLISTED", "PRIVATE")) {
            edit(id, "{\"visibility\":\"" + visibility + "\"}");
            assertThat(search("zebra")).isEmpty();
        }
        edit(id, "{\"visibility\":\"PUBLIC\"}");
        assertThat(search("zebra")).containsExactly(id);
        mvc.perform(as(owner, delete("/api/videos/{id}", id))).andExpect(status().isNoContent());
        assertThat(search("zebra")).isEmpty();
    }

    @Test
    void suggestsTitlesWhileTyping() throws Exception {
        published("Cricket highlights", 1);
        published("Cricket highlights", 2);
        published("The best cricket catches", 50);
        published("Node.js for beginners", 0);
        edit(published("Crime story", 0), "{\"visibility\":\"UNLISTED\"}");

        assertThat(suggest("cri")).containsExactly("The best cricket catches", "Cricket highlights");
        assertThat(suggest("cricket hi")).containsExactly("Cricket highlights");
        assertThat(suggest("node")).containsExactly("Node.js for beginners");
        assertThat(suggest("node.js")).containsExactly("Node.js for beginners");
        assertThat(suggest("xyz")).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"'", "\\", "a' | 'b", "!!! &", ":*", "\"", "<->", "%", "-", "नमस्ते", "a\u0000b", "((("})
    void anyTextIsASafeQuery(String text) throws Exception {
        published("Some video", 0);
        mvc.perform(get("/api/search").param("q", text)).andExpect(status().isOk());
        mvc.perform(get("/api/search/suggest").param("q", text)).andExpect(status().isOk());
    }

    @ParameterizedTest
    @CsvSource({"q, ''", "duration, huge", "uploaded, never", "sort, best", "category, CATS", "page, -1", "page, 50"})
    void refusesBadParameters(String name, String value) throws Exception {
        MockHttpServletRequestBuilder request = get("/api/search").param(name, value);
        mvc.perform(name.equals("q") ? request : request.param("q", "java")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/search").param("q", "x".repeat(101))).andExpect(status().isBadRequest());
    }

    // Trending

    @Test
    void recentViewsCountMoreThanOldOnes() throws Exception {
        UUID quiet = published("Quiet", 1_000_000);
        UUID yesterday = published("Yesterday", 0);
        UUID now = published("Now", 0);
        hourlyViews(yesterday, 20, 50); // 50 * 0.9^20 is about 6
        hourlyViews(now, 0, 10);
        trending.refresh();
        assertThat(trendingIds(null)).containsExactly(now, yesterday, quiet);

        jdbc.sql("UPDATE hourly_views SET hour = hour - INTERVAL '25 hours'").update();
        jdbc.sql("UPDATE videos SET published_at = now() WHERE id = ?").param(quiet).update();
        trending.refresh();
        assertThat(trendingIds(null)).first().isEqualTo(quiet); // nothing is trending, so the newest comes first
        assertThat(jdbc.sql("SELECT count(*) FROM hourly_views").query(Integer.class).single()).isZero();
    }

    @Test
    void realViewsLikesAndCommentsMakeAVideoTrend() throws Exception {
        UUID liked = published("Liked", 0);
        UUID viewed = published("Viewed", 0);
        published("Newest", 0);
        mvc.perform(as(viewer, MockMvcRequestBuilders.post("/api/videos/{id}/views", viewed)));
        mvc.perform(as(owner, MockMvcRequestBuilders.post("/api/videos/{id}/views", viewed)));
        send(as(viewer, put("/api/videos/{id}/reaction", liked)), "{\"reaction\":\"LIKE\"}");
        for (int i = 0; i < 4; i++) { // counts once
            send(as(viewer, MockMvcRequestBuilders.post("/api/videos/{id}/comments", liked)), "{\"body\":\"Hi\"}");
        }
        views.flush();
        trending.refresh();
        assertThat(trendingIds(null).subList(0, 2)).containsExactly(viewed, liked);
    }

    @Test
    void trendingShowsOnlyPublicVideosOfTheCategory() throws Exception {
        UUID music = published("Song", 0);
        jdbc.sql("UPDATE videos SET category = 'MUSIC' WHERE id = ?").param(music).update();
        UUID hidden = published("Hidden", 0);
        hourlyViews(hidden, 0, 100);
        trending.refresh();
        assertThat(trendingIds(null)).contains(hidden);

        edit(hidden, "{\"visibility\":\"PRIVATE\"}"); // disappears at once, not at the next refresh
        assertThat(trendingIds(null)).containsExactly(music);
        assertThat(trendingIds("MUSIC")).containsExactly(music);
        assertThat(trendingIds("NEWS")).isEmpty();
    }

    // Feed

    @Test
    void theFeedShowsFollowedChannelsPageByPage() throws Exception {
        List<UUID> expected = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            expected.addFirst(published("Video " + i, 0));
        }
        video(owner, "UNLISTED", "READY");
        assertThat(ids(read(mvc.perform(as(viewer, get("/api/feed")))).get("videos"))).isEmpty();
        mvc.perform(as(viewer, MockMvcRequestBuilders.post("/api/channels/{handle}/subscribe", owner.handle())));

        JsonNode first = read(mvc.perform(as(viewer, get("/api/feed"))));
        published("Added while reading", 0);
        JsonNode second = read(mvc.perform(as(viewer, get("/api/feed")
                .param("cursor", first.get("nextCursor").asString()))));
        List<UUID> all = new ArrayList<>(ids(first.get("videos")));
        all.addAll(ids(second.get("videos")));
        assertThat(all).isEqualTo(expected);
        assertThat(second.get("nextCursor").isNull()).isTrue();
    }

    // History

    @Test
    void theHistoryShowsTheLastWatchedFirst() throws Exception {
        UUID first = published("First", 0);
        UUID second = published("Second", 0);
        watch(viewer, first);
        watch(viewer, second);
        watch(viewer, first);

        mvc.perform(as(viewer, get("/api/history"))).andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].video.id").value(first.toString()))
                .andExpect(jsonPath("$.items[0].positionSec").value(50));
        mvc.perform(as(owner, get("/api/history"))).andExpect(jsonPath("$.items.length()").value(0));

        mvc.perform(as(owner, delete("/api/history/{id}", first))).andExpect(status().isNoContent());
        mvc.perform(as(viewer, delete("/api/history/{id}", first))).andExpect(status().isNoContent());
        edit(second, "{\"visibility\":\"PRIVATE\"}");
        mvc.perform(as(viewer, get("/api/history"))).andExpect(jsonPath("$.items.length()").value(0));
        mvc.perform(as(viewer, get("/api/videos/{id}", first))).andExpect(jsonPath("$.resumeAt").isEmpty());
    }

    // Up next

    @Test
    void recommendsWhatOthersWatchedThenWhatIsAlike() throws Exception {
        UUID current = published("Java streams", 0);
        UUID alike = published("Java records", 0);
        UUID watchedTogether = published("Baking bread", 0);
        UUID unrelated = published("Fishing", 0);
        for (int i = 0; i < 2; i++) {
            Account fan = register();
            watch(fan, current);
            watch(fan, watchedTogether);
        }
        assertThat(upNext(viewer, current).subList(0, 2)).containsExactly(watchedTogether, alike);
        assertThat(upNext(null, current)).contains(unrelated).doesNotContain(current);

        watch(viewer, watchedTogether); // already seen
        assertThat(upNext(viewer, current)).first().isEqualTo(alike);
        edit(alike, "{\"visibility\":\"PRIVATE\"}");
        assertThat(upNext(viewer, current)).containsExactly(unrelated);
    }

    @Test
    void recommendationsSurviveOddTitles() throws Exception {
        published("Other", 0);
        assertThat(upNext(null, published("it's C:\\temp\\x '' | & !", 0))).hasSize(1);
        assertThat(upNext(null, published("!!!", 0))).hasSize(2);
        assertThat(upNext(owner, video(owner, "PRIVATE", "READY"))).hasSize(3);
        mvc.perform(get("/api/videos/{id}/up-next", video(owner, "PRIVATE", "READY"))).andExpect(status().isNotFound());
    }

    @Test
    void personalListsNeedAnAccount() throws Exception {
        mvc.perform(get("/api/feed")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/history")).andExpect(status().isUnauthorized());
        mvc.perform(delete("/api/history/{id}", UUID.randomUUID())).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/trending")).andExpect(status().isOk());
    }

    private UUID published(String title, long viewCount) {
        UUID id = video(owner, "PUBLIC", "READY");
        jdbc.sql("UPDATE videos SET title = ?, view_count = ?, published_at = clock_timestamp() WHERE id = ?")
                .params(title, viewCount, id).update();
        return id;
    }

    private void edit(UUID id, String body) throws Exception {
        send(as(owner, patch("/api/videos/{id}", id)), body).andExpect(status().isOk());
    }

    private void watch(Account account, UUID id) throws Exception {
        send(as(account, put("/api/videos/{id}/progress", id)), "{\"positionSec\":50}").andExpect(status().isNoContent());
    }

    private void hourlyViews(UUID id, int hoursAgo, int count) {
        jdbc.sql("INSERT INTO hourly_views (video_id, hour, views) VALUES (?, now() - ? * INTERVAL '1 hour', ?)")
                .params(id, hoursAgo, count).update();
    }

    private List<UUID> search(String text, String... filter) throws Exception {
        MockHttpServletRequestBuilder request = get("/api/search").param("q", text);
        for (int i = 0; i < filter.length; i += 2) {
            request.param(filter[i], filter[i + 1]);
        }
        return ids(read(mvc.perform(request).andExpect(status().isOk())).get("videos"));
    }

    private List<String> suggest(String typed) throws Exception {
        List<String> found = new ArrayList<>();
        read(mvc.perform(get("/api/search/suggest").param("q", typed))).get("suggestions")
                .forEach(title -> found.add(title.asString()));
        return found;
    }

    private List<UUID> trendingIds(String category) throws Exception {
        MockHttpServletRequestBuilder request = get("/api/trending");
        return ids(read(mvc.perform(category == null ? request : request.param("category", category))).get("videos"));
    }

    private List<UUID> upNext(Account account, UUID id) throws Exception {
        MockHttpServletRequestBuilder request = get("/api/videos/{id}/up-next", id);
        return ids(read(mvc.perform(account == null ? request : as(account, request)).andExpect(status().isOk()))
                .get("videos"));
    }

    private static List<UUID> ids(JsonNode videos) {
        List<UUID> found = new ArrayList<>();
        videos.forEach(video -> found.add(UUID.fromString(video.get("id").asString())));
        return found;
    }
}
