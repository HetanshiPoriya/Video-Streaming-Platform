-- A job looks for published videos whose subscribers were not told yet.
ALTER TABLE videos ADD COLUMN subscribers_notified BOOLEAN NOT NULL DEFAULT false;
UPDATE videos SET subscribers_notified = true WHERE published_at IS NOT NULL;
CREATE INDEX idx_videos_to_announce ON videos(published_at)
  WHERE NOT subscribers_notified AND status = 'READY' AND visibility = 'PUBLIC';

CREATE TABLE notifications (
  id         UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id    UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  video_id   UUID NOT NULL REFERENCES videos(id) ON DELETE CASCADE,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  read_at    TIMESTAMPTZ,
  UNIQUE (user_id, video_id)     -- nobody is told twice about the same video
);
CREATE INDEX idx_notifications_user ON notifications(user_id, created_at DESC, id DESC);
CREATE INDEX idx_notifications_unread ON notifications(user_id) WHERE read_at IS NULL;
CREATE INDEX idx_notifications_age ON notifications(created_at);

CREATE TABLE playlists (
  id         UUID PRIMARY KEY,
  owner_id   UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  title      VARCHAR(150) NOT NULL,
  visibility VARCHAR(10) NOT NULL DEFAULT 'PRIVATE',
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_playlists_owner ON playlists(owner_id, created_at DESC);

CREATE TABLE playlist_items (
  playlist_id UUID NOT NULL REFERENCES playlists(id) ON DELETE CASCADE,
  video_id    UUID NOT NULL REFERENCES videos(id) ON DELETE CASCADE,
  position    INT NOT NULL,      -- gaps are fine, only the order counts
  PRIMARY KEY (playlist_id, video_id)
);
