package com.hetanshi.streamtube.api.discovery;

import com.hetanshi.streamtube.api.discovery.DiscoveryDtos.SearchPage;
import com.hetanshi.streamtube.api.discovery.DiscoveryDtos.VideoCard;
import com.hetanshi.streamtube.api.video.Category;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Finds public videos by their words, or by similar spelling when no video contains the words. */
@Service
public class SearchService {

    private static final int PAGE_SIZE = 20;
    private static final int MAX_SUGGESTIONS = 8;

    /** From 0 to 1. Measured with common typos: "pyhton" and "python" reach 0.29, unrelated words rarely do. */
    private static final double SIMILARITY = 0.28;

    public enum Length {
        ANY("true"), SHORT("v.duration_sec < 240"), MEDIUM("v.duration_sec BETWEEN 240 AND 1200"),
        LONG("v.duration_sec > 1200");

        private final String condition;

        Length(String condition) {
            this.condition = condition;
        }
    }

    public enum Uploaded {
        ANY("true"),
        DAY("v.published_at > now() - INTERVAL '1 day'"),
        WEEK("v.published_at > now() - INTERVAL '7 days'"),
        MONTH("v.published_at > now() - INTERVAL '1 month'"),
        YEAR("v.published_at > now() - INTERVAL '1 year'");

        private final String condition;

        Uploaded(String condition) {
            this.condition = condition;
        }
    }

    public enum Sort {
        /** Popular videos rank a little higher. The logarithm keeps them from always winning. */
        RELEVANCE("relevance * (1 + 0.1 * ln(1 + v.view_count))"), NEWEST("v.published_at"), VIEWS("v.view_count");

        private final String key;

        Sort(String key) {
            this.key = key;
        }
    }

    public record Filters(Length length, Uploaded uploaded, Category category, Sort sort) {
    }

    private final JdbcClient jdbc;

    public SearchService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** @param page starts at 0 */
    @Transactional(readOnly = true)
    public SearchPage search(String text, Filters filters, int page) {
        boolean similar = !jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM video_search WHERE document @@ websearch_to_tsquery('english', ?))
                """).param(text).query(Boolean.class).single();
        if (similar) {
            jdbc.sql("SELECT set_config('pg_trgm.word_similarity_threshold', ?, true)")
                    .param(String.valueOf(SIMILARITY)).query(String.class).single();
        }
        String matches = similar
                // Of the similar ones, only those close to the best are worth showing.
                ? "SELECT video_id, relevance FROM (SELECT video_id, relevance, max(relevance) OVER () AS best"
                        + " FROM (SELECT video_id, word_similarity(lower(:text), spelling) AS relevance"
                        + " FROM video_search WHERE lower(:text) <% spelling) s) r WHERE relevance >= 0.9 * best"
                : "SELECT video_id, ts_rank(document, websearch_to_tsquery('english', :wanted)) AS relevance"
                        + " FROM video_search, websearch_to_tsquery('english', :text) query WHERE document @@ query";

        List<VideoCard> found = jdbc.sql("SELECT" + VideoCards.COLUMNS + "FROM (" + matches + ") m"
                        + " JOIN videos v ON v.id = m.video_id JOIN channels ch ON ch.id = v.channel_id"
                        + " WHERE " + filters.length().condition + " AND " + filters.uploaded().condition
                        + (filters.category() == null ? "" : " AND v.category = :category")
                        + " ORDER BY " + filters.sort().key + " DESC, v.id LIMIT :limit OFFSET :offset")
                .param("text", text)
                .param("wanted", text.replaceAll("(^|\\s)-\\S+", " ")) // PostgreSQL ranks nothing if a word is excluded
                .param("category", filters.category() == null ? "" : filters.category().name())
                .param("limit", PAGE_SIZE + 1).param("offset", page * PAGE_SIZE)
                .query(VideoCards::map).list();
        return new SearchPage(found.subList(0, Math.min(found.size(), PAGE_SIZE)), similar && !found.isEmpty(),
                found.size() > PAGE_SIZE);
    }

    /** Titles that contain words starting with what was typed, most viewed first. */
    @Transactional(readOnly = true)
    public List<String> suggest(String typed) {
        // Quoted, so characters with a meaning in the query language are only text.
        String query = Arrays.stream(typed.replaceAll("['\\\\]", " ").trim().split("\\s+"))
                .filter(word -> !word.isEmpty())
                .map(word -> "'" + word + "':*").collect(Collectors.joining(" & "));
        return jdbc.sql("""
                SELECT v.title FROM video_search s JOIN videos v ON v.id = s.video_id
                WHERE s.title_words @@ to_tsquery('simple', ?)
                GROUP BY v.title ORDER BY max(v.view_count) DESC, v.title LIMIT ?
                """).params(query, MAX_SUGGESTIONS).query(String.class).list();
    }
}
