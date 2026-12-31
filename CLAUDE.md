# stream-app

`docs/PROJECT.md` is the single source of truth for architecture, APIs, setup, and known limits.
Before significant work, read its sections for the area you are changing and the newest
entries in `docs/CHANGELOG.md`. Planned work is in `docs/BACKLOG.md`.

## After a meaningful change, in the same session

- Update `docs/PROJECT.md` if architecture, data model, API, stack, setup, or a known limit changed.
  Edit the existing section to describe current behavior and remove stale text. Do not append a
  section per task, and keep PR numbers, test counts, and rollout history out.
- Update the task's status in `docs/BACKLOG.md`.
- Add an entry at the top of `docs/CHANGELOG.md`: `## YYYY-MM-DD — Title`, a one-sentence
  summary, and the files changed. Typos need no entry.
- Do not create other project-context files.

## Checks

- Backend or Lambda (needs Docker): `sh mvnw clean test` in `backend/` or `transcode-lambda/`
- Frontend: `npm run test:run` and `npm run build` in `frontend/`
- Runner scripts: `python3 -m unittest discover -s scripts/local/tests`
- Whole app: `./run-local.sh`; stop infrastructure with `./run-local.sh down`

## Constraints

- Never edit a committed Flyway migration; add a new `V<n>` file.
- Several classes and the messaging contracts are copied between `backend/` and
  `transcode-lambda/`. Change both sides and `test-fixtures/messaging/` together.
