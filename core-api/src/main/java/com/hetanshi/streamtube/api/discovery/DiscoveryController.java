package com.hetanshi.streamtube.api.discovery;

import com.hetanshi.streamtube.api.common.ApiException;
import com.hetanshi.streamtube.api.discovery.DiscoveryDtos.FeedPage;
import com.hetanshi.streamtube.api.discovery.DiscoveryDtos.HistoryPage;
import com.hetanshi.streamtube.api.discovery.DiscoveryDtos.SearchPage;
import com.hetanshi.streamtube.api.discovery.DiscoveryDtos.Suggestions;
import com.hetanshi.streamtube.api.discovery.DiscoveryDtos.VideoList;
import com.hetanshi.streamtube.api.discovery.SearchService.Filters;
import com.hetanshi.streamtube.api.discovery.SearchService.Length;
import com.hetanshi.streamtube.api.discovery.SearchService.Sort;
import com.hetanshi.streamtube.api.discovery.SearchService.Uploaded;
import com.hetanshi.streamtube.api.video.Category;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Search, trending, the subscription feed, recommendations and the watch history. */
@RestController
public class DiscoveryController {

    private static final int MAX_TEXT = 100;
    private static final int MAX_PAGE = 49;

    private final SearchService search;
    private final TrendingService trending;
    private final FeedService feed;
    private final RecommendationService recommendations;
    private final HistoryService history;

    public DiscoveryController(SearchService search, TrendingService trending, FeedService feed,
                               RecommendationService recommendations, HistoryService history) {
        this.search = search;
        this.trending = trending;
        this.feed = feed;
        this.recommendations = recommendations;
        this.history = history;
    }

    /** Filter values are accepted in lower case, as in {@code ?duration=short&sort=newest}. */
    @GetMapping("/api/search")
    public SearchPage search(@RequestParam String q,
                             @RequestParam(defaultValue = "any") String duration,
                             @RequestParam(defaultValue = "any") String uploaded,
                             @RequestParam(required = false) Category category,
                             @RequestParam(defaultValue = "relevance") String sort,
                             @RequestParam(defaultValue = "0") int page) {
        if (page < 0 || page > MAX_PAGE) {
            throw ApiException.badRequest("INVALID_PAGE", "page must be between 0 and " + MAX_PAGE);
        }
        Filters filters = new Filters(option(Length.class, "duration", duration),
                option(Uploaded.class, "uploaded", uploaded), category, option(Sort.class, "sort", sort));
        return search.search(text(q), filters, page);
    }

    @GetMapping("/api/search/suggest")
    public Suggestions suggest(@RequestParam String q) {
        return new Suggestions(search.suggest(text(q)));
    }

    @GetMapping("/api/trending")
    public VideoList trending(@RequestParam(required = false) Category category) {
        return new VideoList(trending.list(category));
    }

    /** Works without signing in, so there may be no token. */
    @GetMapping("/api/videos/{id}/up-next")
    public VideoList upNext(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return new VideoList(recommendations.upNext(jwt == null ? null : userId(jwt), id));
    }

    @GetMapping("/api/feed")
    public FeedPage feed(@AuthenticationPrincipal Jwt jwt, @RequestParam(required = false) String cursor) {
        return feed.of(userId(jwt), cursor);
    }

    @GetMapping("/api/history")
    public HistoryPage history(@AuthenticationPrincipal Jwt jwt, @RequestParam(required = false) String cursor) {
        return history.of(userId(jwt), cursor);
    }

    @DeleteMapping("/api/history/{videoId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeFromHistory(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID videoId) {
        history.remove(userId(jwt), videoId);
    }

    private static String text(String q) {
        String text = q.replace('\0', ' ').trim();
        if (text.isEmpty() || text.length() > MAX_TEXT) {
            throw ApiException.badRequest("INVALID_QUERY", "q must have 1 to " + MAX_TEXT + " characters");
        }
        return text;
    }

    private static <E extends Enum<E>> E option(Class<E> type, String name, String value) {
        for (E option : type.getEnumConstants()) {
            if (option.name().equalsIgnoreCase(value)) {
                return option;
            }
        }
        throw ApiException.badRequest("INVALID_FILTER", "\"" + value + "\" is not a valid value for " + name);
    }

    private static UUID userId(Jwt jwt) {
        return UUID.fromString(jwt.getSubject());
    }
}
