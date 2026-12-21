CREATE TABLE watch_history (
  user_id           UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  video_id          UUID NOT NULL REFERENCES videos(id) ON DELETE CASCADE,
  last_position_sec INT NOT NULL DEFAULT 0,
  watched_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
  PRIMARY KEY (user_id, video_id)
);
CREATE INDEX idx_history_user_time ON watch_history(user_id, watched_at DESC);
