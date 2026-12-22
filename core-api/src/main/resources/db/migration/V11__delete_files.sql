-- Set once the stored files of a deleted video are gone.
ALTER TABLE videos ADD COLUMN files_deleted_at TIMESTAMPTZ;

CREATE INDEX idx_videos_files_to_delete ON videos(updated_at) WHERE status = 'DELETED' AND files_deleted_at IS NULL;
