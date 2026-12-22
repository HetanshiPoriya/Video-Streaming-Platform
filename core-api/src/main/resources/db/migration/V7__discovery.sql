CREATE EXTENSION IF NOT EXISTS pg_trgm;   -- finds words that are spelled almost the same

-- The search index: one row for every video that anyone may find, and none for the others.
CREATE TABLE video_search (
  video_id    UUID PRIMARY KEY REFERENCES videos(id) ON DELETE CASCADE,
  document    TSVECTOR NOT NULL,  -- word stems; A = title, B = tags and channel, D = description
  title_words TSVECTOR NOT NULL,  -- unchanged words of the title, for suggestions while typing
  spelling    TEXT NOT NULL       -- title, tags and channel, compared letter by letter when nothing else matches
);
CREATE INDEX idx_search_document ON video_search USING GIN (document);
CREATE INDEX idx_search_title ON video_search USING GIN (title_words);
CREATE INDEX idx_search_spelling ON video_search USING GIN (spelling gin_trgm_ops);

CREATE FUNCTION refresh_video_search(changed UUID) RETURNS void LANGUAGE plpgsql AS $$
BEGIN
  DELETE FROM video_search WHERE video_id = changed;
  INSERT INTO video_search (video_id, document, title_words, spelling)
  SELECT v.id,
         setweight(to_tsvector('english', v.title), 'A')
           || setweight(to_tsvector('english', t.tags || ' ' || c.name), 'B')
           || setweight(to_tsvector('english', COALESCE(v.description, '')), 'D'),
         to_tsvector('simple', v.title),
         lower(v.title || ' ' || t.tags || ' ' || c.name)
  FROM videos v
  JOIN channels c ON c.id = v.channel_id
  CROSS JOIN LATERAL (SELECT COALESCE(string_agg(tag, ' '), '') AS tags FROM video_tags WHERE video_id = v.id) t
  WHERE v.id = changed AND v.status = 'READY' AND v.visibility = 'PUBLIC'
  ON CONFLICT (video_id) DO UPDATE  -- two changes at the same moment
    SET document = EXCLUDED.document, title_words = EXCLUDED.title_words, spelling = EXCLUDED.spelling;
END $$;

-- Triggers keep the index right in the same transaction, whichever part of the program makes the change.
CREATE FUNCTION video_changed() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  PERFORM refresh_video_search(NEW.id);
  RETURN NULL;
END $$;
CREATE TRIGGER video_added AFTER INSERT ON videos
  FOR EACH ROW WHEN (NEW.status = 'READY') EXECUTE FUNCTION video_changed();
CREATE TRIGGER video_edited AFTER UPDATE ON videos
  FOR EACH ROW WHEN ((OLD.title, OLD.description, OLD.status, OLD.visibility)
                     IS DISTINCT FROM (NEW.title, NEW.description, NEW.status, NEW.visibility))
  EXECUTE FUNCTION video_changed();

CREATE FUNCTION tag_changed() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  PERFORM refresh_video_search(COALESCE(NEW.video_id, OLD.video_id));
  RETURN NULL;
END $$;
CREATE TRIGGER tag_changed AFTER INSERT OR DELETE ON video_tags
  FOR EACH ROW EXECUTE FUNCTION tag_changed();

CREATE FUNCTION channel_renamed() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  PERFORM refresh_video_search(id) FROM videos WHERE channel_id = NEW.id;
  RETURN NULL;
END $$;
CREATE TRIGGER channel_renamed AFTER UPDATE ON channels
  FOR EACH ROW WHEN (OLD.name <> NEW.name) EXECUTE FUNCTION channel_renamed();

SELECT refresh_video_search(id) FROM videos;

-- Views per hour of the last day, from which the trending list is calculated.
CREATE TABLE hourly_views (
  video_id UUID NOT NULL REFERENCES videos(id) ON DELETE CASCADE,
  hour     TIMESTAMPTZ NOT NULL,
  views    BIGINT NOT NULL,
  PRIMARY KEY (video_id, hour)
);
CREATE INDEX idx_hourly_views_hour ON hourly_views(hour);

CREATE TABLE trending (
  video_id UUID PRIMARY KEY REFERENCES videos(id) ON DELETE CASCADE,
  score    DOUBLE PRECISION NOT NULL
);

CREATE INDEX idx_reactions_time ON video_reactions(created_at);
CREATE INDEX idx_comments_time ON comments(created_at);
CREATE INDEX idx_videos_newest ON videos(published_at DESC, id DESC) WHERE status = 'READY' AND visibility = 'PUBLIC';
CREATE INDEX idx_history_video ON watch_history(video_id, watched_at DESC);  -- who else watched this
