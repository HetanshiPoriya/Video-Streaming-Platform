-- Test data for the load tests: 500 channels with 20,000 public videos and 100,000 views of the past.
-- Use an empty database that you can throw away:
--   psql -d streamtube_load -f load-tests/seed.sql
-- Start the API once before, so the tables exist, and again afterwards, so it calculates the trending list.
\set ON_ERROR_STOP on
BEGIN;
SET LOCAL seed = 0.5;

INSERT INTO users (id, email, password_hash)
SELECT gen_random_uuid(), 'channel' || n || '@load.test', 'no login' FROM generate_series(1, 500) n;

INSERT INTO channels (id, owner_id, handle, name)
SELECT gen_random_uuid(), id, split_part(email, '@', 1), 'Channel ' || substring(email FROM '\d+') FROM users
WHERE email LIKE 'channel%@load.test';

CREATE TEMP TABLE words AS
SELECT row_number() OVER () AS n, word FROM unnest(string_to_array(
  'cricket football cooking travel guitar piano coding java python science history nature ocean mountain city'
  ' street food coffee garden camera drone space planet robot engine train flight market music dance theatre'
  ' painting drawing design startup finance exam physics biology chemistry math language school village river'
  ' forest desert winter summer monsoon festival wedding family puppy kitten bird elephant tiger yoga running'
  ' cycling swimming chess puzzle magic comedy drama interview review tutorial highlights documentary', ' ')) word;

INSERT INTO videos (id, channel_id, title, description, category, visibility, status, size_bytes, duration_sec,
                    renditions, published_at, created_at, view_count, subscribers_notified)
SELECT gen_random_uuid(), c.id, initcap(w1.word || ' ' || w2.word || ' ' || w3.word) || ' ' || i,
       'All about ' || w2.word || ' and ' || w1.word, (ARRAY['MUSIC', 'SPORTS', 'EDUCATION', 'OTHER'])[1 + i % 4],
       'PUBLIC', 'READY', 1000000, 60 + i % 1800, '["360p", "720p"]',
       now() - i * INTERVAL '2 minutes', now() - i * INTERVAL '2 minutes', (random() ^ 4 * 50000)::int, true
FROM generate_series(1, 20000) i
JOIN (SELECT id, row_number() OVER (ORDER BY handle) AS k FROM channels WHERE handle ~ '^channel\d+$') c
  ON c.k = 1 + i % 500
JOIN words w1 ON w1.n = 1 + (i * 7) % (SELECT count(*) FROM words)
JOIN words w2 ON w2.n = 1 + (i * 13 + i / 50) % (SELECT count(*) FROM words)
JOIN words w3 ON w3.n = 1 + (i * 29 + i / 90) % (SELECT count(*) FROM words);

INSERT INTO video_viewers (video_id, viewer_key, last_counted)
SELECT v.id, 'guest:seed' || s, now() - INTERVAL '1 day'
FROM (SELECT id, row_number() OVER (ORDER BY published_at DESC) AS k FROM videos) v, generate_series(1, 50) s
WHERE v.k <= 2000;

INSERT INTO hourly_views (video_id, hour, views)
SELECT id, date_trunc('hour', now()) - (h * INTERVAL '1 hour'), 5 + (random() * 100)::int
FROM (SELECT id FROM videos ORDER BY published_at DESC LIMIT 1000) v, generate_series(0, 5) h;
COMMIT;
ANALYZE users, channels, videos, video_search, video_viewers, hourly_views;
