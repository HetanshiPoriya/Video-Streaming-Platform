-- Every word that occurs in the search index. A misspelled word is compared with these instead of with
-- every video. Words of videos that are gone may stay: the search only uses words that still find something.
CREATE TABLE search_words (
  word TEXT PRIMARY KEY
);

INSERT INTO search_words
SELECT DISTINCT word FROM video_search, unnest(tsvector_to_array(to_tsvector('simple', spelling))) word
WHERE word ~ '[[:alpha:]]' AND length(word) <= 50;

CREATE INDEX idx_search_words ON search_words USING GIN (word gin_trgm_ops);

DROP INDEX idx_search_spelling;
ALTER TABLE video_search DROP COLUMN spelling;

CREATE OR REPLACE FUNCTION refresh_video_search(changed UUID) RETURNS void LANGUAGE plpgsql AS $$
BEGIN
  DELETE FROM video_search WHERE video_id = changed;
  INSERT INTO video_search (video_id, document, title_words)
  SELECT v.id,
         setweight(to_tsvector('english', v.title), 'A')
           || setweight(to_tsvector('english', t.tags || ' ' || c.name), 'B')
           || setweight(to_tsvector('english', COALESCE(v.description, '')), 'D'),
         to_tsvector('simple', v.title)
  FROM videos v
  JOIN channels c ON c.id = v.channel_id
  CROSS JOIN LATERAL (SELECT COALESCE(string_agg(tag, ' '), '') AS tags FROM video_tags WHERE video_id = v.id) t
  WHERE v.id = changed AND v.status = 'READY' AND v.visibility = 'PUBLIC'
  ON CONFLICT (video_id) DO UPDATE  -- two changes at the same moment
    SET document = EXCLUDED.document, title_words = EXCLUDED.title_words;

  INSERT INTO search_words
  SELECT found.word FROM videos v
  JOIN channels c ON c.id = v.channel_id
  CROSS JOIN LATERAL (SELECT COALESCE(string_agg(tag, ' '), '') AS tags FROM video_tags WHERE video_id = v.id) t
  CROSS JOIN LATERAL unnest(tsvector_to_array(to_tsvector('simple', v.title || ' ' || t.tags || ' ' || c.name))) AS found(word)
  WHERE v.id = changed AND v.status = 'READY' AND v.visibility = 'PUBLIC'
    AND found.word ~ '[[:alpha:]]' AND length(found.word) <= 50
    AND NOT EXISTS (SELECT 1 FROM search_words known WHERE known.word = found.word)
  ORDER BY found.word  -- always the same order, so two videos saved at once cannot block each other
  ON CONFLICT DO NOTHING;
END $$;
