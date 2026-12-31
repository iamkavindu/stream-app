# stream-app — Project Context

> **Living document.** Read this at the start of every session. Edit the existing section whenever architecture, APIs, or setup change. See [CHANGELOG.md](./CHANGELOG.md) for a chronological record of changes.

## Overview

**stream-app** is a locally hosted video upload and HLS streaming demo. Clients upload via presigned object-storage URLs; the backend tracks metadata and SHA-256 duplicates, and a separate Lambda transcodes media for playback through Floci-emulated AWS services.

Its purpose is to demonstrate Floci's S3, SNS, SQS, and Lambda integration, including failures and recovery. That is why a small demo has leases, an outbox, dead-letter queues, and attempt history.

**Scope:** one user on one machine. There is no authentication, and this is not a production deployment. The Compose files publish PostgreSQL (`5432`), Floci (`4566`), and Floci UI (`4500`) on `127.0.0.1` only. Keep it that way: Floci has no real login and mounts the Docker socket, so anyone who can reach it can run containers on the machine.

Prioritized implementation work, acceptance criteria, and dependencies are tracked in [BACKLOG.md](./BACKLOG.md). That backlog describes proposals; this document describes implemented behavior. `SA-xxx` IDs refer to backlog items.

**Terms:** an *upload* is one registered video. Each try at processing it is an *attempt*; the first attempt reuses the upload ID. Each worker run of an attempt is an *execution* with its own output folder. A *lease* decides which execution may commit the attempt's result.

| Item | Value |
|------|-------|
| Package | `dev.iamkavindu.streamapp` |
| Version | `0.0.1-SNAPSHOT` |
| Frontend | Vue 3 + Vite + Tailwind CSS v4 (upload + stream tabs) |

## Repository layout

```
stream-app/
├── backend/                      # Spring Boot REST API
│   └── src/main/java/.../
│       ├── video/                # Video upload domain (controller, service, repository)
│       │   └── model/            # DTOs and enums (SignedUrlCreatedRecord, VideoStatus, …)
│       ├── aws/                  # S3 integration (S3Service, ResourceInitialize)
│       └── exception/            # RFC 7807 ProblemDetail handlers
├── frontend/                     # Vue 3 SPA (upload + stream tabs)
│   └── src/
│       ├── features/upload/      # Upload API, composable, UI components
│       ├── features/stream/      # Stream API, playback composable, HLS player UI
│       ├── pages/                # Route-level screens
│       ├── router/               # Vue Router
│       └── shared/               # API helpers, config, utilities, shell UI
├── transcode-lambda/             # Spring Cloud Function Lambda (MP4 → HLS transcode)
│   ├── scripts/                  # FFmpeg layer + WSL native build + Floci deploy
│   └── src/main/java/.../lambda/ # Transcoder, copied S3/HLS contracts
├── test-fixtures/                # Shared JSON templates for Java integration tests
├── docker/infra/
│   ├── db/                       # Local PostgreSQL 18 (Docker Compose)
│   └── aws/                      # Local S3 via Floci + init-aws-resources.{sh,ps1}
├── scripts/                      # Local runner (local/) and CI report checker (ci/)
├── run-local.sh, run-local.ps1   # One-command local start
├── demo.mp4                      # Sample file for manual upload tests
├── stream_app-endpoints.http     # HTTP client requests (IntelliJ / VS Code)
└── docs/                         # Project documentation (this file, backlog, changelog, guides)
```

## Tech stack

| Layer | Technology |
|-------|------------|
| Language | Java 25 |
| Framework | Spring Boot 4.1.0 |
| API | Spring Web MVC |
| Database | PostgreSQL 18 |
| Migrations | Flyway |
| Data access | jOOQ (codegen via Testcontainers + Flyway at build time) |
| Validation | Spring Validation |
| Testing | JUnit 5, Testcontainers (PostgreSQL 18 + [Floci](https://floci.io/floci/testcontainers/java/) via `spring-boot-testcontainers-floci` 2.0) |
| Native builds | GraalVM native image plugin configured |
| Object storage | Spring Cloud AWS S3 (`spring-cloud-aws-starter-s3` `4.0.2`) |
| Messaging | Spring Cloud AWS SQS (`spring-cloud-aws-starter-sqs` `4.0.2`) |
| Local S3 emulator | [Floci](https://github.com/floci/floci) via Docker Compose (`localhost:4566`) |
| Frontend framework | Vue 3.5, Vue Router 5, Vite 8, TypeScript 6 |
| Frontend styling | Tailwind CSS v4 (`@tailwindcss/vite`) |
| HLS playback | hls.js |
| Frontend testing | Vitest 4, `@vue/test-utils`, happy-dom |
| Frontend runtime | Node.js `^22.18.0` or `>=24.12.0` (see `frontend/package.json` `engines`) |

## Frontend architecture

Feature-based layout under `frontend/src/`:

| Path | Role |
|------|------|
| `pages/` | Route-level screens (`UploadPage`, `StreamPage`) |
| `features/upload/` | Upload use case: API client, `useUploadQueue` composable, UI |
| `features/stream/` | Stream use case: list/signed-url API, `useStreamPlayback`, HLS.js player |
| `features/upload/types.ts` | Queue item model, upload phases, step chips, progress helpers |
| `shared/api/` | `ApiError` / RFC 7807 `ProblemDetail` parsing |
| `shared/utils/` | `sha256Hex` (Web Crypto), `putFileWithProgress` (XHR PUT) |
| `shared/config/` | `VITE_API_BASE_URL` helper |
| `shared/ui/` | App shell (`AppTabNav`) |
| `router/` | Vue Router (`/upload`, `/stream`) |

**Upload tab flow:** user drops or browses for one or more `.mp4` files (left); other files are skipped and named → each file appears in a vertical queue (right) → per-file pipeline with step chips and a unified progress bar:

1. **Hashing** — SHA-256 via Web Crypto (`shared/utils/sha256.ts`), one file at a time because each file is read fully into memory
2. **Creating** — `POST /api/v1/videos` for presigned PUT URL
3. **Uploading** — `PUT` to S3 with byte progress (`putFileWithProgress`)
4. **Complete** or **Failed** — registration is retained before PUT. After a transfer failure, **Retry** checks the existing upload and obtains a fresh URL without another registration or hash. If the source already arrived, it skips PUT. Failure before a registration response, or a page refresh, restarts registration, which resumes the same upload.

Uploads run independently so new files can be added while others are in progress. Completed or failed items can be removed from the queue. Queue identity survives retries while this composable remains mounted, but not navigation or refresh (SA-018); adding the same file again resumes its upload. Browser PUT sends `If-None-Match: *` to reject writes to an existing source when the emulator supports the condition; the UI treats the resulting `412` as uploaded, because the file is already stored. `conditionalPresignedPut_preventsOverwriteOnFloci` verifies this and passes on `floci/floci:2.1.0`. Older Floci images had a [conditional-write gap](https://github.com/floci-io/floci/issues/565) fixed in [upstream PR #566](https://github.com/floci-io/floci/pull/566); keep this test as a merge gate against the actual image. Direct clients must send the same header; the signed URL alone does not enforce the condition.

**Env:** `VITE_API_BASE_URL` (optional). Empty in local dev uses Vite proxy (`/api` → `http://localhost:8080`). See `frontend/.env.example`.

**Stream tab flow:** on mount, `GET /api/v1/videos` populates the library panel → user selects a video → if `status === PLAY_READY`, `GET /api/v1/videos/{uploadId}/signed-url` returns a presigned `index.m3u8` URL → `HlsPlayer` loads it with hls.js (native HLS fallback on Safari). Non-ready videos show status-specific inline messages without calling the signed-url endpoint. While any video is `AWAITING_UPLOAD` or `TRANSCODING_IN_PROGRESS`, the library auto-refreshes every 4 seconds; polling stops when all videos are terminal (`PLAY_READY` or `FAILED`) or on tab unmount. Polling and Refresh share one in-flight library request; the next poll starts four seconds after completion, and list errors back off to 8/16/32 seconds (resetting on success). Only the latest video selection may update URL/error/loading; late callbacks after unmount are ignored. A refreshed library clears removed selections and invalidates non-ready playback; a selected processing video starts playback when it becomes ready. Failed transcodes show a red badge and guidance in the playlist; API errors and HLS playback errors are shown separately in the player panel.

**Error responses:** Backend returns RFC 7807 `ProblemDetail` JSON (e.g. `409` duplicate upload, `409` video-not-ready). Frontend parses `detail` / `title` and surfaces per-file or player alerts.

## Architecture (current)

The platform has three cooperating parts: **upload** (backend + frontend), **transcode** (Lambda / Spring Cloud Function), and **playback** (backend + frontend + HLS.js).

### End-to-end flow

```mermaid
sequenceDiagram
    participant FE as Frontend
    participant API as VideoController
    participant Svc as VideoService
    participant DB as PostgreSQL
    participant Up as streamapp-uploads
    participant SNS as video-upload-events
    participant Qb as video-processing-backend
    participant Ql as video-processing-lambda
    participant Lambda as Transcode Lambda
    participant Str as streamapp-streams
    participant Qc as video-transcode-complete-backend

    Note over FE,Up: 1. Upload
    FE->>API: POST /api/v1/videos (fileName, sha256Hex)
    API->>Svc: createSignedUploadUrl
    Svc->>DB: INSERT videos (AWAITING_UPLOAD)
    Svc->>Up: presigned PUT for {uploadId}/{fileName}
    API-->>FE: uploadId, signedUrl
    FE->>Up: PUT raw MP4

    Note over Up,Lambda: 2. Transcode
    Up->>SNS: s3:ObjectCreated:*
    SNS->>Qb: fan-out
    SNS->>Ql: fan-out
    Qb->>Svc: upload-complete event
    Svc->>DB: TRANSCODING_IN_PROGRESS
    Ql->>Lambda: upload-complete event
    Lambda->>Up: GET {uploadId}/{fileName}
    Lambda->>Lambda: FFmpeg → fMP4 HLS (single_file)
    Lambda->>Str: PUT media.mp4, then index.m3u8 under the execution prefix
    Lambda->>Str: commit result to _processing/{uploadId}/{attemptId}.json
    Lambda->>Qc: VideoStatusUpdateRecord
    Qc->>Svc: transcode-complete message
    Svc->>DB: PLAY_READY + playlist_key (or FAILED)

    Note over FE,Str: 3. Playback (stream tab)
    FE->>API: GET /api/v1/videos (playlist metadata)
    FE->>API: GET /api/v1/videos/{uploadId}/signed-url
    API->>Str: presigned GET for the stored playlist_key
    API-->>FE: signedUrl (HLS manifest)
    FE->>Str: HLS.js loads manifest + segment files
```

The execution prefix is `{uploadId}/attempts/{attemptId}/executions/{executionId}/`. A processing retry or a reconciled upload skips the SNS step: the backend sends a command to `video-processing-lambda` through its outbox (see [Durable processing retry](#durable-processing-retry)).

### S3 object layout (`S3ObjectKeys`)

Bucket name is **not** part of the object key. Keys are shared conventions across backend, Lambda, and frontend.

| Bucket | Object key pattern | Example | Purpose |
|--------|-------------------|---------|---------|
| `streamapp-uploads` | `{uploadId}/{fileName}` | `550e8400-…/demo.mp4` | Raw client upload (presigned PUT) |
| `streamapp-streams` | `{uploadId}/attempts/{attemptId}/executions/{executionId}/index.m3u8` | `550e8400-…/attempts/…/executions/…/index.m3u8` | HLS media playlist (presigned GET entry point) |
| `streamapp-streams` | `{uploadId}/attempts/{attemptId}/executions/{executionId}/media.mp4` | `550e8400-…/attempts/…/executions/…/media.mp4` | Single fMP4 media file (`-hls_flags single_file`); the playlist references it relatively |
| `streamapp-streams` | `_processing/{uploadId}/{attemptId}.json` | `_processing/550e8400-…/….json` | Lease and retained result; not publicly readable |

`fileName` is sanitized (basename only; unsafe characters → `_`). The backend stores the winning playlist key in `processing_attempts.playlist_key`. **Legacy videos** have no stored key and keep the fixed paths `{uploadId}/index.m3u8` and `{uploadId}/media.mp4`; no existing objects are moved. Constants live in `S3ObjectKeys`; the FFmpeg argument list is in `HlsTranscodeCommand`.

### Lambda transcode contract

The Spring Cloud Function Lambda in `transcode-lambda/`:

1. Consumes `video-processing-lambda` messages (SQS trigger; SNS-wrapped S3 `ObjectCreated` on `streamapp-uploads`, or a direct [processing command](#processing-commands)).
2. Parses `uploadId` via `S3UploadEventParser` (same logic as backend), or reads the upload and attempt IDs from the command.
3. Downloads the raw MP4 from `streamapp-uploads`.
4. Runs FFmpeg via `HlsTranscodeCommand.build(ffmpegPath, localInput, outputDir)`:

```java
List<String> command = HlsTranscodeCommand.build(ffmpegPath, localInput, outputDir);
// ProcessBuilder(command).start() …
```

FFmpeg flags (VOD fMP4 HLS, 4 s segments, single combined media file):

| Flag | Value | Role |
|------|-------|------|
| `-vcodec` | `libx264` | H.264 video |
| `-pix_fmt` | `yuv420p` | 8-bit 4:2:0, the most widely supported H.264 format. HDR is not tone-mapped, so its colors can look washed out |
| `-preset` | `fast` | Encode speed |
| `-crf` | `22` | Quality |
| `-c:a` / `-b:a` | `aac` / `128k` | Audio |
| `-f` | `hls` | HLS muxer |
| `-hls_time` | `4` | Target segment duration (seconds) |
| `-hls_playlist_type` | `vod` | On-demand playlist |
| `-hls_segment_type` | `fmp4` | Fragmented MP4 segments |
| `-hls_flags` | `single_file` | All segments in one media file |
| `-hls_segment_filename` | `{outputDir}/media.mp4` | Combined fMP4 output |
| *(final arg)* | `{outputDir}/index.m3u8` | Media playlist |

5. Uploads media first, then the playlist, under the execution prefix, and commits the result conditionally (see [Worker leases and publication](#worker-leases-and-publication)).
6. Publishes a `VideoStatusUpdateRecord` JSON message to `video-transcode-complete-backend`:

```json
{
  "uploadId": "550e8400-e29b-41d4-a716-446655440000",
  "status": "PLAY_READY",
  "attemptId": "550e8400-e29b-41d4-a716-446655440000",
  "schemaVersion": 2,
  "playlistKey": "550e8400-e29b-41d4-a716-446655440000/attempts/550e8400-e29b-41d4-a716-446655440000/executions/{executionId}/index.m3u8"
}
```

`playlistKey` is required for a successful retry attempt; without it the backend ignores the message, so a retry cannot fall back to legacy output. It is optional for the initial attempt. A `FAILED` message has no `playlistKey` and may carry `failureCode` (uppercase identifier, max 64 characters) and `failureDetail` (max 512 characters). Invalid failure metadata is rejected without mutation.

For a nonzero FFmpeg exit, the worker commits a `FAILED` result, then publishes it. A publish failure fails the invocation. The backend atomically transitions either `AWAITING_UPLOAD` or `TRANSCODING_IN_PROGRESS` → `PLAY_READY` or `FAILED`, allowing completion to arrive before the separate upload notification.

**Failure handling and redelivery:**

- Queue lookup, serialization, and send failures propagate out of the function. A failed `PLAY_READY` send is never converted to `FAILED`.
- Source download, output upload, temporary-file/output-artifact problems, and inability to start FFmpeg fail the invocation without publishing a terminal result.
- Interrupted workers restore the interrupt flag. Best-effort temporary-directory cleanup runs in `finally` on every path (stricter bounds: SA-012).
- An FFmpeg exit code does not identify the cause, so `FFMPEG_EXIT` does not always mean invalid media (SA-011).
- The consumer throws for the whole batch, so earlier successful records may be redelivered. Deployment enforces batch size one.
- A message is received five times before it moves to the dead-letter queue. Queue settings are under [Local AWS services](#local-aws-services-floci).

### Worker leases and publication

`ProcessingLeaseStore` provides conditional-write coordination in the stream bucket at `_processing/{uploadId}/{attemptId}.json`. Initial creation uses `If-None-Match: *`; expired ownership replacement and durable result commit use `If-Match` against the observed ETag. Every claim gets a fresh execution ID. Busy/expired/lost ownership fails the invocation; it is never treated as completed work. A terminal result is retained for identical republication after restart, without redoing the work. Unknown/corrupt coordination or infrastructure errors fail closed.

The lease lasts 10 minutes, above the deployed 300-second Lambda timeout. There is no heartbeat, so longer processing is not supported.

Each execution writes `media.mp4`, then `index.m3u8`, under its own prefix, with conditional creation on both. Each recovered claim gets a new execution ID, so an expired worker cannot overwrite its successor's files. Only a current, unexpired ETag owner can durably commit the exact result. Transient failures conditionally expire unfinished ownership; release cannot erase an already committed or replaced result. Recovery after process death needs both lease expiry (10 minutes) and queue redelivery (1,800-second visibility).

After commit, SQS failure fails the invocation. Redelivery reads/validates the retained result and republishes its identical body without downloading the source, rerunning FFmpeg, or rewriting output. Source/output/coordination errors do not become business failures. Nonzero FFmpeg exit retains a FAILED result before publication. Busy/lost ownership must not be acknowledged as success.

Version 2 success results carry `playlistKey`; the backend validates the upload/attempt/canonical execution UUID layout and stores it atomically with settlement. Playback signs that active successful reference. Relative media and the local generated-object read policy work at either path depth.

Coordination documents are not granted anonymous read by the local HLS policy. Do not delete them to trigger a retry: retained results are the delivery-deduplication boundary. Delivery is at least once. Behavior on real AWS (IAM, conditional writes, clock skew) is untested. Acceptance steps are in [worker-publication.md](./worker-publication.md).

### Processing commands

The Lambda queue accepts a direct JSON SQS body with `schemaVersion: 1`, `jobType: "TRANSCODE"`, `uploadId`, `attemptId`, and `sourceKey`. The source bucket remains configured by deployment. Source keys must match the video's existing flat sanitized upload prefix; there is no URL decoding of command keys. Unsupported or invalid direct commands fail the invocation and follow queue redrive, without acquiring a lease or reading source bytes. A malformed JSON message body also fails the invocation. Existing SNS-wrapped S3 notifications retain the initial `attemptId = uploadId`; they never infer a retry from current database state.

The command's explicit attempt controls the coordination key, output prefix, and version 2 completion. Duplicate commands replay the retained outcome. Native probe commands are in [processing-command-acceptance.md](./processing-command-acceptance.md).

### Durable processing retry

`POST /api/v1/videos/{uploadId}/processing-retries` creates a new attempt for a `FAILED` video whose original source still exists. The response contract is under [API](#api-current).

- Row locking serializes competing requests; only one can create the active attempt. Source, hash, public video ID, and previous attempt history stay unchanged.
- If a 202 response is lost, a second request returns 409 while the attempt is active; the list and history show the actual state. A request after that attempt fails is a new retry.
- The video update, `QUEUED` attempt, and outbox command commit in one transaction. `QUEUED` means the intent is saved, not that a worker started.
- Network calls run outside database transactions. Rows are claimed with `SKIP LOCKED` on the database clock, and expired claims cannot acknowledge a send.
- An outage delays dispatch; it does not mark the video `FAILED`. A crash after SQS accepts a send can resend the identical command, which the worker handles by replaying its retained result.

| Dispatch setting | Value |
|---|---|
| Interval (`streamapp.processing.dispatch.interval`) | 5 seconds |
| Claims per pass | At most 10, sequential |
| Claim duration | 60 seconds |
| Limit per network call | 10 seconds |
| Retry backoff | 5 seconds to 5 minutes |
| Pause switch | `streamapp.processing.dispatch.enabled=false`; pending commands are kept |

**Retry in the UI:** failed library items offer **Retry processing**, separate from upload transfer retry. Expired uploads instead ask for the same file to be uploaded again. A per-video pending state blocks repeated clicks, and server conflict details are shown. An accepted retry enters processing immediately, and the list is refreshed after success or an ambiguous failure. Guards ignore stale list responses and callbacks after unmount. No file is reselected or uploaded. Acceptance steps are in [processing-retries.md](./processing-retries.md).

### Stalled processing

`StalledProcessingJob` marks a `TRANSCODING_IN_PROGRESS` video `FAILED` when no result arrives before a deadline, so processing retry becomes available. The attempt records `failureCode: PROCESSING_STALLED`.

- The deadline starts when the video enters processing, or when its outbox command is sent, whichever is later. A command that has not been sent never stalls, so a queue outage alone does not fail a video.
- A stall is a missed deadline, not proof of failure. If the attempt's real result arrives later and no retry has started, it replaces the stalled failure.

| Property | Default | Purpose |
|---|---|---|
| `streamapp.processing.stall.timeout` | `3h` | Time allowed without a result; keep it above the 2.5-hour redelivery window (five receives at 1,800 seconds) |
| `streamapp.processing.stall.interval` | `5m` | Delay between checks |
| `streamapp.processing.stall.enabled` | `true` | Toggle the check |

### Frontend stream tab

1. **Playlist panel** — `GET /api/v1/videos` → list `uploadId`, `fileName`, `status`.
2. **Player** — on user selection, if `status === PLAY_READY`, call `GET /api/v1/videos/{uploadId}/signed-url`.
3. **HLS.js** — `hls.loadSource(signedUrl)` where `signedUrl` is the presigned `index.m3u8`; FFmpeg writes a relative reference to `media.mp4` under the same prefix.

Only videos with status `PLAY_READY` receive a signed stream URL (`409 video-not-ready` otherwise).

### HLS playback and segment auth

A presigned URL covers **one** S3 object. HLS.js loads `index.m3u8` first, then fetches `media.mp4` using a relative path from the manifest — that request does **not** include the manifest’s presign query string.

| Environment | Recommended approach |
|-------------|---------------------|
| **Production** | CloudFront in front of `streamapp-streams` with **signed cookies** (or signed URLs) scoped to `/{uploadId}/*`, or a backend media proxy |
| **Local dev (Floci)** | Explicit anonymous `s3:GetObject` policy for `streamapp-streams/*/index.m3u8` and `*/media.mp4`; CORS permits `GET`/`HEAD` from `http://localhost:5173` and exposes range/ETag headers |

The backend returns a 15-minute presigned GET for the stored winning manifest, falling back to `{uploadId}/index.m3u8` for legacy videos. The local read policy also permits unsigned generated-object reads, so URL expiry is deliberately **not** an access boundary in this demo. It grants no list/write permissions or access to the upload bucket. `streamapp.local-hls.public-read-enabled` defaults to false and is explicitly enabled in `application-dev.properties`; disabling it stops policy updates but does not revoke an already installed policy. Remove that policy explicitly when switching an existing bucket to private delivery. Keep real AWS buckets private and use CloudFront signed cookies (or a proxy) for complete HLS access; do not deploy the local dev settings there.

The worker writes `application/vnd.apple.mpegurl` for playlists and `video/mp4` for media. Objects written by older workers are not rewritten. The default backend suite exercises the dev initializer and pinned Floci over HTTP: stored policy/CORS, relative unsigned media requests, exact `206` byte ranges, HEAD, preflight, and missing output. Those synthetic bytes verify transport, not decoding or seeking. Browser/native acceptance steps are in [hls-delivery.md](./hls-delivery.md).

Buckets, CORS, and the opt-in local HLS read policy are applied by the backend on startup (`ResourceInitialize`, `dev` profile). SNS topic, SQS queues, and S3→SNS event notification are provisioned by `docker/infra/aws/init-aws-resources.sh` (Compose `aws-init`) or `init-aws-resources.ps1` (Windows host).

**SQS listeners** (`VideoService`, `ON_SUCCESS` ack):

| Queue | Handler | Transition |
|-------|---------|------------|
| `video-processing-backend` | `onUploadComplete` | `AWAITING_UPLOAD` → `TRANSCODING_IN_PROGRESS` |
| `video-transcode-complete-backend` | `onTranscodeComplete` | `AWAITING_UPLOAD` or `TRANSCODING_IN_PROGRESS` → `PLAY_READY` or `FAILED` |

Upload events arrive SNS-wrapped (S3 `ObjectCreated` fan-out from `video-upload-events`). Transcode-complete messages are plain JSON (`VideoStatusUpdateRecord`).

**Completion delivery semantics:** The repository uses one conditional update across both active states; a later upload event cannot regress a terminal row. Identical terminal results are acknowledged as duplicates; conflicting terminal results retain the first committed terminal state and are logged. Unknown upload IDs and invalid JSON, missing fields, or non-terminal statuses are logged and acknowledged without mutation. Database failures propagate so `ON_SUCCESS` does not acknowledge failed handling. Duplicate/conflicting results do not change `updated_at`.

**Attempt matching:** `videos.active_attempt_id` identifies the attempt whose result counts; the initial attempt ID equals the upload ID. Settlement atomically requires the matching active attempt and an active status, so stale results cannot change status or activity. No result revives a terminal row, except a [stalled](#stalled-processing) or expired one. Legacy messages (no attempt ID, absent version or version 1) can settle only the initial attempt. Version 2 without an attempt ID, an attempt ID without version 2, and unsupported versions are logged/acknowledged without mutation. Do not roll back to a backend without version 2 support while version 2 messages are in flight.

### Processing attempt history

The `processing_attempts` table holds one row per attempt. Migration V3 imported an initial attempt for each existing video. `GET /api/v1/videos/{uploadId}/attempts` returns chronological history (creation time, then attempt ID), active identity, stage, known observation times, failure reason and `imported`. Unknown IDs return the existing video-not-found ProblemDetail.

| Stage | Evidence |
|---|---|
| `AWAITING_UPLOAD` | Registration committed |
| `UPLOAD_OBSERVED` | Backend processed upload notification or reconciled the stored source; worker start is unknown |
| `QUEUED` | Retry and its outbox command committed; worker start is unknown |
| `SUCCEEDED` | Matching success result committed |
| `FAILED` | Matching failure result committed, or processing stalled |
| `UPLOAD_EXPIRED` | Backend inactivity cleanup committed |

Video and history writes share a transaction and require the attempt to belong to the same video. Failed history writes roll back video transitions; duplicate, stale and conflicting results do not rewrite history. `uploadObservedAt` is the first accepted backend observation, and `completedAt` is backend settlement time, not the worker's finish time. Completion arriving before upload notification leaves upload observation unknown. V3 preserves imported state and registration creation time but does not invent historical observation/completion timestamps. Imported failures use `LEGACY_FAILURE_UNKNOWN`; new results without a reason use `TRANSCODE_FAILED`. `queuedAt` is null for attempts that were not created by a retry.

New workers report `FFMPEG_EXIT` with the exit status. Upload expiry uses `UPLOAD_EXPIRED`, and a missed processing deadline uses `PROCESSING_STALLED`. Success messages carry no failure reason. Version 2 messages without reason fields remain supported.

## Domain model

Migrations are in `backend/src/main/resources/db/migration/` (V1 to V5).

**Table `videos`** (V1, V2)

| Column | Type | Notes |
|--------|------|-------|
| `upload_id` | UUID PK | Public video identifier |
| `active_attempt_id` | UUID NOT NULL | V2 migration; initial attempt equals upload ID |
| `status` | VARCHAR(50) | `VideoStatus` enum value (see below) |
| `file_name` | VARCHAR(255) | Original filename |
| `sha256_hash` | BYTEA | Unique index — deduplication |
| `created_at` | TIMESTAMPTZ | |
| `updated_at` | TIMESTAMPTZ | |

**Table `processing_attempts`** (V3 to V5): one row per attempt, referencing `videos`. Holds `stage`, observation times, `failure_code`, `failure_detail`, `imported`, `playlist_key` (V4), and `queued_at` (V5). See [Processing attempt history](#processing-attempt-history).

**Table `processing_outbox`** (V5): one row per queued command (a retry, or a reconciled upload). Holds the exact command `payload`, claim ownership, delivery count, next attempt time, `dispatched_at`, and `last_error`.

### `VideoStatus` enum

| Value | Meaning |
|-------|---------|
| `AWAITING_UPLOAD` | DB row created; client has not finished S3 PUT |
| `TRANSCODING_IN_PROGRESS` | Source received or retry queued; no terminal result yet (worker start is unknown) |
| `PLAY_READY` | HLS output in stream bucket; ready to play |
| `FAILED` | Upload expired, transcoding failed, or processing stalled |

## API (current)

| Method | Path | Status | Description |
|--------|------|--------|-------------|
| `GET` | `/api/v1/videos` | Implemented | List all videos from the `videos` table |
| `GET` | `/api/v1/videos/{uploadId}/attempts` | Implemented | Chronological attempt observations and failure details; unknown video is 404 |
| `GET` | `/api/v1/videos/{uploadId}/signed-url` | Implemented | Presigned S3 GET URL for the active winning HLS manifest, with legacy fixed-path fallback (`PLAY_READY` only) |
| `POST` | `/api/v1/videos` | Implemented | Create pending upload row and return presigned S3 PUT URL |
| `POST` | `/api/v1/videos/{uploadId}/upload-url` | Implemented | Reconcile/renew an existing pending transfer; never register another row |
| `POST` | `/api/v1/videos/{uploadId}/processing-retries` | Implemented | Start a new processing attempt for a `FAILED` video whose source still exists |

**Request body** (`SignedUrlCreateRequest` — validated with `@Valid`):

```json
{
  "fileName": "dummy.mp4",
  "sha256Hex": "<64-char hex SHA-256>"
}
```

| Field | Validation |
|-------|------------|
| `fileName` | Not blank; max 255 characters |
| `sha256Hex` | Exactly 64 hexadecimal characters |

Invalid requests return `400 Bad Request` (`validation-failed` ProblemDetail).

**Response** `201 Created` (`SignedUrlCreatedRecord`):

```json
{
  "uploadId": "550e8400-e29b-41d4-a716-446655440000",
  "signedUrl": "http://localhost:4566/streamapp-uploads/...",
  "fileName": "dummy.mp4"
}
```

**Follow-up (client-side):** `PUT` the video bytes to `signedUrl` with `If-None-Match: *`, `Content-Type` (e.g. `video/mp4`), and `x-amz-checksum-sha256` set to the base64 of the raw SHA-256 bytes (not of the hex text). Storage answers `400 BadDigest` and stores nothing when the bytes do not match. The hash is signed into the URL, so real S3 requires the header; Floci 2.1.0 checks it only when it is sent. See `stream_app-endpoints.http`.

**Registering an unfinished file again:** if the hash belongs to an upload that is still `AWAITING_UPLOAD` or has expired, the same upload is resumed instead of rejected, following the retry-transfer rules below. The response is still `201`, with the existing `uploadId` and original `fileName`, even if the new request used another name. `signedUrl` is `null` when the file had already arrived; the client then skips the `PUT`.

**Retry transfer** `POST /api/v1/videos/{uploadId}/upload-url` (no body) → `200 OK` (`UploadRetryRecord`):

```json
{
  "uploadId": "550e8400-e29b-41d4-a716-446655440000",
  "fileName": "dummy.mp4",
  "sourceReceived": false,
  "signedUrl": "http://localhost:4566/streamapp-uploads/..."
}
```

- The video row is locked during reconciliation and signing. For `AWAITING_UPLOAD`, HEAD checks the source key. A 404 is accepted as missing only after confirming the bucket is accessible; other storage errors propagate.
- A missing source receives a new 15-minute URL for the original key; activity (`updated_at`) is refreshed so cleanup does not immediately expire a recently renewed transfer. Identity and unique hash remain unchanged.
- An existing source returns `sourceReceived: true`, `signedUrl: null`, moves the video to processing, and queues a command for the initial attempt in the same transaction, in case the S3 event was lost. If the event also arrives, the worker's lease and retained result absorb the duplicate. Processing/ready rows also return received without signing. This indicates transfer completion, not playback readiness.
- Unknown IDs return `404 video-not-found`; `FAILED` returns `409 upload-not-retryable`, unless the upload expired. An expired upload goes back to `AWAITING_UPLOAD` on its initial attempt, clearing the recorded expiry, and then follows the rules above.
- Browser conditional PUTs guard the HEAD-to-PUT race. A `412` means the source is already stored and counts as uploaded; other failures remain transfer errors, and pressing Retry reconciles the source again. Storage rejects bytes that do not match the declared hash, but Floci cannot enforce this for a direct client that omits the checksum header. Size and media type are not verified (SA-011).

**Retry processing** `POST /api/v1/videos/{uploadId}/processing-retries` (no body) → `202 Accepted` (`ProcessingRetryRecord`):

```json
{
  "uploadId": "550e8400-e29b-41d4-a716-446655440000",
  "attemptId": "<new attempt UUID>",
  "status": "TRANSCODING_IN_PROGRESS"
}
```

Returns `404 video-not-found` for an unknown ID and `409 processing-not-retryable` when the video is not `FAILED` or its original source is missing.

**List videos** `200 OK` (`VideoRecord[]`):

```json
[
  {
    "uploadId": "550e8400-e29b-41d4-a716-446655440000",
    "status": "AWAITING_UPLOAD",
    "fileName": "dummy.mp4",
    "createdAt": "2026-06-27T12:00:00Z",
    "updatedAt": "2026-06-27T12:00:00Z",
    "uploadExpired": false
  }
]
```

`uploadExpired` is true when a `FAILED` video failed because its upload expired.

**Signed stream URL** `200 OK` (`SignedGetUrlRecord`) — only when `status` is `PLAY_READY`:

```json
{
  "uploadId": "550e8400-e29b-41d4-a716-446655440000",
  "objectKey": "550e8400-e29b-41d4-a716-446655440000/attempts/550e8400-e29b-41d4-a716-446655440000/executions/{executionId}/index.m3u8",
  "signedUrl": "http://localhost:4566/streamapp-streams/.../index.m3u8?..."
}
```

Pass `signedUrl` to HLS.js as the manifest source. The manifest references `media.mp4` under the same prefix (see [HLS playback and segment auth](#hls-playback-and-segment-auth)). Legacy videos return `{uploadId}/index.m3u8`.

Returns `404 Not Found` when `uploadId` is not in the database. Returns `409 Conflict` (`video-not-ready`) when the video exists but is not `PLAY_READY`.

**Orphan upload cleanup:** a scheduled job marks `AWAITING_UPLOAD` rows as `FAILED` when no upload has been observed within a configurable activity TTL (default 30 minutes). It does not check storage, so an upload whose event was lost is also marked `FAILED`; registering the file again, retrying the transfer, or retrying processing recovers it. A slow transfer can also outlast the TTL: when its upload event or worker result arrives, the expired upload continues normally. Cleanup compares `updated_at`; URL renewal refreshes it, while terminal states remain untouched. Config in `application-dev.properties`:

| Property | Default | Purpose |
|----------|---------|---------|
| `streamapp.upload.awaiting-upload-ttl` | `30m` | Inactivity after which pending uploads are failed |
| `streamapp.upload.cleanup-interval` | `5m` | Delay between cleanup runs |
| `streamapp.upload.cleanup.enabled` | `true` | Toggle scheduled cleanup |

**Error response** `409 Conflict` (RFC 7807 `application/problem+json`) when the SHA-256 belongs to a video that is processing, ready, or failed processing:

```json
{
  "type": "https://stream-app.dev/problems/duplicate-video-upload",
  "title": "Duplicate Video Upload",
  "status": 409,
  "detail": "Video is already uploaded: dummy.mp4"
}
```

## Known limits

- **Slow recovery from stalled processing (SA-015):** a video whose job is lost or keeps failing without a result stays `TRANSCODING_IN_PROGRESS` for up to about three hours, then becomes retryable (see [Stalled processing](#stalled-processing)). A conversion that always exceeds the 300-second Lambda timeout will stall again on every retry.
- **Old expired uploads (SA-005):** uploads that failed before attempt history existed (`LEGACY_FAILURE_UNKNOWN`) are not recognized as expired, so their file is still rejected as a duplicate.
- **Simultaneous first registrations:** if the same new file is registered twice at the same moment, one request gets a duplicate error; retrying it resumes the upload.
- **Public local streams:** generated HLS files are readable without signing in local development. See [HLS playback and segment auth](#hls-playback-and-segment-auth).
- **No cleanup or deletion (SA-014, SA-015):** abandoned execution files, coordination documents, and dispatched outbox rows are kept.
- **No authentication or authorization (SA-034).**
- **Not yet verified:** a processing retry from the API through the native Lambda to playback; native replay of an original S3 notification; native recovery from a publication outage or an expired claim; the PowerShell queue bootstrap; Safari playback; expiry of private playback access.

## Local development

Start everything with one command from the repository root:

```bash
./run-local.sh
```

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\run-local.ps1
```

The runner needs Python 3.10+, JDK 25+, a supported Node version, and Docker (Linux/x86_64). It does not need the AWS CLI, GraalVM, or WSL on the host. See [local-run.md](./local-run.md) for prerequisites, logs, caches, stopping, and recovery.

**To upgrade:** stop new uploads and rerun the runner. It starts and migrates the backend, drains and replaces the worker, then starts the frontend. Do not call the retry API until it prints **Ready**.

### Manual alternative

Use these steps to run or debug one part yourself. Start infrastructure, then run the backend with the `dev` profile. The worker steps are written for Windows with WSL. When upgrading manually, keep the same order: let running worker invocations finish, migrate the backend, replace the worker, then start the frontend.

### Database

```bash
docker compose -f docker/infra/db/docker-compose.yaml up -d
```

| Setting | Value |
|---------|-------|
| Host | `localhost:5432` |
| Database | `streamappdb` |
| User / password | `streamapp` / `streamapp` |

### Local AWS services (Floci)

```bash
docker compose -f docker/infra/aws/docker-compose.yaml up -d
```

| Service | Port | Purpose |
|---------|------|---------|
| Floci (S3 API) | `4566` | S3-compatible endpoint for uploads |
| Floci UI | `4500` | Web UI for browsing buckets/objects |
| `aws-init` | — | One-shot init: SNS topic, SQS queues, S3→SNS notification |

Compose, backend Testcontainers, and Lambda Testcontainers explicitly use `floci/floci:2.1.0`. The Java module remains at 2.0.0; its default is the legacy `hectorvent/floci:latest`, so both test configurations declare the replacement image as compatible. See the [release](https://github.com/floci-io/floci/releases/tag/2.1.0). This pin avoids silently testing a different/cached `latest` image.

Floci uses hybrid persistent storage under `docker/infra/aws/data/`.

**Endpoint by caller:** Compose's `aws-init` container uses `http://floci:4566` on the shared Docker network. Commands run on the host use `http://localhost:4566`. Inside `aws-init`, `localhost` refers to that container, not Floci.

**Init order:** `aws-init` waits up to 120s for `streamapp-uploads` (created when the backend starts). If the bucket is not ready in time, the queue is still created but the S3 notification is skipped — re-run the script after starting the backend:

```bash
# From repo root (host; uses localhost:4566)
AWS_ENDPOINT_URL=http://localhost:4566 sh docker/infra/aws/init-aws-resources.sh

# Or re-run only the init container
docker compose -f docker/infra/aws/docker-compose.yaml run --rm aws-init
```

```powershell
# Windows host (requires AWS CLI on PATH; Floci on localhost:4566)
$env:AWS_ENDPOINT_URL = "http://localhost:4566"
.\docker\infra\aws\init-aws-resources.ps1
```

**What init provisions (idempotent):**

| Resource | Name | Notes |
|----------|------|-------|
| SNS topic | `video-upload-events` | Receives `s3:ObjectCreated:*` from upload bucket |
| SQS queue | `video-processing-backend` | SNS fan-out; backend sets `TRANSCODING_IN_PROGRESS` |
| SQS queue | `video-processing-lambda` | SNS fan-out; Lambda transcode trigger wired by deployment script |
| SQS queue | `video-transcode-complete-backend` | Lambda → backend `PLAY_READY` / `FAILED` |
| Topic / queue policies | — | S3 → SNS; SNS → SQS; Lambda → transcode-complete queue |
| S3 notification | `streamapp-uploads` → SNS | Event `s3:ObjectCreated:*` |

Each source queue has a matching `<source-name>-dlq`. Bootstrap reapplies delivery settings on existing queues: source retention 4 days, DLQ retention 14 days, maxReceiveCount 5, backend/completion visibility 30 seconds, and Lambda-source visibility 1,800 seconds. The deployment script retains a 300-second function timeout, enforces batch size one/window zero on new and existing mappings, and rejects a missing/wrong DLQ or insufficient visibility before deployment. See [delivery verification and replay](./queue-delivery.md). Queues are never purged/replaced during bootstrap; configured retention still expires old messages normally. DLQ arrival does not itself change the video's DB status; the [stall check](#stalled-processing) does so later.

Buckets (`streamapp-uploads`, `streamapp-streams`), browser CORS, and local HLS read policy remain backend responsibilities (`ResourceInitialize`, `dev` profile).

### Backend

```bash
cd backend
./mvnw spring-boot:run -Dspring-boot.run.profiles=dev
```

| Setting | Value |
|---------|-------|
| Profile | `dev` (`application-dev.properties`) |
| Flyway schema | `streamapp` |
| S3 endpoint | `http://localhost:4566` |
| S3 region | `us-east-1` |
| Path-style access | enabled (`spring.cloud.aws.s3.path-style-access-enabled=true`) |

Build requires Docker for jOOQ code generation (`./mvnw` from `backend/`).

### Frontend

```bash
cd frontend
npm install
npm run dev
```

| Setting | Value |
|---------|-------|
| Dev server | Vite default (`http://localhost:5173`) |
| API proxy | `/api` → `http://localhost:8080` (see `vite.config.ts`) |
| API base URL | `VITE_API_BASE_URL` (optional; see `.env.example`) |

```bash
npm run test:run   # Vitest
npm run build      # type-check + production build
```

### Transcode Lambda (native, WSL)

Build and deploy to local Floci from `transcode-lambda/` (Windows host; native compile runs in WSL):

```powershell
cd transcode-lambda
.\scripts\00-pre-setup-ffmpeg-layer.ps1   # download FFmpeg → staging/ffmpeg-layer.zip (zip layout: bin/ffmpeg → /opt/bin/ffmpeg)
.\scripts\01-publish-ffmpeg-layer.ps1   # publish layer to Floci (re-run after 00 if layer path was wrong)
.\scripts\02-build-native-lambda.ps1      # WSL: ./mvnw -Pnative native:compile
.\scripts\03-package-native-lambda.ps1    # ZIP bootstrap for provided.al2023
.\scripts\04-deploy-native-lambda.ps1     # create/update streamapp-transcode-lambda + SQS mapping
```

WSL needs GraalVM JDK 25+ with `native-image`. FFmpeg is supplied via the `local-ffmpeg-layer` Lambda layer at `/opt/bin/ffmpeg` (layer ZIP must use `bin/ffmpeg` at the archive root, not `opt/bin/ffmpeg`, so Floci mounts it at the correct path). The function consumes `video-processing-lambda` and publishes `VideoStatusUpdateRecord` JSON to `video-transcode-complete-backend`. The handler is `Consumer<byte[]>`: raw SQS event JSON is parsed with Spring Jackson (`S3UploadEventParser.parseSqsEnvelopeBodies`) instead of AWS `LambdaEventSerializers`/`SQSEvent`, which do not populate records reliably in GraalVM native images.

JVM compile/tests (no native image): `./mvnw test` from `transcode-lambda/`.

### Known setup notes

- `V1__create_videos.sql` does not create the `streamapp` schema; Flyway `default-schema=streamapp` and jOOQ codegen `createSchemas=true` handle schema creation — align these if startup fails.
- jOOQ code generation spins up a temporary PostgreSQL container (Testcontainers). Docker must be running for `mvn compile` / `mvn package`. Skip with `-Djooq.codegen.skip=true` only if generated sources already exist.
- **Backend tests** (`cd backend && ./mvnw test`): PostgreSQL 18 + Floci via Testcontainers. Default excludes `@Tag("slow")` and `@Tag("pipeline")`. Run all: `./mvnw test -DexcludedGroups=`. Slow only: `-Dgroups=slow -DexcludedGroups=`. Pipeline: `-Dgroups=pipeline -DexcludedGroups=`. A filter that selects no tests fails the build. The backend `slow` and `pipeline` tests currently fail: the S3 upload event does not reach the backend queue in the test container, although it does in the running app (SA-023).
- **transcode-lambda tests** (`cd transcode-lambda && ./mvnw test`): Floci Testcontainers; deterministic fault-injection tests run without FFmpeg; invalid-media integration requires configured FFmpeg and otherwise skips; the FFmpeg output format test runs when FFmpeg is installed; the S3 transcode test is tagged `slow` and excluded by default (`-Dgroups=slow -DexcludedGroups=`).
- Recommended dev startup order: DB → Floci (`docker compose up`) → backend (creates S3 buckets) → re-run `aws-init` if the upload-bucket notification was skipped.

### jOOQ code generation

Uses `testcontainers-jooq-codegen-maven-plugin` (not `DDLDatabase`). The old `DDLDatabase` approach parses PostgreSQL DDL but **always simulates schema creation in H2**, so PostgreSQL-specific features (e.g. unique indexes on `BYTEA`) can fail even when `dialect=POSTGRESQL` is set. The Testcontainers plugin applies Flyway migrations to a real PostgreSQL 18 container and reverse-engineers with `PostgresDatabase`.

| Setting | Value |
|---------|-------|
| Plugin | `dev.sivalabs:testcontainers-jooq-codegen-maven-plugin` |
| Flyway schema | `streamapp` (`createSchemas=true`) |
| Generated package | `dev.iamkavindu.streamapp.backend.jooq` |
| Skip flag | `-Djooq.codegen.skip=true` |

## Pull request validation

All three workflows run on every pull request, pushes to `main`, and manual dispatch:

| Workflow | Checks |
|---|---|
| `frontend-ci.yml` | `npm ci`, Vitest, type-checked production build |
| `java-ci.yml` | `clean test` for `backend` and `transcode-lambda` on Java 25 with Docker and FFmpeg; rejects missing, failed, or unexpectedly skipped tests |
| `local-runner-ci.yml` | Runner tests and both entry points on Linux and Windows |

CI does not cover a deployed native Lambda, the PowerShell queue bootstrap, or browser playback (SA-022, SA-023). Tests tagged `slow` or `pipeline` are excluded. The pull request template asks for the commands run and any outstanding local checks.

## Key files

| Path | Purpose |
|------|---------|
| `backend/pom.xml` | Dependencies, jOOQ codegen, GraalVM native, Spring Cloud AWS S3 + SQS |
| `backend/src/main/resources/application-dev.properties` | Local DB + Floci endpoint + orphan upload cleanup config |
| `backend/src/main/resources/db/migration/` | Flyway migrations |
| `backend/src/main/java/.../video/VideoController.java` | `GET` / `POST` `/api/v1/videos`, `GET` signed stream URL |
| `backend/src/main/java/.../video/VideoService.java` | Upload orchestration + dual `@SqsListener` handlers |
| `backend/src/main/java/.../video/VideoRepository.java` | jOOQ insert, conditional `updateStatus`, and atomic `completeTranscode` |
| `backend/src/main/java/.../video/ProcessingRetryService.java` | Creates a retry attempt and its outbox command |
| `backend/src/main/java/.../video/dispatch/ProcessingOutboxDispatcher.java` | Sends outbox commands to the Lambda queue |
| `backend/src/main/java/.../aws/AwsMessagingResources.java` | SNS topic and SQS queue names |
| `backend/src/main/java/.../aws/S3UploadEventParser.java` | Parse SNS-wrapped S3 upload events |
| `backend/src/main/java/.../video/model/VideoStatusUpdateRecord.java` | Lambda transcode-complete message DTO |
| `backend/src/main/java/.../aws/S3ObjectKeys.java` | Shared S3 key conventions (`index.m3u8`, `media.mp4`) |
| `backend/src/main/java/.../aws/S3Service.java` | Presigned PUT (upload) and GET (HLS playlist) URLs |
| `backend/src/main/java/.../aws/ResourceInitialize.java` | S3 bucket + CORS bootstrap on startup |
| `backend/src/main/java/.../exception/BackendExceptionHandler.java` | RFC 7807 `ProblemDetail` responses |
| `docker/infra/db/docker-compose.yaml` | Local Postgres 18 |
| `docker/infra/aws/docker-compose.yaml` | Local S3 (Floci) + `aws-init` |
| `docker/infra/aws/init-aws-resources.sh` | Floci SNS/SQS + S3 event notification bootstrap (shell; Compose `aws-init`) |
| `docker/infra/aws/init-aws-resources.ps1` | Same bootstrap for Windows host (PowerShell + AWS CLI) |
| `stream_app-endpoints.http` | Manual upload test (POST + PUT) |
| `frontend/src/features/upload/composables/useUploadQueue.ts` | Multi-file upload queue state machine |
| `frontend/src/features/stream/composables/useStreamPlayback.ts` | Video list, polling, signed URL fetch, status messages |
| `frontend/src/features/stream/utils/hlsErrors.ts` | Human-readable hls.js fatal error messages |
| `frontend/src/features/stream/ui/HlsPlayer.vue` | hls.js video element wrapper |
| `frontend/src/shared/api/apiError.ts` | API error parsing for upload failures |
| `frontend/vite.config.ts` | Vite, Tailwind, API proxy, Vitest |
| `transcode-lambda/.../Transcoder.java` | SQS-triggered transcode function |
| `transcode-lambda/.../coordination/ProcessingLeaseStore.java` | Execution leases and retained results |
| `transcode-lambda/.../aws/S3UploadEventParser.java` | SNS-wrapped S3 upload event parsing (copy of backend) |
| `transcode-lambda/.../transcode/HlsTranscodeCommand.java` | FFmpeg argument builder |
| `scripts/local/run.py` | One-command local runner behind `run-local.sh` / `run-local.ps1` |
| `transcode-lambda/scripts/` | FFmpeg layer, WSL native build, Lambda ZIP package, Floci deploy |

## Documentation policy

1. **Read** the relevant sections of `docs/PROJECT.md` before significant work in this repo.
2. **Update** `docs/PROJECT.md` when stack, architecture, APIs, or setup change. Edit the existing section to describe current behavior; do not append a section per task.
3. **Append** every change to behavior, contracts, setup, or project documentation to `docs/CHANGELOG.md` (date, summary, files touched).
4. **Keep history out of this file.** Put PR numbers, test counts, and rollout history in `CHANGELOG.md`, and planned work in `BACKLOG.md`.
5. Agent instructions: [`CLAUDE.md`](../CLAUDE.md).
