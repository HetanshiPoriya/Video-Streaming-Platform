# StreamTube

A video streaming backend: resumable uploads of large files, transcoding to several qualities, and adaptive playback, with channels, subscriptions, comments and search.

Built in phases. **Phases 1 and 2 are complete:** accounts, channels and resumable uploads.

| Phase | Scope | Status |
|---|---|---|
| 1 | Accounts, channels, API foundation | Done |
| 2 | Resumable multipart uploads | Done |
| 3 | FFmpeg transcoding pipeline (HLS) | Planned |
| 4 | Adaptive playback through Nginx | Planned |
| 5 | Views, reactions, comments, subscriptions | Planned |
| 6 | Search, feed, trending, recommendations | Planned |
| 7 | Notifications, private videos, playlists | Planned |
| 8 | Metrics, tracing, load tests | Planned |
| 9 | Full integration tests and polish | Planned |

## Stack

Java 21, Spring Boot 4, PostgreSQL, Flyway, Spring Security (JWT), SeaweedFS (S3-compatible storage), Kafka, OpenAPI. Later phases add FFmpeg, Nginx, Redis and Elasticsearch.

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

5. Open <http://localhost:8080/upload.html> to upload a video, or <http://localhost:8080/swagger-ui.html> for the API docs.

Kafka is optional for now. While `EVENTS_ENABLED=false`, events wait in the outbox table; set it to `true` once Kafka runs on `localhost:9092` and they are sent.

Flyway creates the tables on first start. `docker-compose.yml` offers the infrastructure in containers as an alternative; it has not been tested yet.

## Tests

```sh
./mvnw verify
```

The tests start temporary PostgreSQL, SeaweedFS and Kafka servers by themselves, so they need neither Docker nor your data. SeaweedFS must be downloaded first: `scripts/storage.ps1 -InstallOnly`, or point `SEAWEEDFS_BIN` at your own copy.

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

## Project layout

```
common/      shared by all services: events, storage client, error format
core-api/    the REST API, split into modules: auth, channel, video, upload, outbox
web-demo/    demo web pages in plain HTML and JavaScript
scripts/     local development helpers
```

## Decision log

| Decision | Alternative | Why |
|---|---|---|
| One modular API, separate workers later | Microservices from the start | Simpler to build and deploy; only transcoding needs to scale on its own |
| 15-minute JWT access tokens, 7-day refresh tokens | Server sessions | No session lookup per request, while a stolen access token expires quickly |
| Refresh tokens are single-use and stored as SHA-256 hashes | Long-lived tokens in plain text | A used token cannot be replayed, and a leaked table cannot be used to log in |
| Refresh tokens in PostgreSQL behind `RefreshTokenStore` | Redis | One less service for now; Redis arrives with view counting and can replace it behind the same interface |
| Spring Security's resource server for JWT checks | A hand-written filter | Less security-critical code to maintain |
| Flyway migrations, Hibernate only validates | Hibernate creates tables | Schema changes are versioned and reviewable |
| Tests on a temporary real PostgreSQL | H2 in memory | H2 behaves differently from PostgreSQL |
| Browser uploads straight to storage with presigned URLs | Send the file through the API | The API never handles the heavy bytes, so memory and threads stay free |
| The part size is signed into each URL and all sizes are checked again at the end | Trust the size the client declared | Nobody can store more than they announced |
| Files are recognised by their first bytes | Trust the extension or content type | Both are easy to fake |
| SeaweedFS for storage | MinIO | MinIO's open-source server is archived and gets no security updates; both speak the S3 API |
| Transactional outbox | Send to Kafka directly | A crash or Kafka outage cannot lose an event or send one for a change that was rolled back |
| The publisher takes only the oldest unsent event per video | Plain `FOR UPDATE SKIP LOCKED` | With several publishers, plain skipping could send one video's events out of order |
| The API serves the demo pages for now | A separate web server | Nginx takes over in the playback phase |
