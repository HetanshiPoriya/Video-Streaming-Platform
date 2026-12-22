-- The trace an event belongs to, so one video can be followed from the upload through the worker.
ALTER TABLE outbox ADD COLUMN traceparent VARCHAR(100);

-- The waiting videos are counted every few seconds.
CREATE INDEX idx_videos_waiting ON videos(status) WHERE status = 'UPLOADED';
