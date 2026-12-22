# StreamTube

A video streaming backend: resumable uploads of large files, transcoding to several qualities, and adaptive playback, with channels, subscriptions, comments, search, playlists and notifications.

![Uploading a video, watching its processing, and playing it while the quality rises from 360p to 1080p](docs/demo.gif)

*A video is uploaded, converted and played. The recording starts playback on a slowed-down connection in 360p and then lifts the limit. Processing is shown faster than it was.*

## How it fits together

```mermaid
flowchart LR
    B[Browser] -->|pages, API, video files| N[Nginx cache, optional]
    N --> A[Core API]
    B -->|upload parts, presigned| S[(Object storage)]
    A <-->|live updates| B
    A --> P[(PostgreSQL)]
    A -->|video.uploaded, from the outbox| K[[Kafka]]
    K --> W1[Worker with FFmpeg]
    K --> W2[Worker with FFmpeg]
    W1 & W2 -->|segments, thumbnail| S
    W1 & W2 -->|progress, ready, failed| K
    A -->|reads segments| S
```

## Results

Measured on one laptop with 12 threads that ran everything at once. [Load tests](#load-tests) has the details.

| What | Result |
|---|---|
| Counting views of one video | 3,000 per second, 95% within 31 ms, none failed |
| Search in 20,000 videos | 95% within 19 ms, with a typing mistake 22 ms |
| Subscription feed | 95% within 12 ms |
| Converting 1080p video into four qualities | about 25 seconds per minute of video |
| 20 viewers of one video through Nginx | each segment read from the API once, the other 95% of requests came from the cache |
| One segment | 11 ms from the cache, 67 ms from the API |
| Worker killed in the middle of a job | another one finishes the video |

## Status

All nine phases are done. Not run yet: Grafana and Zipkin themselves, and the containers in `docker-compose.yml`.

| Phase | Scope | Status |
|---|---|---|
| 1 | Accounts, channels, API foundation | Done |
| 2 | Resumable multipart uploads | Done |
| 3 | FFmpeg transcoding pipeline (HLS) | Done |
| 4 | Adaptive playback, resume, video management | Done |
| 5 | Views, reactions, comments, subscriptions | Done |
| 6 | Search, feed, trending, recommendations | Done |
| 7 | Notifications, private videos, playlists | Done |
| 8 | Metrics, tracing, load tests | Done, Grafana and Zipkin themselves not run yet |
| 9 | End-to-end tests and polish | Done |

## Stack

Java 21, Spring Boot 4, PostgreSQL (also for full-text search), Flyway, Spring Security (JWT), SeaweedFS (S3-compatible storage), Kafka, FFmpeg, WebSocket (STOMP), OpenAPI, Micrometer. Optional: Nginx (cache), Prometheus, Grafana, Zipkin, k6 (load tests).

## Run it locally

You need JDK 21 or newer and PostgreSQL. Maven comes with the project.

1. Create the database in `psql`:

   ```sql
   CREATE ROLE streamtube WITH LOGIN;
   \password streamtube
   CREATE DATABASE streamtube OWNER streamtube;
   ```

2. Copy `.env.example` to `.env`, then fill in `DB_PASSWORD`, `S3_SECRET_KEY` and a random `JWT_SECRET` of at least 32 characters.

3. Start the video storage and leave it running. The first run downloads SeaweedFS (55 MB) into `tools/`:

   ```powershell
   powershell -ExecutionPolicy Bypass -File scripts/storage.ps1
   ```

4. In a second terminal, build and start the API (on Windows use `.\mvnw.cmd`):

   ```sh
   ./mvnw package
   java -jar core-api/target/core-api-0.1.0-SNAPSHOT.jar
   ```

5. Open <http://localhost:8080> for the home page, <http://localhost:8080/upload.html> to create an account and upload a video, or <http://localhost:8080/swagger-ui.html> for the API docs.

### Processing videos

Uploading works with the steps above. To process the uploads you also need [Kafka](https://kafka.apache.org/quickstart) on `localhost:9092` and [FFmpeg](https://ffmpeg.org/download.html) on the `PATH` (or set `FFMPEG_PATH` and `FFPROBE_PATH` in `.env`). Then set `EVENTS_ENABLED=true`, restart the API and start a worker:

```sh
java -jar transcoder-worker/target/transcoder-worker-0.1.0-SNAPSHOT.jar
```

When a video is ready, open it from <http://localhost:8080/studio.html>. It is private until you set it to Unlisted or Public there. The pages use the browser's own HLS player, which current Chromium browsers and Safari have; Firefox on the desktop does not.

Start more workers on other computers to process more videos at once, up to six. On the same computer they gain nothing, because FFmpeg already uses all cores. While `EVENTS_ENABLED=false`, finished uploads wait in the outbox table and are sent later.

### Nginx (optional)

The API can serve everything by itself. [infra/nginx/nginx.conf](infra/nginx/nginx.conf) puts Nginx in front as a small CDN on <http://localhost:8000>: it serves the pages, forwards API calls and caches video files, and reports `HIT` or `MISS` in the `X-Cache-Status` header. The start command is in the file. It accepts connections from this computer only.

### Monitoring (optional)

The API offers its metrics at <http://localhost:8081/actuator/prometheus>, on a port that other computers cannot reach. A worker does the same when it is started with its own `METRICS_PORT`, for example 8082.

- **Prometheus** collects them: `prometheus --config.file=infra/prometheus/prometheus.yml --storage.tsdb.path=<empty folder>`. [alerts.yml](infra/prometheus/alerts.yml) has rules for failing requests, videos that no worker picks up, events that do not reach Kafka and views that are not stored.
- **Grafana** shows them: the dashboard is [streamtube.json](infra/grafana/dashboards/streamtube.json).
- **Zipkin** shows traces. Set `TRACING_ENABLED=true` to send them. One trace covers a video from the end of its upload through the queue and the worker until it is published. Without Zipkin the trace ids are still in the logs of both programs.

`docker compose up prometheus grafana zipkin` starts all three; this has not been tried yet. The configuration, every query of the dashboard and the alert rules were checked with a real Prometheus.

Flyway creates the tables on first start. `docker-compose.yml` offers the infrastructure in containers as an alternative; it has not been tested yet.

## Tests

```sh
./mvnw verify
```

`package` runs the tests of the single parts, `verify` also the system tests. Those start the packaged API and workers as separate programs, with a real PostgreSQL, Kafka, storage and FFmpeg, and use them like a browser would:

- A video is uploaded with an interruption, converted, watched through its private link, published, found by search, announced to a subscriber and deleted.
- A worker is killed in the middle of a job, and another one finishes it.

The tests start temporary PostgreSQL, SeaweedFS and Kafka servers by themselves, so they need neither Docker nor your data. SeaweedFS must be downloaded first: `scripts/storage.ps1 -InstallOnly`, or point `SEAWEEDFS_BIN` at your own copy.

The pipeline tests replace FFmpeg with a small stand-in program. `RealFfmpegTest` converts real clips and checks that all qualities line up; it and the system tests are skipped when FFmpeg is neither on the `PATH` nor set in the `FFMPEG_PATH` and `FFPROBE_PATH` environment variables.

### Load tests

They need [k6](https://k6.io) and a database that you can throw away. Start the API once to create the tables, fill them with 20,000 videos using [seed.sql](load-tests/seed.sql), and restart the API:

```sh
psql -d streamtube_load -f load-tests/seed.sql
k6 run load-tests/views.js     # everybody watches the same video; -e RATE=3000 for more
k6 run load-tests/search.js
k6 run load-tests/feed.js
```

Results on one laptop with 12 threads that also ran the database and k6:

| Test | Load | 95% answered within |
|---|---|---|
| Views, all of one video | 2,000 per second | 68 ms |
| Views, all of one video | 3,000 per second | 31 ms (right after the run above, fully warmed up) |
| Search | 45 per second | 19 ms |
| Search with a typing mistake | 5 per second | 22 ms |
| Suggestions while typing | 50 per second | 17 ms |
| Subscription feed | 100 per second | 12 ms |
| Trending | 100 per second | 26 ms (measured before the last fix below) |
| Video page | 100 per second | 9 ms |

No request failed. The search kinds ran together, and so did the last three.

Converting eight 20-second 1080p clips into four qualities took 68 seconds with one worker, about 25 seconds per minute of video. Three workers on the same laptop took 82 seconds. When Kafka was missing, the videos waited in the outbox and were converted once it was back. When two workers were killed in the middle of their jobs, the third one finished the videos.

The load tests found two problems, both fixed:

- A search with a typing mistake took up to 330 ms and found only 4 of about 800 videos about mountains for "montain". It compared the text with every video. Now each word is corrected with a list of known words, which takes 22 ms and finds all of them.
- The trending list read every video on each visit. With 300,000 videos the query took 790 ms. Now it reads only the videos it may show and takes 8 ms.

## API

| Method | Endpoint | Access | Purpose |
|---|---|---|---|
| POST | `/api/auth/register` | Public | Create an account and its channel |
| POST | `/api/auth/login` | Public | Get an access and a refresh token |
| POST | `/api/auth/refresh` | Refresh token | Swap a refresh token for a new pair |
| POST | `/api/auth/logout` | Refresh token | Invalidate a refresh token |
| GET | `/api/channels/{handle}` | Public | Channel page |
| GET | `/api/channels/me` | Signed in | Own channel |
| PATCH | `/api/channels/me` | Signed in | Edit name or description |
| POST | `/api/videos/uploads` | Signed in | Start an upload |
| POST | `/api/videos/{id}/uploads/parts/urls` | Owner | Presigned URLs for some parts |
| GET | `/api/videos/{id}/uploads/status` | Owner | Parts that storage already has |
| POST | `/api/videos/{id}/uploads/complete` | Owner | Join the parts and queue processing |
| DELETE | `/api/videos/{id}/uploads` | Owner | Cancel the upload |
| GET | `/api/videos/{id}` | Public, private ones owner only | Details, playback address and where you stopped |
| PATCH | `/api/videos/{id}` | Owner | Edit title, description, category, tags or visibility |
| DELETE | `/api/videos/{id}` | Owner | Delete the video |
| PUT | `/api/videos/{id}/progress` | Signed in | Save the watch position |
| POST | `/api/videos/{id}/views` | Public | Count a view, at most one per viewer in 30 minutes |
| PUT | `/api/videos/{id}/reaction` | Signed in | `LIKE`, `DISLIKE` or `NONE` |
| GET | `/api/videos/{id}/comments?sort=new\|top&cursor=` | Public | Comments, 20 per page |
| POST | `/api/videos/{id}/comments` | Signed in | Comment, or reply with a `parentId`; 5 per minute |
| GET | `/api/comments/{id}/replies?cursor=` | Public | Replies, oldest first |
| PATCH | `/api/comments/{id}` | Author | Edit a comment |
| DELETE | `/api/comments/{id}` | Author or video owner | Delete a comment |
| PUT, DELETE | `/api/comments/{id}/like` | Signed in | Like a comment, or take it back |
| POST, DELETE | `/api/channels/{handle}/subscribe` | Signed in | Subscribe or unsubscribe |
| GET | `/api/search?q=&sort=&uploaded=&duration=&category=&page=` | Public | Search, 20 per page |
| GET | `/api/search/suggest?q=` | Public | Up to 8 titles while typing |
| GET | `/api/trending?category=` | Public | Up to 50 popular videos |
| GET | `/api/videos/{id}/up-next` | Public | Up to 12 recommendations |
| GET | `/api/feed?cursor=` | Signed in | New videos of followed channels |
| GET | `/api/history?cursor=` | Signed in | Watched videos, last first |
| DELETE | `/api/history/{videoId}` | Signed in | Forget one watched video |
| GET | `/api/notifications?cursor=` | Signed in | New videos of followed channels, 20 per page |
| GET | `/api/notifications/unread` | Signed in | How many are unread |
| POST | `/api/notifications/read` | Signed in | Mark all as read |
| GET | `/api/playlists?videoId=` | Signed in | Own playlists, and whether each contains the video |
| POST | `/api/playlists` | Signed in | Create a playlist, private unless stated |
| GET | `/api/playlists/{id}` | Public, private ones owner only | A playlist and its videos |
| PATCH, DELETE | `/api/playlists/{id}` | Owner | Edit title or visibility, or delete it |
| POST | `/api/playlists/{id}/items` | Owner | Add a video at the end |
| DELETE | `/api/playlists/{id}/items/{videoId}` | Owner | Remove a video |
| GET | `/api/studio/videos?cursor=` | Signed in | Own videos in any status, 20 per page |
| GET | `/stream/{id}/master.m3u8` | Public | Playlists and segments of a video that is not private |
| GET | `/thumbs/{id}.jpg` | Public | Thumbnail of a video that is not private |
| GET | `/private/{id}/{token}/...` | Signed link | The same files of a private video |
| GET | `/api/videos/{id}/processing` | Owner | Processing status and progress |
| POST | `/api/videos/{id}/processing/retry` | Owner | Process a failed video again |

Search options: `sort` is `relevance`, `newest` or `views`; `uploaded` is `any`, `day`, `week`, `month` or `year`; `duration` is `any`, `short` (under 4 minutes), `medium` or `long` (over 20 minutes).

Live messages arrive over STOMP at `/ws`: connect with an `Authorization: Bearer` header and subscribe to `/user/queue/video-status` for processing progress or `/user/queue/notifications` for new videos.

Every error has the same shape:

```json
{
  "timestamp": "2026-12-21T18:30:00Z",
  "status": 409,
  "code": "HANDLE_TAKEN",
  "message": "This channel handle is already in use",
  "path": "/api/auth/register"
}
```

## How an upload works

```mermaid
sequenceDiagram
    participant B as Browser
    participant A as API
    participant S as Storage
    participant K as Kafka
    B->>A: Start upload (name, size, type)
    A->>S: Create multipart upload
    A-->>B: Video id, part size, number of parts
    B->>A: Request URLs for some parts
    A-->>B: Presigned URLs
    B->>S: PUT parts directly, 4 at a time
    S-->>B: ETag for each part
    B->>A: Complete (part numbers and ETags)
    A->>S: Check and join the parts
    A->>A: Save status and event in one transaction
    A-->>B: 202 Accepted
    A->>K: video.uploaded (from the outbox)
```

After an interruption the browser asks which parts storage already has and sends only the rest. Uploads with no activity for 24 hours are aborted, which frees their storage.

## How a video is processed

```mermaid
flowchart LR
    U[video.uploaded] --> W[Worker]
    W --> P[Probe and check the file]
    P --> C[Convert to HLS, one FFmpeg run]
    C --> T[Thumbnail]
    T --> S[(Storage)]
    S --> R[video.ready]
    P -. not a usable video .-> F[video.failed]
    C -. fails 3 times .-> D[video.uploaded.DLT] --> F
    W -. every 5% .-> G[video.progress]
    R & F & G --> A[API] --> B[Uploader's browser]
```

A video gets every quality from 360p, 480p, 720p and 1080p that is not larger than the original. Keyframes sit at the same points in all of them, so a player can switch at any segment.

## How a video is played

The player loads `master.m3u8`, which lists the qualities, and then fetches 6-second segments. It picks the quality of each next segment by the measured connection speed. The page saves the position every 15 seconds, on pause and on leaving, and continues there next time unless the viewer had barely started or was almost done.

**Private videos.** The owner gets an address like `/private/{id}/{expiry}-{signature}/master.m3u8`. The signature covers the video and the expiry time, so it opens only this video, for 6 to 7 hours. Anyone who has the whole address can use it until then. Shared caches never store these files.

**Deleted videos** disappear at once. Their files are removed from storage a day later, when no worker can still be adding any. Temporary files of a worker that was killed are removed after a day by any worker on the same computer.

Known limits: a video left open for longer than the link lasts must be reloaded. After a video becomes private or is deleted, a cache may keep serving copies for up to an hour.

## How views are counted

```mermaid
flowchart LR
    P[Player: 30 s watched] --> D{Counted in the last 30 min?}
    D -- yes --> X[Ignore]
    D -- no --> W[(pending_views)]
    W -- every 60 s, in one batch --> V[(videos.view_count)]
```

A video shorter than a minute counts after half of it. Signed-in viewers are recognised by account, guests by a keyed hash of address and browser. The number on the page is the stored count plus the waiting views, so it looks live.

Comments, likes and subscriptions change their row and the matching counter in one transaction, so the two always agree, even when a button is clicked many times at once.

## How videos are found

**Search.** `video_search` holds the word stems of every public video, so "running" also finds "run". Title words weigh most, then tags and the channel name, then the description, and popular videos rank a little higher. If no video contains the words, each unknown word is replaced by the most similar one that occurs in a video, so "crciket" still finds "cricket". Database triggers update the index in the same transaction as the change.

**Trending.** Every 10 minutes the last 24 hours are added up: a view counts 1, a like or a comment 0.5, and everything loses 10% of its weight per hour. Quiet days are filled up with the newest videos.

**Up next.** 50% of the score is what other viewers of this video also watched, 30% shared words, tags and channel, and 20% popularity. Videos the viewer has already seen are left out.

**Subscription feed.** It is collected when someone opens it, instead of being written to every follower when a video is published.

## How subscribers are notified

Every 5 seconds a job looks for published videos that were not announced yet. In one transaction it writes a notification for each subscriber and marks the video, so a crash neither skips nor repeats anyone. After that, subscribers with an open page get a live message. A video is announced once, even if it is hidden and shown again. Notifications are deleted after 90 days.

This does not need Kafka: the `video.published` event is still sent for other services, but nothing here depends on it.

## Project layout

```
common/              shared by all services: events, storage client, error format
core-api/            the REST API, split into modules: auth, channel, video, upload, playback, engagement, discovery, notification, playlist, monitoring, outbox
transcoder-worker/   converts uploaded videos, run as many as needed
system-tests/        end-to-end tests of the packaged programs
web-demo/            demo web pages in plain HTML and JavaScript
infra/               configuration of Nginx, Prometheus and Grafana
load-tests/          k6 scripts and their test data
scripts/             local development helpers
```

## Decision log

| Decision | Alternative | Why |
|---|---|---|
| One modular API, separate workers later | Microservices from the start | Simpler to build and deploy; only transcoding needs to scale on its own |
| 15-minute JWT access tokens, 7-day refresh tokens | Server sessions | No session lookup per request, while a stolen access token expires quickly |
| Refresh tokens are single-use and stored as SHA-256 hashes | Long-lived tokens in plain text | A used token cannot be replayed, and a leaked table cannot be used to log in |
| Refresh tokens in PostgreSQL behind `RefreshTokenStore` | Redis | One less service; Redis can replace it later behind the same interface |
| Spring Security's resource server for JWT checks | A hand-written filter | Less security-critical code to maintain |
| Flyway migrations, Hibernate only validates | Hibernate creates tables | Schema changes are versioned and reviewable |
| Tests on a temporary real PostgreSQL | H2 in memory | H2 behaves differently from PostgreSQL |
| Browser uploads straight to storage with presigned URLs | Send the file through the API | The API never handles the heavy bytes, so memory and threads stay free |
| The part size is signed into each URL and all sizes are checked again at the end | Trust the size the client declared | Nobody can store more than they announced |
| Files are recognised by their first bytes | Trust the extension or content type | Both are easy to fake |
| SeaweedFS for storage | MinIO | MinIO's open-source server is archived and gets no security updates; both speak the S3 API |
| Transactional outbox | Send to Kafka directly | A crash or Kafka outage cannot lose an event or send one for a change that was rolled back |
| The publisher takes only the oldest unsent event per video | Plain `FOR UPDATE SKIP LOCKED` | With several publishers, plain skipping could send one video's events out of order |
| The API also serves the demo pages | Only Nginx | The project runs without Nginx |
| Workers are a separate application | Convert inside the API | Converting uses all the CPU it gets and must scale on its own |
| A job is acknowledged only after its result is in Kafka | Automatic acknowledgement | If a worker crashes, another one takes over the job |
| Each finished job leaves a result file, which a repeated job announces again | Ask the API whether the video is ready | Workers need no access to the API, and a crash just before the announcement loses nothing |
| Qualities are chosen by the shorter side | By height | A portrait phone video would otherwise count as larger than it is |
| Videos below 360p keep their own size | Always produce 360p | Upscaling adds bytes but no detail |
| FFmpeg may open only the local file | Its defaults | A crafted video could otherwise make the server fetch other addresses |
| Live updates over WebSocket, plus a slow poll | Only one of them | Updates are instant, and a dropped connection cannot leave the page stuck |
| Video files are read through the API, with Nginx as a cache in front | Nginx reads a public bucket | Storage stays private, one place decides who may watch, and the cache still takes the load |
| Cached video files expire after an hour | Keep them for a week | The files never change, but a video can become private |
| The browser's own HLS player | A JavaScript player library | No dependency; the cost is no playback in desktop Firefox |
| Private videos answer 404 to others | 403 | A 403 would confirm that the video exists |
| Page cursors in the studio list | Page numbers | New uploads cannot shift the list and cause repeats |
| Watch positions in PostgreSQL | Redis with a periodic flush | Simple and durable; one small write per viewer every 15 seconds |
| Views wait in a table and are added in batches | Update the video for every view | Viewers of a popular video would all wait for the same row |
| View counting in PostgreSQL | Redis counters and HyperLogLog | One less service, no views lost in a crash and exact unique viewers; the cost is one row per viewer and video, which Redis would handle better at a much larger scale |
| Primary keys and `ON CONFLICT` stop double likes and views | Check first, then insert | Two parallel requests can both pass a check |
| Counters are stored next to the rows they count | `count(*)` on every read | Reading a page stays fast however many likes there are |
| The comment limit locks the user's row | Count without a lock | Parallel requests could otherwise slip past the limit |
| A deleted comment with replies stays as an empty placeholder | Delete the replies too | Other people's replies survive, while the deleted text is really erased |
| Search in PostgreSQL | Elasticsearch | No extra server with 1 to 2 GB of memory, and the index can never disagree with the data; Elasticsearch would be better with millions of videos, more languages or finer ranking |
| Triggers update the search index | Kafka events and an indexer | A change is searchable at once, no code path can forget it, and search works without Kafka |
| Typo search only when nothing matches | Always mix in similar words | Exact results stay free of noise |
| The feed is collected on read | Written to each follower on publish | One upload of a channel with a million followers would cause a million writes; following very many channels makes reading slower |
| Trending is calculated every 10 minutes | On every visit | Opening the home page stays cheap |
| Page numbers in search, limited to 50 pages | Cursors | The order depends on a calculated score, and nobody reads that far |
| The signature is part of the path of a private video | A `?token=` parameter | Players find segments relative to the playlist and would drop the parameter |
| Private files pass through Nginx uncached and the API checks each one | `auth_request` in Nginx | Only the owner watches them, so a cache saves nothing, and the check exists in one place |
| Notifications are written by a job that finds new videos in the database | A Kafka consumer | Works without Kafka, and the mark on the video makes repeats impossible |
| One notification row per subscriber | Collect them on read, like the feed | Each person has their own read state; the job keeps the many writes away from the person who publishes |
| Hidden videos stay in a playlist but are not shown | Remove them | They come back in the same place if the owner shows them again |
| Misspelled words are corrected with a table of known words | Compare the text with every title | Thousands of words instead of all videos, and a corrected word finds everything a correct one would |
| Metrics on a separate local port | On the public port behind a login | Nothing has to be protected, and a mistake in the access rules cannot expose them |
| Backlogs are counted in the database every 15 seconds | Read the lag from Kafka | Also shows videos that are stuck before Kafka, and works without it |
| The trace id is saved with each outbox event | Start a new trace when it is sent | Otherwise the trace would end at the outbox, and the slow part comes after it |
| Private links are hidden in traces | Record the full address | Whoever reads a trace could open the video |
| Traces of jobs that run every few seconds are dropped | Keep everything | They would bury the interesting ones; their timings are still in the metrics |
| Files of a deleted video are removed a day later | Delete them at once | A worker may still be converting the video and would add files again |
| System tests start the packaged programs | One test process with everything inside | Covers packaging, configuration and a worker that really dies |
| System tests without containers | Testcontainers | The same real servers, but nobody needs Docker to run the tests |
