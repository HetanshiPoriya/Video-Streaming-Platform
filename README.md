# StreamTube

A video streaming backend: resumable uploads of large files, transcoding to several qualities, and adaptive playback, with channels, subscriptions, comments and search.

Built in phases. **Phase 1 (foundation) is complete.**

| Phase | Scope | Status |
|---|---|---|
| 1 | Accounts, channels, API foundation | Done |
| 2 | Resumable multipart uploads | Planned |
| 3 | FFmpeg transcoding pipeline (HLS) | Planned |
| 4 | Adaptive playback through Nginx | Planned |
| 5 | Views, reactions, comments, subscriptions | Planned |
| 6 | Search, feed, trending, recommendations | Planned |
| 7 | Notifications, private videos, playlists | Planned |
| 8 | Metrics, tracing, load tests | Planned |
| 9 | Full integration tests and polish | Planned |

## Stack

Java 21, Spring Boot 4, PostgreSQL, Flyway, Spring Security (JWT), OpenAPI. Later phases add Kafka, Redis, MinIO, FFmpeg, Elasticsearch and Nginx.

## Run it locally

You need JDK 21 or newer and PostgreSQL. Maven comes with the project.

1. Create the database in `psql`:

   ```sql
   CREATE ROLE streamtube WITH LOGIN;
   \password streamtube
   CREATE DATABASE streamtube OWNER streamtube;
   ```

2. Copy `.env.example` to `.env`, then fill in `DB_PASSWORD` and a random `JWT_SECRET` of at least 32 characters.

3. Build and start (on Windows use `.\mvnw.cmd`):

   ```sh
   ./mvnw package
   java -jar core-api/target/core-api-0.1.0-SNAPSHOT.jar
   ```

4. Open the API docs at <http://localhost:8080/swagger-ui.html>.

Flyway creates the tables on first start. `docker-compose.yml` offers the infrastructure in containers as an alternative; it has not been tested yet.

## Tests

```sh
./mvnw verify
```

The tests start a temporary PostgreSQL by themselves, so they need neither Docker nor your database.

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

## Project layout

```
common/      shared types (error format; events later)
core-api/    the REST API, split into modules: auth, channel, common, config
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
