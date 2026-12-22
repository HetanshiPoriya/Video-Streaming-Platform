-- One row per viewer and video. It prevents double counting and gives the exact number of unique viewers.
CREATE TABLE video_viewers (
  video_id     UUID NOT NULL REFERENCES videos(id) ON DELETE CASCADE,
  viewer_key   VARCHAR(70) NOT NULL,                              -- user id, or a keyed hash for guests
  last_counted TIMESTAMPTZ NOT NULL DEFAULT now(),
  PRIMARY KEY (video_id, viewer_key)
);

-- Counted views wait here and are added to videos.view_count in batches, so popular videos
-- do not make every viewer wait for the same row.
CREATE TABLE pending_views (
  id       BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  video_id UUID NOT NULL REFERENCES videos(id) ON DELETE CASCADE
);
CREATE INDEX idx_pending_views_video ON pending_views(video_id);

CREATE TABLE video_reactions (
  video_id   UUID NOT NULL REFERENCES videos(id) ON DELETE CASCADE,
  user_id    UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  reaction   VARCHAR(7) NOT NULL CHECK (reaction IN ('LIKE', 'DISLIKE')),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  PRIMARY KEY (video_id, user_id)
);

CREATE TABLE comments (
  id          UUID PRIMARY KEY,
  video_id    UUID NOT NULL REFERENCES videos(id) ON DELETE CASCADE,
  user_id     UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  parent_id   UUID REFERENCES comments(id) ON DELETE CASCADE,
  body        VARCHAR(2000) NOT NULL,
  like_count  BIGINT NOT NULL DEFAULT 0,
  reply_count INT NOT NULL DEFAULT 0,
  deleted     BOOLEAN NOT NULL DEFAULT false,
  created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
  updated_at  TIMESTAMPTZ
);
CREATE INDEX idx_comments_new ON comments(video_id, created_at DESC, id DESC) WHERE parent_id IS NULL;
CREATE INDEX idx_comments_top ON comments(video_id, like_count DESC, created_at DESC, id DESC) WHERE parent_id IS NULL;
CREATE INDEX idx_comments_replies ON comments(parent_id, created_at, id);
CREATE INDEX idx_comments_user ON comments(user_id, created_at);  -- rate limit

CREATE TABLE comment_likes (
  comment_id UUID NOT NULL REFERENCES comments(id) ON DELETE CASCADE,
  user_id    UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  PRIMARY KEY (comment_id, user_id)
);

CREATE TABLE subscriptions (
  subscriber_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  channel_id    UUID NOT NULL REFERENCES channels(id) ON DELETE CASCADE,
  created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
  PRIMARY KEY (subscriber_id, channel_id)
);
CREATE INDEX idx_subscriptions_channel ON subscriptions(channel_id);
