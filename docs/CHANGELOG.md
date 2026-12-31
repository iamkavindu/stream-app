# Changelog

## 2026-12-31 — Reject uploads that do not match their hash

**Summary:** Storage now refuses a file whose bytes differ from the declared SHA-256, and the slow-test commands run tests again.

**Changed**

- `S3Service.createSignedPutUrl`, `VideoService`, `VideoRepository.findSha256` — sign the declared hash into the upload URL
- `putWithProgress.ts`, `useUploadQueue.ts` — send the hash with the file and explain a mismatch
- Both `pom.xml` files — `excludedGroups` is now a property, so the command line can override it, and selecting no tests fails the build
- Tests; `docs/PROJECT.md`, `docs/BACKLOG.md`

**Validation:** all 117 backend, 38 Lambda and 112 frontend tests and the frontend build pass. In the browser, a transfer with altered bytes got `400` and a clear message, Retry then uploaded the real file, and it played. The Lambda `slow` test passes. The backend `slow` and `pipeline` tests fail, also on unchanged `main`.

---

## 2026-12-31 — Close local ports and accept multi-file drops

**Summary:** Make the local services reachable from this machine only, and upload every dropped file instead of the first.

**Changed**

- `docker/infra/aws/docker-compose.yaml`, `docker/infra/db/docker-compose.yaml` — publish PostgreSQL, Floci and Floci UI on `127.0.0.1` instead of all interfaces
- `FileDropZone.vue`, `UploadPanel.vue` — accept several files from a drop or the file picker, and name the files that were skipped
- `useUploadQueue.ts` — hash one file at a time, because each file is read fully into memory
- Frontend tests; `docs/PROJECT.md`, `docs/BACKLOG.md`

**Validation:** all 111 frontend tests and the build pass. In the running app, all five local ports refused connections on the LAN address, existing data was kept, and three videos dropped together with a text file were converted by the native Lambda. Windows was not tested.

---

## 2026-12-31 — Fix slow uploads and 10-bit videos

**Summary:** Accept a file that finishes uploading after its session expired, and always produce the most widely supported video format.

**Changed**

- `VideoService.onUploadComplete`, `VideoRepository.completeTranscode` — a late upload event or worker result continues an expired upload; both were ignored before
- `HlsTranscodeCommand` (both copies) — convert to `yuv420p`; 10-bit sources previously became 10-bit H.264, which not every browser and device can decode
- Backend integration and FFmpeg tests; the FFmpeg output test is no longer tagged `slow`, so it now runs by default and in CI
- `docs/PROJECT.md`

**Validation:** all 116 backend and 38 Lambda tests pass; the new checks failed before the fixes. In the running app, a 10-bit video sent after its session expired was converted by the native Lambda to 8-bit and played in Chrome. Chrome 159 also plays the old 10-bit format; Firefox and Safari were not tested.

---

## 2026-12-31 — Resume interrupted uploads and fix the expired-upload action

**Summary:** Let a file be uploaded again right after a page refresh or lost response, and stop offering processing retry for expired uploads.

**Changed**

- `VideoService.createSignedUploadUrl`, `VideoRepository.findUnfinishedUploadForUpdate` — registering a file whose upload is unfinished resumes it instead of returning a duplicate error
- `putWithProgress.ts` — treat `412` as uploaded, because the file is already stored
- `VideoRecord.uploadExpired`, `StreamPanel.vue`, `types.ts` — expired uploads ask for the file again and hide **Retry processing**; the failed-processing hint now points to it
- Backend and frontend tests; `docs/PROJECT.md`, `docs/BACKLOG.md`

**Validation:** all 115 backend and 108 frontend tests and the frontend build pass. In the browser, a refresh during a PUT, a `412` from a file already stored, and re-uploading an expired file all worked; the refreshed and expired files were converted by the native Lambda.

---

## 2026-12-31 — Recover expired uploads

**Summary:** Let a file whose upload expired be uploaded again, instead of rejecting it as a duplicate forever.

**Changed**

- `VideoService.createSignedUploadUrl`, `VideoRepository.findExpiredUploadForUpdate` — registering the file again resumes the expired upload; `signedUrl` is null if the file had already arrived
- `VideoService.retryUpload`, `VideoRepository.reopenExpiredUpload` — transfer retry also reopens an expired upload; failed processing is still rejected
- `useUploadQueue.ts`, `types.ts`, `SignedUrlCreatedRecord` — skip the PUT when there is no signed URL
- Backend integration and frontend tests; `docs/PROJECT.md`, `docs/BACKLOG.md`

**Validation:** all 113 backend and 106 frontend tests and the frontend build pass. In the running app, an expired upload was registered again, uploaded with curl, and converted by the native Lambda to `PLAY_READY`. The browser upload page was not exercised.

---

## 2026-12-31 — Limit native worker build threads and memory

**Summary:** Stop the local runner's native Lambda build from running out of memory on a 16 GB machine with many CPU threads.

**Changed**

- `scripts/local/run.py` — build with `--parallelism=6 -J-Xmx7g` instead of GraalVM's defaults (one thread per CPU, about 75% of RAM)
- `scripts/local/tests/test_runner.py`, `docs/local-run.md` — regression test and memory note

**Validation:** all 17 runner tests pass. On a 16 GB, 20-thread Linux machine with the backend running, the defaults ran out of memory, a thread limit alone took 10:17 with heavy swapping, and both limits took 2:23. `./run-local.sh --rebuild-worker` then reached Ready. Windows was not tested locally.

---

## 2026-12-31 — Recover videos stuck in processing

**Summary:** Queue a job when upload reconciliation finds a received file, and make processing that never returns a result retryable.

**Changed**

- `VideoService.retryUpload`, `VideoRepository.startReceivedUpload` — write an outbox command for the initial attempt in the same transaction as the move to processing; previously a lost S3 event left the video stuck with no job
- `StalledProcessingJob`, `VideoRepository.markStalledProcessingFailed` — mark processing `FAILED` with `PROCESSING_STALLED` after 3 hours without a result; commands not yet sent never stall
- `VideoRepository.completeTranscode` — a late result for the same active attempt may replace a stalled failure, but no other terminal state
- `application-dev.properties` — `streamapp.processing.stall.*` settings
- Integration and unit tests; `docs/PROJECT.md`, `docs/BACKLOG.md`

**Validation:** all 109 backend tests pass locally with PostgreSQL and Floci, including a test that failed before the upload fix. The deployed native Lambda and the browser were not exercised.

---

## 2026-12-31 — Documentation reconciliation and Cursor removal

**Summary:** Make `PROJECT.md` describe current behavior only, and replace the unused Cursor rule with `CLAUDE.md`.

**Changed**

- `docs/PROJECT.md` — remove claims that processing retry, leases and stored playlist keys do not exist; add the retry endpoint, `processing_attempts`, `processing_outbox` and `QUEUED`; show the per-execution storage layout; correct the completion message contract; add purpose, scope, terms and known limits; put the one-command runner first; move worker and retry sections under Architecture; remove PR, CI and status history
- `CLAUDE.md` — new agent instructions; asks for the relevant `PROJECT.md` sections instead of the whole file
- `.cursor/rules/project-documentation.mdc`, `.gitignore` — remove the Cursor rule and its ignore entries

**Recorded from `PROJECT.md`:** native serialization of the version 2 failure fields (SA-008 slice 2) was verified locally; the PR #14 entry below still lists it as pending.

**Validation:** documentation only. Local links and anchors resolve, and the 16 local runner tests pass; Java and frontend tests were not run.

---

## 2026-10-17 — SA-013: processing retry UI

Add a separate Retry processing action on failed library items, per-video pending/error state, duplicate-click guard and refresh after accepted or ambiguous responses. Reuse the existing upload without registration/file transfer. Library revisions prevent pre-action list successes/errors from overwriting accepted processing state; disposed views cannot restart refresh. All 105 frontend tests and production/type-check build pass locally. Hosted stacked CI passed 105 frontend tests/build, 105 backend and 37 Lambda tests without failures/errors/skips, plus Linux/Windows runner checks. Real native/browser retry acceptance remains local; see processing-retries.md.

---

## 2026-10-17 — SA-013: durable processing retries

Add V5 queued history and transactional processing outbox; failed videos with existing sources can POST processing-retries for a fresh active attempt. Conditional claims, short transactions, bounded sends and backoff retain intent through SQS outages/restarts; duplicates resend the same explicit job. Preserve old history/hash/source and reject stale results. Native explicit-command identity/replay was confirmed by user logs plus unchanged snapshots/history; original-notification native replay remains unreported. PRs #18/#19 are merged. Hosted CI passed 105 backend and 37 Lambda tests with zero failures/errors/skips, plus frontend and Linux/Windows runner checks. PostgreSQL/Floci retry/concurrency/rollback/outage/duplicate-send regressions passed. The non-initial success artifact guard/regression also passed. Full end-to-end API retry remains local acceptance.

---

## 2026-10-17 — SA-021 slice 1: one-terminal Linux/Windows startup

Add Bash/PowerShell entry points backed by one standard-library Python runner. Automate local environment, existing Docker/provisioning, backend migration/readiness, cached containerized native worker build, executable layer packaging, S3-backed Lambda deployment and single-message mapping, locked frontend install, process supervision/logs, status and data-preserving stop. Add Linux/Windows runner CI and focused lifecycle/deployment/package regressions; document prerequisites and local acceptance. No application contracts, lockfiles, wrappers or generated sources changed. Validation: all 16 runner tests and entrypoint checks passed on hosted Linux and Windows from checkout paths containing spaces; stacked Java CI passed 97 backend and 37 Lambda tests without failures/errors/skips; frontend tests/build and scoped diff checks passed. PR #19 is stacked on #18 so one checkout can test both. Full native/browser smoke still requires local Linux/Windows verification.

---

## 2026-10-15 — SA-013 preparation: explicit attempt processing commands

Add a versioned direct SQS job contract in backend and Lambda, a shared fixture, native hints, and worker routing by explicit attempt. Initial S3 notifications remain bound to the initial attempt. Validate source ownership/layout before storage access; invalid commands fail for queue redrive. Regressions cover contract rejection, distinct initial/retry leases and outputs, and duplicate result replay. PRs #15/#16 are merged; no additional local acceptance is inferred from merger. No retry API or dispatcher is enabled. First hosted worker build caught a local variable collision, corrected without weakening assertions. Hosted rerun passed 97 backend and 37 Lambda tests with zero failures/errors/skips, including real-Floci attempt isolation/restart and duplicate replay; frontend tests/build passed. Shared DTO parity, fixture JSON, native probe Bash/Python syntax and scoped diff checks pass. Native command acceptance is required before dispatch rollout.

---

## 2026-10-15 — SA-009 slice 2: fenced worker execution and isolated playback output

**Summary:** Coordinate duplicate delivery, publish media before manifests, and republish durable results without retranscoding.

**Changed**

- Worker acquires a 10-minute execution lease; retained outcomes are validated and republished, busy/stale owners fail, recoverable errors conditionally release unfinished ownership
- Each execution writes immutable media/manifest keys; readiness is published only after fenced result commit, preserving output across SQS publication outages
- Flyway V4 and backend result/playback handling persist a validated winning manifest reference; legacy ready videos retain fixed-path playback
- Native hints cover coordination documents; shared key/result fixtures, Floci publication recovery, lease release, HTTP range and migration/API regressions cover the new layout
- Updated excluded real-FFmpeg valid-media test for the new retained artifact reference; documented stacked rollout and required native/browser acceptance

**Validation:** Scoped diff checks pass. First integration CI passed backend and real-S3 recovery tests; one Mockito re-stubbing setup error was corrected using doThrow, with the strict lost-ownership assertion retained. Hosted rerun passed 94 backend and 31 Lambda tests with zero failures/errors/skips, plus frontend tests/build. Foundation PR #15 passed hosted ownership/CAS/corrupt-state checks after normalizing the corrupt-state exception. Native duplicate delivery/lease recovery and real playback require local acceptance.

---

## 2026-10-15 — SA-009 slice 1: conditional processing lease foundation

**Summary:** Verify coordination and durable result primitives before wiring duplicate-safe native processing.

**Changed**

- ProcessingLeaseStore — conditional acquisition/replacement, expiring execution identity, ETag-fenced result commit and retained terminal result
- Floci integration regressions — competing claims, expired takeover, stale-owner rejection, immutable result/restart, deadline rejection and corrupt state
- Project/backlog — record PR #14 local confirmation/merge, distinguish this unwired primitive from the next worker integration slice

**Validation:** Scoped diff checks pass. First hosted run passed ownership/CAS/result cases; malformed JSON raised a Jackson exception rather than the store error type, now normalized without weakening the regression. Hosted rerun passed 90 backend and 26 Lambda tests with no failures/errors/skips, plus frontend tests/build. No worker behavior, output path, API, schema, dependency, wrapper or lockfile changes in this slice.

---

## 2026-10-15 — SA-008 slice 2: persisted attempt history and failure observations

**Summary:** Preserve actual processing observations and distinguish upload expiry from worker-reported failure before adding retries.

**Changed**

- Flyway V3 imports existing state without fabricated event timestamps; new registrations create a history row transactionally
- Repository transitions and upload expiry atomically update video/history with same-video ownership guards; duplicate/stale/conflicting events preserve prior observations
- Read-only attempts API returns active identity, stage, known timestamps, failure details and imported-state flag
- Version 2 worker results add optional bounded failure metadata; FFmpeg exits carry their code without claiming an invalid-media diagnosis
- PostgreSQL/API/producer-consumer regressions and documentation record PR #13 merge and confirmed local testing

**Validation:** PR #14 hosted CI passed 90 backend and 21 Lambda tests with zero failures/errors/skips; frontend tests/build passed. Existing-data migration, same-video ownership, transactional rollback, API and producer/consumer regressions passed. Scoped diff checks pass. Backend-first deployment and native worker serialization need local acceptance before proceeding to worker coordination/retry contracts.

---

## 2026-10-15 — SA-008 slice 1: processing result identity foundation

**Summary:** Tie completion settlement to the active processing attempt before introducing retry operations.

**Changed**

- Forward Flyway V2 migration backfills active attempt identity without altering existing video IDs or states
- Backend repository/listener accepts version 2 results only for the matching active attempt; legacy results are limited to the initial attempt
- Lambda publishes explicit version 2 initial-attempt results; shared fixture covers the producer/consumer contract
- PostgreSQL regressions cover migration preservation, early/duplicate/conflicting results, stale/legacy results after identity changes, and invalid versions
- Documentation records backend-first rollout, remaining lifecycle work, PR #12 merge, and user-confirmed local application operation

**Validation:** Hosted PR #13 CI passed 84 backend and 21 Lambda tests with zero failures/errors/skips, including the V1-to-V2 existing-data migration and shared producer/consumer contract. Frontend CI tests/build and scoped diff checks passed. Native producer serialization/deployment needs local acceptance after automated checks. The user's SA-007 application confirmation does not separately establish Safari or access-expiry scenarios.

---

## 2026-10-14 — SA-007 slice 1: explicit local HLS delivery

**Summary:** Make relative HLS media requests deliberate in the local demo and publish browser media content types.

**Changed**

- Backend dev bootstrap — opt-in generated-object read policy and exposed range/ETag CORS headers; no raw upload, list, or write grants
- Transcoder — explicit playlist and fMP4 content types
- Regression tests — persisted policy/CORS, signed playlist to unsigned media resolution, exact byte ranges, HEAD/preflight, missing output, disabled policy updates, and worker output metadata
- Project/backlog and HLS acceptance guide — record PR #11 merge, local access/expiry semantics, and remaining browser/native checks

**Validation:** PR #12 hosted Java 25/Docker CI passed 80 backend and 20 Lambda tests with zero failures/errors/skips, including the Floci HTTP range/CORS/missing-output checks and worker MIME regression. Frontend CI tests/build also passed. Diff checks pass. Synthetic HTTP fixtures do not prove media decoding or browser seeking. Existing objects need retranscoding for new content types.

---

## 2026-10-11 — SA-023 slice 2: Java integration CI and explicit test evidence

**Summary:** Automate backend and Lambda JVM integration checks and prevent empty or unexpectedly skipped suites from appearing green.

**Changed**

- `.github/workflows/java-ci.yml` — Java 25 module matrix, Docker prerequisite, fresh Maven builds/codegen, FFmpeg on the Lambda runner, failure-independent jobs, read-only permissions, pinned actions, and seven-day Surefire artifacts
- `scripts/ci/summarize-surefire.py` and regression tests — aggregate XML reports, reject missing/empty/malformed/failed/skipped runs, and publish test counts plus excluded tiers in the job summary
- Project/backlog — record PR #10 merge, new JVM gate, and remaining native/browser/PowerShell acceptance

**Validation:** Four report-checker regression tests, workflow YAML/matrix/action-input inspection, and diff checks pass here. The first GitHub-hosted Java 25/Docker run passed 76 backend and 19 Lambda tests with zero failures/errors/skips, including fresh codegen and FFmpeg invalid-media verification; report gates/artifacts and frontend CI also passed. Existing POM tag exclusions remain explicit; no application, dependency, wrapper, or lockfile changes are included.

---

## 2026-10-11 — SA-023 slice 1: frontend CI and review evidence

**Summary:** Run repeatable frontend checks on pull requests and capture validation scope before review.

**Changed**

- `.github/workflows/frontend-ci.yml` — locked npm installation, Vitest, production/type-check build, dependency-manifest diff check, read-only permissions, pinned action revisions, bounded runtime, and cancellation of superseded runs
- `.github/pull_request_template.md` — task/slice, before/after behavior, compatibility, stack order, actual validation, and outstanding local reproduction
- Project/backlog — describe this CI tier and its limits; record PRs #6–#8 merged and keep remaining browser/PowerShell/native gates explicit

**Validation:** Workflow YAML and verified action inputs pass inspection. A clean `npm ci`, all 95 frontend tests, the production/type-checked build, and dependency-manifest/diff checks pass locally on Node 24.19.0. The first GitHub-hosted run passed every step; frontend CI does not replace Java/Floci, native Lambda, PowerShell, or browser playback acceptance. No lockfile, wrapper, dependency, or application-code changes are included.

---

## 2026-10-11 — SA-019 slice 1: prevent stale playback and polling responses

**Summary:** Keep selection and library state consistent under slow responses, route unmount, and failed polling.

**Changed**

- Stream playback composable — invalidate previous selection requests; ignore late URL/list callbacks after disposal; share in-flight list requests; schedule non-overlapping polls with capped error backoff
- Library reconciliation — clear removed selections and non-ready playback, and load a selected processing video when it becomes ready
- Deferred-response/fake-timer tests — stale successes/errors/loading, status changes, unmount, slow fetches, and backoff/recovery
- Project/backlog — document the behavior, remaining access-expiry integration, and ready-for-review PR workflow

**Validation:** Full frontend Vitest suite and production type-checked build pass. No API/schema/dependency changes; lockfiles, wrappers, and generated output are excluded. This slice does not verify actual media access or native Lambda delivery.

---

## 2026-10-11 — SA-006 slice 1: explicit queue delivery and dead-letter provisioning

**Summary:** Configure bounded retries for all three message queues, including existing resources, and guard the native deployment against unsafe delivery settings.

**Changed**

- Shell and PowerShell AWS bootstrap — source visibility/retention, matching DLQs with longer retention and restricted redrive permission, and redrive policies reapplied on every run without queue replacement/purge
- Native Lambda deployment script — require adequate source visibility and the expected DLQ, retain timeout 300 seconds, set batch size one/window zero on existing and new mappings, and stop on AWS mutation failures
- `docker/infra/aws/tests/test_queue_bootstrap.py` — stateful CLI-double execution checks repeated updates preserve payloads and API failure stops provisioning
- `docker/infra/aws/verify-queue-delivery.py` — isolated local Floci acceptance probe for repeat provisioning, payload preservation, five receives, DLQ arrival, and replay
- Project/backlog and queue-delivery guide — record actual PR #6 results and outstanding local/native gates

**Validation:** Two CLI-double shell tests, shell syntax, Python compilation/help, and diff checks pass. The user ran the isolated probe against actual Floci and confirmed all three PASS results: repeat provisioning, payload preservation/exhaustion, and DLQ replay/acknowledgement. PowerShell parity and native deployment/retry checks remain unverified. PR #6's user logs confirm 76 backend and 19 Lambda tests pass without skips on Java 27/Linux with Floci 2.1.0, including the original overwrite assertion and real FFmpeg invalid-media test. Fault-injection ERROR logs are expected test outcomes. Frontend tests/build were already green. Browser retry and Compose/native acceptance remain unconfirmed.

---

## 2026-10-06 — PR #6 backend test corrections and aligned Floci image

**Summary:** Fix Mockito re-stubbing and align the emulator release used by tests and Compose while preserving the conditional-overwrite acceptance gate.

**Changed**

- `S3ServiceUnitTest` — use `doThrow` when replacing an existing throwing stub; assert the same 403/503 exception propagates without a bucket check
- Backend and Lambda Testcontainers configurations — explicitly select `floci/floci:2.1.0` with the compatibility declaration required by Java module 2.0.0
- `docker/infra/aws/docker-compose.yaml` — use the same release instead of floating `latest`
- `docs/PROJECT.md` — record the image choice and actual test results

**Validation:** User confirmed frontend tests pass. Initial backend run compiled and ran 76 tests: 74 passed, one conditional-write assertion failed (412 expected, 200 received on `hectorvent/floci:latest`), and one unit test errored during re-stubbing. The overwrite assertion and original-byte check remain unchanged. Diff and Java syntax checks pass for the correction; backend/Lambda runtime tests and Compose/native acceptance are pending because this workspace lacks Java 25/Docker and cached Maven dependencies.

---

## 2026-10-05 — SA-005 slice 1: retry a known upload without duplicate registration

**Summary:** Preserve registration before PUT and reconcile/renew that upload on retry instead of registering the same hash again.

**Changed**

- Backend video controller/service/repository and `UploadRetryRecord` — new retry endpoint, row lock during source reconciliation/signing, and activity refresh for pending transfers
- `S3Service` — check source existence without treating missing bucket/access errors as a missing object
- `UploadNotRetryableException` and ProblemDetail handler — explicit conflict for failed/expired terminal rows
- Frontend upload API/composable — retain upload identity through transfer/renewal errors, skip already-received transfers, and avoid repeated hashing/registration after a PUT failure
- Browser transfer utility — add `If-None-Match: *` to guard concurrent source overwrites
- Backend and frontend regression tests — identity retention, renewal, received-source reconciliation, failed/unknown sessions, storage errors, cleanup activity, and Floci conditional-write acceptance
- `docs/PROJECT.md`, `docs/BACKLOG.md` — document the API and remaining SA-005 slices; record PR #5 merge and user-confirmed passing Lambda tests

**Validation:** All 84 frontend tests and the production build pass. Java syntax parsing and diff checks pass; backend compilation/tests and Floci conditional-write behavior require local verification (Java 25/Docker). No backend runtime success is claimed. Lost-registration idempotency and expired-session recovery remain pending, so SA-005 is not complete.

---

## 2026-10-05 — SA-004: propagate lost processing-result publication

**Summary:** Fail the Lambda invocation on publication and operational failures so redelivery can recover without reporting successful processing as a terminal failure.

**Changed**

- `transcode-lambda/.../Transcoder.java` — separate nonzero FFmpeg outcomes from retryable storage/start/publication failures; propagate result sends; clear cached queue URL on send failure; restore interrupts
- `transcode-lambda/.../TranscoderUnitTest.java` — deterministic fault injection and redelivery checks for success/failure sends, queue lookup, S3 input/output, missing worker/artifacts, interrupts, and temporary-directory cleanup
- `transcode-lambda/.../TranscoderFailureIntegrationTest.java` — require configured FFmpeg for actual invalid-media verification; missing executable now fails the invocation
- `docs/PROJECT.md`, `docs/BACKLOG.md` — document redelivery semantics and pending gates; record PR #4 merge and user-confirmed passing Linux backend tests after the import correction

**Validation:** Java compiler parsing of all three changed Java files and `git diff --check` pass. Parsing checks syntax only. Maven compilation/tests are pending: dependencies are unavailable in this environment, which also lacks Java 25/Docker. Native/deployed redelivery requires local acceptance verification. Nonzero FFmpeg exits retain the current terminal policy; finer classification remains SA-010.

---

## 2026-10-05 — SA-003: settle completion independently of upload event order

**Summary:** Accept terminal processing results atomically from either active state so early completion is retained and late/duplicate events cannot regress terminal status.

**Changed**

- `backend/.../video/VideoRepository.java` — add conditional `completeTranscode` across awaiting-upload and processing states
- `backend/.../video/VideoService.java` — validate completion fields; distinguish unknown, duplicate, and conflicting results; propagate database failures for redelivery
- Backend repository, direct listener, service unit, and SQS listener tests — cover both delivery orders, terminal preservation, invalid/unknown messages, and database failure
- `docs/PROJECT.md`, `docs/BACKLOG.md` — document single-attempt semantics and pending verification; record user-confirmed local checks and merged PRs #1–#3

**Validation:** `git diff --check` passes. The focused Maven test command stopped at parent-POM resolution because Maven Central DNS is unavailable. Backend compilation/tests remain pending: this environment also has Java 17 and no Docker; the project requires Java 25 and Docker-backed jOOQ generation/Testcontainers. No backend test success is claimed.

---

## 2026-10-05 — SA-002: restore frontend type-checked build

**Summary:** Use the Vue Test Utils existence-query API for the player placeholder assertion so the test suite also passes production type checking.

**Changed**

- `frontend/src/features/stream/ui/StreamPanel.test.ts` — replace `get(...).exists()` with `find(...).exists()`; retain the same existence assertion and application behavior
- `docs/PROJECT.md`, `docs/BACKLOG.md` — record build recovery and validation status

**Validation:** `npm run test:run` passes 78 tests across 18 files; `npm run build` passes type checking and bundling. The existing large player-chunk warning is non-blocking.

---

## 2026-10-05 — SA-001: fix Compose bootstrap endpoint

**Summary:** Point the AWS initialization container at the Floci service so it does not try to reach an AWS endpoint inside its own container.

**Changed**

- `docker/infra/aws/docker-compose.yaml` — use `http://floci:4566` for `aws-init`
- `docs/PROJECT.md` — document host versus container endpoint selection
- `docs/BACKLOG.md` — record implementation and outstanding Docker verification

**Validation:** Compose YAML parsed and service/network configuration checked; shell syntax checked. Runtime initialization remains to be verified with Docker.

---

## 2026-10-05 — Prioritized local-demo implementation backlog

**Summary:** Scoped the remaining reliability, lifecycle, presentation, and release work against the reviewed code, preserving the existing architecture and coding conventions.

**Changed**

- `docs/BACKLOG.md` — 35 prioritized tasks with acceptance criteria, dependencies, delivery rules, and deferred extensions
- `docs/PROJECT.md` — link to planning backlog, correct stale scaffold/transcode descriptions, and distinguish user-reported local operation from automated acceptance evidence

---

All notable changes to **stream-app** are documented here, starting **2026-06-26**.

Format: newest entries first. Each entry lists what changed and why.

---

## 2026-06-28 — README license section

**Summary:** Updated README to reflect the added MIT `LICENSE` file instead of the previous placeholder note.

**Changed**

- `README.md` — License section links to `LICENSE` with copyright holder
- `docs/PROJECT.md` — moved `LICENSE` from not-done to done

---

## 2026-06-28 — Blog draft: video upload and HLS streaming pipeline

**Summary:** Added an iamkavindu.dev-format technical blog post covering stream-app architecture, presigned uploads, SNS/SQS transcode fan-out, fMP4 HLS, and playback trade-offs.

**Changed**

- `docs/building-a-video-upload-and-hls-streaming-pipeline.md` — full blog draft (frontmatter + GFM body, Mermaid diagrams)

---

## 2026-06-28 — README refresh

**Summary:** Updated root README with current features (retry, polling, validation), test stack, Windows AWS init, and test commands.

**Changed**

- `README.md` — enriched details, tech stack, diagrams, local dev, and testing quick start

---

## 2026-06-28 — Expanded Testcontainers integration tests

**Summary:** Implemented the planned test expansion: shared messaging fixtures, full Floci SNS/SQS/S3 bootstrap in tests, async SQS listener integration tests, transcode-lambda Floci integration, and optional slow/pipeline tiers.

**Changed**

- `test-fixtures/` — shared SNS/SQS/S3 JSON templates mounted by both Java modules
- `backend/` — `TestAwsBootstrap`, `MessagingFixtures`, `@MessagingIntegrationTest`, `PresignedUrlTestSupport`, SQS listener + upload flow + pipeline tests, `BackendExceptionHandlerTest`, contract parser tests; Surefire excludes `slow`/`pipeline` by default
- `transcode-lambda/` — `LambdaTestcontainersConfiguration`, `TranscoderFailureIntegrationTest`, `@Tag("slow")` FFmpeg tests, contract parser tests; AWS SDK BOM
- `docs/PROJECT.md` — test run instructions and coverage

---

## 2026-06-27 — Backend integration tests with Floci Testcontainers

**Summary:** Added Floci Testcontainers (`spring-boot-testcontainers-floci` 2.0) alongside PostgreSQL 18 for backend unit and integration tests covering repository, S3, REST API, SQS listener logic, and stale-upload cleanup.

**Changed**

- `backend/pom.xml` — `testcontainers-floci`, `spring-boot-testcontainers-floci`, Awaitility
- `backend/src/test/.../TestcontainersConfiguration.java` — PostgreSQL 18 + `FlociContainer` with `@ServiceConnection`
- `backend/src/test/.../support/` — `@IntegrationTest`, `FlociMessagingInitializer` (S3 buckets + SQS queues), `TestData`
- `backend/src/test/.../video/` — `VideoServiceUnitTest`, `VideoRepositoryIntegrationTest`, `VideoApiIntegrationTest`, `VideoServiceListenerIntegrationTest`
- `backend/src/test/.../aws/S3ServiceIntegrationTest.java` — S3 presign + Floci SDK integration
- `backend/src/test/resources/application.properties` — test profile (SQS auto-startup off, cleanup job off)
- `docs/PROJECT.md` — backend test stack and coverage

---

## 2026-06-27 — Trim .gitignore to project essentials

**Summary:** Removed Spring Initializr boilerplate, duplicate IDE/OS entries, and unused tool patterns; each file now lists only artifacts this repo actually produces.

**Changed**

- `.gitignore` — root-only: OS, IDE, Cursor rules, `.env`, Floci data
- `backend/.gitignore` — Maven output, local Spring properties, GraalVM crash dumps
- `frontend/.gitignore` — npm/Vite/Vitest output and env files only
- `transcode-lambda/.gitignore` — Maven + FFmpeg/native Lambda build artifacts

---

## 2026-06-27 — Frontend test coverage expansion

**Summary:** Extended Vitest coverage for new stream polling/retry UX and remaining UI components; 78 tests across 18 files, all passing.

**Changed**

- `frontend/src/features/stream/composables/useStreamPlayback.test.ts` — manifest load, list errors, 404 formatting, unmount stops polling
- `frontend/src/features/stream/types.test.ts` — `isInProgress`, `isTerminal`, `isFailed`, badge classes
- `frontend/src/features/stream/ui/StreamPanel.test.ts`, `VideoPlaylistItem.test.ts`, `HlsPlayer.test.ts` — stream tab UI and hls.js player
- `frontend/src/features/upload/ui/FileDropZone.test.ts`, `UploadProgress.test.ts` — drop zone and progress bar
- `frontend/src/features/upload/types.test.ts`, `UploadQueueItemCard.test.ts`, `UploadPanel.test.ts`, `shared/ui/AppTabNav.test.ts` — phase helpers, complete/retry UI, tab active state
- `docs/PROJECT.md` — updated frontend test count

---

**Summary:** Layer ZIP used `opt/bin/ffmpeg`, which Floci mounted as `/opt/opt/bin/ffmpeg`; repackaged as `bin/ffmpeg` and deploy script now always attaches the latest layer on update.

**Changed**

- `transcode-lambda/scripts/00-pre-setup-ffmpeg-layer.ps1` — layer archive layout `bin/ffmpeg` (not `opt/bin/ffmpeg`)
- `transcode-lambda/scripts/04-deploy-native-lambda.ps1` — resolve latest layer version; set `--layers` on `update-function-configuration`
- `docs/PROJECT.md` — FFmpeg layer layout note

---

## 2026-06-27 — Native Lambda: parse raw SQS JSON instead of SQSEvent

**Summary:** Switched the transcode function to `Consumer<byte[]>` and parse SQS envelope JSON with Spring Jackson so native images actually receive message bodies; AWS `SQSEvent` deserialization was succeeding silently with empty records.

**Changed**

- `transcode-lambda/.../Transcoder.java` — `Consumer<byte[]>` instead of `Consumer<SQSEvent>`
- `transcode-lambda/.../aws/S3UploadEventParser.java` — `parseSqsEnvelopeBodies(byte[])`
- `transcode-lambda/.../aothints/S3ReflectionHints.java` — drop `SQSEvent` / `LambdaEventSerializers` hints
- `transcode-lambda/.../aws/S3UploadEventParserTest.java` — envelope body extraction tests
- `docs/PROJECT.md` — native Lambda event parsing note

---

## 2026-06-27 — Fix native Lambda SQS deserialization (Joda Time tz data)

**Summary:** Register AWS Lambda’s repackaged Joda Time timezone resources in GraalVM AOT hints so `SQSEvent` deserialization no longer fails with `ZoneInfoMap` not found.

**Changed**

- `transcode-lambda/.../aothints/S3ReflectionHints.java` — `registerPattern` for `com/amazonaws/lambda/thirdparty/org/joda/time/tz/data/**`
- `docs/PROJECT.md` — native Lambda AOT note for Joda tz resources

---

## 2026-06-27 — PowerShell AWS init script for Windows hosts

**Summary:** Added a PowerShell port of the Floci SNS/SQS/S3 notification bootstrap so developers on Windows can run init without WSL or the Compose `aws-init` container.

**Changed**

- `docker/infra/aws/init-aws-resources.ps1` — idempotent Floci bootstrap (mirrors `init-aws-resources.sh`)
- `docs/PROJECT.md` — Windows host init instructions and key-files entry

---

## 2026-06-27 — UX polish, validation, orphan cleanup, root README

**Summary:** Added stream-list auto-polling, upload retry, clearer failed transcode/playback UX, Bean Validation on video creation, scheduled cleanup of stale pending uploads, and a concise root README.

**Changed**

- `README.md` — project overview, tech stack, Mermaid diagrams, local dev quick start, license note
- `frontend/src/features/stream/composables/useStreamPlayback.ts` — poll `GET /api/v1/videos` every 4s while videos are in progress; status-specific player messages; API error formatting
- `frontend/src/features/stream/types.ts` — `isInProgress`, `isTerminal`, `isFailed`, `playerStatusMessage`
- `frontend/src/features/stream/ui/StreamPanel.vue`, `VideoPlaylistItem.vue`, `HlsPlayer.vue` — failed-state playlist UX; separate API vs playback error panels
- `frontend/src/features/stream/utils/hlsErrors.ts` — manifest/segment/media error messages for hls.js
- `frontend/src/features/upload/composables/useUploadQueue.ts`, `UploadQueueItemCard.vue`, `UploadPanel.vue` — retry failed uploads from hashing; clearer error display
- `backend/.../video/model/SignedUrlCreateRequest.java` — `@Valid` constraints (`fileName`, `sha256Hex`)
- `backend/.../exception/BackendExceptionHandler.java` — `400 validation-failed` ProblemDetail
- `backend/.../video/StaleUploadCleanupJob.java`, `VideoRepository.java`, `VideoService.java` — mark stale `AWAITING_UPLOAD` rows as `FAILED`
- `backend/src/main/resources/application-dev.properties` — cleanup TTL/interval config
- `backend/BackendApplication.java` — `@EnableScheduling`
- Tests: `VideoControllerValidationTest`, `StaleUploadCleanupTest`, stream/upload Vitest updates
- `docs/PROJECT.md` — API validation, cleanup config, stream/upload UX, implementation status

---

## 2026-06-27 — Transcode Lambda aligned with stream-app pipeline

**Summary:** Adapted `transcode-lambda` from the videostreamer example to stream-app contracts: SQS input, `VideoStatusUpdateRecord` output, correct S3 keys/buckets, copied shared types, and WSL native build scripts.

**Changed**

- `transcode-lambda/.../Transcoder.java` — `Consumer<SQSEvent>`, `S3UploadEventParser`, `HlsTranscodeCommand`, publish `PLAY_READY`/`FAILED` to `video-transcode-complete-backend`
- `transcode-lambda/.../aws/` — copied `S3ObjectKeys`, `S3UploadEventParser`, `AwsMessagingResources`
- `transcode-lambda/.../transcode/HlsTranscodeCommand.java` — copied from backend
- `transcode-lambda/.../model/` — `VideoStatus`, `VideoStatusUpdateRecord`
- `transcode-lambda/src/main/resources/application*.properties` — `streamapp-uploads`, `streamapp-streams`, queue names
- `transcode-lambda/pom.xml` — `spring-boot-starter`, test deps, `native` profile
- `transcode-lambda/scripts/` — FFmpeg layer, WSL native build, package, Floci deploy (from `reference-only/`)
- `transcode-lambda/src/test/` — parser, FFmpeg command, context-load tests
- `docs/PROJECT.md` — transcode-lambda layout, implementation status

---

**Summary:** Replaced single upload queue with SNS fan-out to `video-processing-backend` and `video-processing-lambda`; backend now transitions video status on upload complete and transcode complete via dual `@SqsListener` handlers.

**Changed**

- `docker/infra/aws/init-aws-resources.sh` — SNS `video-upload-events`, queues `video-processing-backend`, `video-processing-lambda`, `video-transcode-complete-backend`, S3→SNS notification
- `docker/infra/aws/docker-compose.yaml` — updated `aws-init` environment variables
- `backend/.../aws/AwsMessagingResources.java` — shared topic and queue names
- `backend/.../aws/S3UploadEventParser.java` — parse SNS-wrapped S3 `ObjectCreated` events
- `backend/.../aws/S3UploadEventParserTest.java` — parser unit tests
- `backend/.../video/model/VideoStatusUpdateRecord.java` — Lambda transcode-complete DTO
- `backend/.../video/VideoRepository.java` — conditional `updateStatus`
- `backend/.../video/VideoService.java` — `onUploadComplete`, `onTranscodeComplete` listeners
- `backend/.../aws/ResourceInitialize.java` — `@Profile("dev")` for local bootstrap only
- `backend/src/test/resources/application.properties` — disable SQS listener auto-startup in tests
- Removed `backend/.../aws/ResourceConfig.java` (empty stub)
- `docs/PROJECT.md` — updated architecture diagram, messaging table, Lambda contract

---

## 2026-06-27 — Stream tab with HLS.js player

**Summary:** Implemented the Stream tab: lists videos from the API, fetches presigned HLS manifest URLs for `PLAY_READY` items, and plays them with hls.js.

**Changed**

- `frontend/package.json` — added `hls.js`
- `frontend/src/features/stream/` — `streamApi`, `useStreamPlayback`, `StreamPanel`, `HlsPlayer`, `VideoPlaylistItem`, types
- `frontend/src/pages/StreamPage.vue` — renders `StreamPanel`
- `frontend/src/features/stream/api/streamApi.test.ts`, `types.test.ts` — API and status helper tests
- `docs/PROJECT.md` — stream tab flow, `PLAY_READY` status naming, implementation status

---

## 2026-06-27 — FFmpeg single-file HLS transcode contract

**Summary:** Aligned stream-bucket layout and docs with the planned FFmpeg command (`-hls_flags single_file`, `-hls_segment_type fmp4`): two objects per video (`index.m3u8` + `media.mp4`); added shared `HlsTranscodeCommand` for ProcessBuilder.

**Changed**

- `backend/.../aws/S3ObjectKeys.java` — `MEDIA_FILE`, `streamMediaKey`
- `backend/.../transcode/HlsTranscodeCommand.java` — FFmpeg argument builder
- `backend/.../transcode/HlsTranscodeCommandTest.java`, `S3ObjectKeysTest.java` — tests
- `docs/PROJECT.md` — Lambda FFmpeg flags table, two-file stream layout

---

## 2026-06-27 — HLS-aligned S3 key layout and stream architecture

**Summary:** Aligned upload and stream S3 keys with the planned Lambda transcode pipeline (`{uploadId}/{fileName}` uploads, `{uploadId}/index.m3u8` HLS manifest); signed GET is `READY`-only; documented end-to-end upload → transcode → HLS playback flow.

**Changed**

- `backend/.../aws/S3ObjectKeys.java` — shared key conventions and fileName sanitization
- `backend/.../aws/S3Service.java` — presigned PUT/GET use prefixed keys; playlist GET targets `index.m3u8`
- `backend/.../video/VideoService.java` — pass fileName to upload signing; `READY` gate for stream URL
- `backend/.../video/model/SignedGetUrlRecord.java` — added `objectKey`
- `backend/.../exception/VideoNotReadyException.java` — `409` when status is not `READY`
- `backend/.../aws/ResourceInitialize.java` — stream-bucket CORS (`GET`, `HEAD`)
- `backend/.../aws/S3ObjectKeysTest.java` — key layout tests
- `docs/PROJECT.md` — full three-part architecture, Lambda contract, HLS segment auth notes

---

## 2026-06-27 — List videos and signed stream URL endpoints

**Summary:** Added `GET /api/v1/videos` to list all videos and `GET /api/v1/videos/{uploadId}/signed-url` for presigned S3 GET URLs from `streamapp-streams`; fixed broken `VideoController` compile stub.

**Changed**

- `backend/.../video/VideoController.java` — list and signed GET URL endpoints
- `backend/.../video/VideoService.java` — `listVideos`, `createSignedGetUrl`
- `backend/.../video/VideoRepository.java` — `findAll`, `findByUploadId`
- `backend/.../video/model/VideoRecord.java` — list response DTO
- `backend/.../video/model/SignedGetUrlRecord.java` — signed GET response DTO
- `backend/.../exception/VideoNotFoundException.java` — 404 for unknown `uploadId`
- `backend/.../exception/BackendExceptionHandler.java` — `video-not-found` problem type
- `stream_app-endpoints.http` — sample GET requests
- `docs/PROJECT.md` — API table and response shapes

---

## 2026-06-27 — Documentation sync with current codebase

**Summary:** Refreshed `PROJECT.md` to match the repo as it exists today: expanded layout and frontend architecture, SQS stack details, dual-bucket S3 layout, test counts, placeholders, and known setup issues.

**Changed**

- `docs/PROJECT.md` — repository layout (`video/model/`, `exception/`, frontend `shared/`); tech stack (SQS, Node engines); upload phases/step chips; S3 upload vs stream buckets; `@SqsListener` behavior; implementation status and key files; known setup notes (incomplete `VideoController` stub, dev startup order)

---

**Summary:** Moved SQS queue and S3 upload event notification setup out of Java into an idempotent shell script and Compose `aws-init` service; backend `ResourceInitialize` only creates buckets and CORS.

**Changed**

- `docker/infra/aws/init-aws-resources.sh` — create `video-processing-queue`, queue policy, S3→SQS notification on `streamapp-uploads`
- `docker/infra/aws/docker-compose.yaml` — `aws-init` one-shot service (`amazon/aws-cli`)
- `backend/.../aws/ResourceInitialize.java` — removed SQS queue bootstrap; S3-only startup
- `docs/PROJECT.md` — Floci init flow, architecture diagram, key files

---

## 2026-06-27 — Upload error alerts and progress revamp

**Summary:** Frontend parses backend RFC 7807 problem responses (e.g. duplicate upload `409`) and shows per-file error alerts; upload queue cards now use step chips and a unified progress bar across all pipeline phases.

**Changed**

- `frontend/src/shared/api/apiError.ts` — `ApiError`, `readApiError`, `getErrorMessage`
- `frontend/src/features/upload/api/videoApi.ts` — throws `ApiError` with problem `detail`
- `frontend/src/features/upload/composables/useUploadQueue.ts` — `failed` phase, `error`, `failedAtPhase`
- `frontend/src/features/upload/types.ts` — `computeOverallProgress`, `stepStatus`, step labels
- `frontend/src/features/upload/ui/UploadQueueItemCard.vue` — step chips, progress bar, error alert
- `frontend/src/features/upload/ui/UploadProgress.vue` — success/error bar variants
- `frontend/src/**/*.test.ts` — extended coverage (29 tests)
- `docs/PROJECT.md` — API error shape, status updates

---

## 2026-06-27 — Multi-file upload queue UI

**Summary:** Upload tab now keeps the drop zone visible and shows a right-hand vertical queue so users can add MP4 files one after another while earlier uploads are still running.

**Changed**

- `frontend/src/features/upload/composables/useUploadQueue.ts` — replaces single-file composable; independent per-file upload pipelines
- `frontend/src/features/upload/ui/UploadPanel.vue` — two-pane layout (drop zone + queue stack)
- `frontend/src/features/upload/ui/UploadQueueItemCard.vue` — per-file status, progress, and remove when complete
- `frontend/src/features/upload/types.ts` — `UploadQueueItem`, `uploadPhaseLabel`
- `frontend/src/features/upload/**/*.test.ts` — updated/extended tests (18 total)
- `docs/PROJECT.md` — upload tab flow description

---

## 2026-06-27 — Frontend upload tab (Vue 3 + Tailwind)

**Summary:** Added a Vue 3 SPA with Upload | Stream tab navigation and a full client-side upload flow: MP4 selection, SHA-256 hashing, signed-url creation, and S3 PUT with progress tracking.

**Changed**

- `frontend/src/features/upload/` — upload API client, `useVideoUpload` composable, drop zone and progress UI
- `frontend/src/pages/`, `frontend/src/shared/`, `frontend/src/router/` — app shell, tab nav, routed pages
- `frontend/vite.config.ts` — Vitest config; existing `/api` proxy retained
- `frontend/package.json` — Vitest, `@vue/test-utils`, happy-dom; `test` / `test:run` scripts
- `frontend/.env.example` — `VITE_API_BASE_URL`
- `frontend/src/**/*.test.ts` — unit and component tests (15 tests)
- `docs/PROJECT.md` — frontend stack, architecture, local dev, status

---

## 2026-06-27 — Signed video upload flow and local S3

**Summary:** Implemented end-to-end presigned upload: API creates a pending DB row, returns an S3 PUT URL, and clients upload directly to object storage. Added Floci for local S3 emulation.

**Changed**

- `backend/src/main/java/.../video/VideoController.java` — `POST /api/v1/videos` returns `201 Created`
- `backend/src/main/java/.../video/VideoService.java` — orchestrates DB insert + presigned URL
- `backend/src/main/java/.../video/VideoRepository.java` — jOOQ insert with `AWAITING_UPLOAD`
- `backend/src/main/java/.../video/VideoStatus.java` — upload lifecycle enum
- `backend/src/main/java/.../video/SignedUrlCreatedRecord.java` — added `uploadId`
- `backend/src/main/java/.../aws/S3Service.java` — bucket auto-create, `createSignedPutURL` (15 min)
- `backend/pom.xml` — `spring-cloud-aws-starter-s3` dependency
- `backend/src/main/resources/application-dev.properties` — Flyway/jOOQ + Floci S3 endpoint config
- `docker/infra/aws/docker-compose.yaml` — Floci + Floci UI
- `stream_app-endpoints.http` — POST signed URL + PUT `demo.mp4`
- `demo.mp4` — sample upload payload
- `docs/PROJECT.md` — architecture, API, local S3 setup, implementation status

---

## 2026-06-26 — Fix jOOQ codegen: use PostgreSQL via Testcontainers

**Summary:** Replaced `DDLDatabase` (H2 DDL simulation) with Testcontainers-backed codegen so Flyway migrations run on real PostgreSQL and `BYTEA` unique indexes generate correctly.

**Changed**

- `backend/pom.xml` — `testcontainers-jooq-codegen-maven-plugin` replaces `jooq-codegen-maven` + `DDLDatabase`; Flyway `streamapp` schema; excludes `flyway_schema_history`
- `docs/PROJECT.md` — jOOQ codegen setup, Docker requirement, and `DDLDatabase` vs Testcontainers explanation

---

## 2026-06-26 — Project documentation baseline

**Summary:** Established living project documentation and a mandatory Cursor rule so future sessions use docs as base context.

**Added**

- `docs/PROJECT.md` — canonical project context (stack, architecture, API, status, dev setup)
- `docs/CHANGELOG.md` — this file; chronological change log from this date forward
- `.cursor/rules/project-documentation.mdc` — always-on rule: read and update docs on every meaningful change

**Context captured**

- Backend-only Spring Boot 4.1 / Java 25 video upload scaffold
- PostgreSQL + Flyway + jOOQ; Docker Compose for local DB
- `POST /api/v1/videos` stub for presigned upload URLs
- `videos` table with SHA-256 deduplication
