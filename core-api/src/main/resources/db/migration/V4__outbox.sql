CREATE TABLE outbox (
  id           BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,   -- increasing, so it also gives the order
  topic        VARCHAR(100) NOT NULL,
  aggregate_id VARCHAR(64)  NOT NULL,                             -- used as the Kafka key
  payload      JSONB        NOT NULL,
  created_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
  sent_at      TIMESTAMPTZ
);
CREATE INDEX idx_outbox_unsent ON outbox(aggregate_id, id) WHERE sent_at IS NULL;
