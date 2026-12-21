CREATE TABLE videos (
  id                  UUID PRIMARY KEY,
  channel_id          UUID NOT NULL REFERENCES channels(id),
  title               VARCHAR(200) NOT NULL,
  description         TEXT,
  category            VARCHAR(30),
  visibility          VARCHAR(10) NOT NULL DEFAULT 'PRIVATE',
  status              VARCHAR(15) NOT NULL,
  original_file_name  VARCHAR(255),
  size_bytes          BIGINT,
  raw_key             VARCHAR(500),
  upload_id           VARCHAR(255),
  part_size_bytes     BIGINT,
  total_parts         INT,
  processing_progress SMALLINT NOT NULL DEFAULT 0,
  failure_reason      TEXT,
  duration_sec        NUMERIC(10,2),
  source_width        INT,
  source_height       INT,
  renditions          JSONB,
  hls_prefix          VARCHAR(500),
  thumbnail_key       VARCHAR(500),
  view_count          BIGINT NOT NULL DEFAULT 0,
  like_count          BIGINT NOT NULL DEFAULT 0,
  dislike_count       BIGINT NOT NULL DEFAULT 0,
  comment_count       BIGINT NOT NULL DEFAULT 0,
  created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
  published_at        TIMESTAMPTZ,
  updated_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
  version             BIGINT NOT NULL DEFAULT 0
);
CREATE INDEX idx_videos_channel_published ON videos(channel_id, published_at DESC);
CREATE INDEX idx_videos_channel_created ON videos(channel_id, created_at DESC);
CREATE INDEX idx_videos_status ON videos(status) WHERE status IN ('UPLOADING', 'PROCESSING');

CREATE TABLE video_tags (
  video_id UUID REFERENCES videos(id) ON DELETE CASCADE,
  tag      VARCHAR(50),
  PRIMARY KEY (video_id, tag)
);
