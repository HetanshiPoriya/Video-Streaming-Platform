CREATE TABLE users (
  id            UUID PRIMARY KEY,
  email         VARCHAR(255) NOT NULL UNIQUE,
  password_hash VARCHAR(255) NOT NULL,
  role          VARCHAR(10)  NOT NULL DEFAULT 'USER',
  created_at    TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE TABLE channels (
  id               UUID PRIMARY KEY,
  owner_id         UUID NOT NULL UNIQUE REFERENCES users(id),
  handle           VARCHAR(50) NOT NULL UNIQUE,
  name             VARCHAR(100) NOT NULL,
  description      TEXT,
  avatar_key       VARCHAR(255),
  subscriber_count BIGINT NOT NULL DEFAULT 0,
  created_at       TIMESTAMPTZ NOT NULL DEFAULT now()
);
