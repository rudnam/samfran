# Notes for AI agents

Go API (`internal/`, one package per feature), SQLite (README.md, "Writing SQL"), and a React + TypeScript frontend (`web/src/`, built by Vite into `web/dist/` and embedded in the binary). README.md explains the layout and how to add a feature; follow `internal/place`. Everything belongs to a **space** shared by two people (`internal/space`), not to one user.

## Before making changes

- **State your plan and confirm first.** Before editing files, running state-changing commands (git, PRs, deploys, browser actions), or installing tools, briefly explain what you plan to do and wait for the user to confirm—unless the user explicitly tells you to go ahead without asking.
- **Preview UI changes before implementing.** For any visible UI change (web or Android), render a visual preview/mockup of what it will look like first (e.g., an inline interactive HTML mockup or rendered preview) and get the user's sign-off before changing the actual UI code.

## Verify your work before calling it done

**Use GitHub CI whenever possible instead of local scripts (`./verify.sh`, Docker, or heavy local test suites).** Do not run `./verify.sh`, `./verify.sh go`, or `./verify.sh e2e` locally unless the user explicitly asks or you can't push. CI's `verify` job runs `./verify.sh` (go vet, all Go tests, browser tests) on every pull request, and the `android` job runs the Android tests:

1. Commit, push your branch (never `main`), and open a **draft** pull request if the branch doesn't have one yet; the verify job runs on pull requests, not on plain branch pushes.
2. Follow it with `gh pr checks <number> --watch`.
3. Download the results with `./ci-results.sh <number>` into `ci-results/pr-<number>/` (`e2e-results`: the browser tests' screenshots and failures; `native-screenshots`: the Android screens). It prints which commit each set is from; wait for CI on your last push. It reads them from the pull request's `ci-pr-<number>` pre-release, which works from a cloud session; `gh run download` fetches the same as artifacts but from a storage host the cloud sandbox blocks. When a browser test fails, read its `test-failed-1.png` before guessing.
4. Report what CI actually printed. If a job was skipped or couldn't run, say so.

### Targeted local checks (fast host checks only)

Run `./scripts/check.sh` after every edit (`go vet ./...`, `go test -race -count=1 ./...`, and `web` TypeScript typecheck), and let CI run `./verify.sh` and the browser tests:

- **Go:** `go vet ./internal/<pkg>` and `go test -race -count=1 ./internal/<pkg> -run <TestName>` for narrower runs. Every test, integration tests included, runs with plain `go test` against its own SQLite file (`internal/testdb`). After changing a `queries.sql` or an `api.go`, run `scripts/gen.sh` and commit what it writes.
- **Web:** `cd web && npm run typecheck` (included in `./scripts/check.sh`; the Docker build type-checks the frontend, so a TypeScript error fails verify).
- **Android:** `cd android && ./gradlew :<module>:testDebugUnitTest --tests '*<TestName>'` (JDK 21 and the Android SDK). `verify.sh` doesn't cover the native Android app (`android/`, android/README.md). Let CI's `android` job run the full suite and keep screenshots as `native-screenshots`.

### Local verify (only if explicitly requested or offline)

Run `./verify.sh` (full, `go`, or `e2e`) locally **only** when the user explicitly asks for it, or when you can't push (no remote access, or the user doesn't want a PR yet):

```sh
./verify.sh                 # everything: go vet, all Go tests, browser tests (prefer CI)
./verify.sh go              # Go only (unit + integration tests)
./verify.sh e2e -g place    # browser tests only; extra args go to `playwright test`
```

- It needs only Docker. It builds the working tree, runs it against a throwaway database, and tears everything down. It ends with `VERIFY PASSED` or `VERIFY FAILED`. Screenshots land in `e2e/test-results/`.
- **One local verify at a time.** Check `docker compose ls` first: if another folder's `<folder>-verify` project is running (another session verifying a different diff), don't start a second one; use CI.

## Show the user what changed

The user reviews changes in the pull request—not by deploying them, and not in long chat recaps.

- **Present changes in the PR first, chat second.** Put the full summary of what changed, why, verification results, and any visual walkthroughs/reports in the **PR description** and **PR Artifacts tab** (`gh pr-artifact publish` for custom reports/walkthroughs, plus the CI-published `web-screenshots` / `android-screenshots`). Keep the chat reply brief: link to the PR (and its Artifacts tab when relevant), highlight only key decisions or open questions, and avoid repeating the full PR write-up in chat.
- When you change anything visible:
  1. Extend a browser test in `e2e/tests/` (one file per feature; import `{ test, expect }` from `./fixtures`, which fails on any console error or CSP violation). For new screens, add a step to `e2e/tests/screens.spec.js`, which saves phone and desktop screenshots.
  2. Verify on CI, then **Read the screenshots** from `./ci-results.sh` (or `e2e/test-results/` after a local run) and check the change looks right at both widths. On pull requests, CI also publishes `web-screenshots` (and `web-screenshots-2`, etc. if over 50 images) and `android-screenshots` to the PR's **Artifacts** tab alongside the `e2e-results` and `native-screenshots` workflow artifacts.
  3. **Do not run `./preview.sh` unless the user explicitly asks for it.** Only when the user asks for a local preview, run `./preview.sh` and tell the user: "Preview at http://localhost:8081, sign in as preview@example.com / preview-password", plus what to click to see the change. In a cloud session the user can't open that address, so send them the screenshots instead. When started, it stops by itself after two hours (`PREVIEW_MINUTES`), when the PR from its branch is merged, and when this session ends (`.claude/hooks/session-end.sh`, which also clears anything a killed `verify.sh` left).

## Rules

- **Production is on AWS, deployed only by CI** when `main` changes (`.github/workflows/ci.yml`; infrastructure in rudnam/rudnam-infra). Nothing on this machine is production: the Compose project named after this folder is local development. `verify.sh` and `preview.sh` use their own projects (`<folder>-verify`, `<folder>-preview`). Don't push to `main` or run AWS commands against production unless asked.
- Never edit a migration in `internal/db/migrations/` that may have been deployed; add a new file numbered one above the highest. The number is the version recorded in `schema_migrations`, so never reuse one, even a deleted migration's: a database that ran it would silently skip the new file. Keep each migration compatible with the previous release (README.md, "Production").
- **Fetch and merge `origin/main` into your branch before starting work** (worktrees and local branches may be branched from a stale `main`), before choosing a migration number, and again before opening a pull request. Several branches are usually open at once, and they all add to the ends of the same files (`web/src/locales/ja.ts`, `web/src/api.ts`, `web/src/styles.css`, the README's tables), so a branch that falls behind conflicts. Merge rather than rebase a branch you've pushed. A clash between two migrations with the same number isn't a git conflict, so `internal/db`'s tests check for it.
- **A pull request that changes the Android app (`android/`, not only its tests or docs) gets the `android-release` label**, so merging it releases the app to phones (`.github/workflows/android-release.yml`, android/README.md "Releases and updates"); without it, the change sits on `main` and never reaches anyone. `.github/workflows/android-release-label.yml` adds it when the pull request is opened or pushed to, but check it's there before merging, and add it with `gh pr edit <number> --add-label android-release` if not. A merge without it can still be released by hand (Actions › Android release). Leave it off only if the user says not to release. For user-visible Android changes, include a `## What's new` (and optionally `## 新機能`) bullet list in the PR description — `android/changelog.py` packages those into the update notice and Play Store release notes, and omits PRs without them so technical changes stay internal.
- **The API may change freely.** Its only users are the two people in the space, both on the latest Android build, and MCP clients read the tool list each time they connect, so endpoints, fields and tools can be renamed or removed when that makes them clearer. Ship the server and Android sides in the same pull request (with `android-release`) so they change together. The database is different: a deploy briefly runs the old and new server side by side, so migrations still keep the previous release working (README.md, "Production").
- Every query on shared data is scoped by space ID (`space.SpaceFrom(r)`) in the feature's `Store`; only truly personal rows (a rating) also carry the user. Another space's row is a 404, not a 403.
- **Test against real SQLite via `internal/testdb` (`testdb.Open(t)`).** Never introduce mocked DB/Store interfaces.
- **Never weaken test assertions, skip tests, loosen linters, or delete checks** to make failing tests pass.
- Handlers return errors: `httpx.Errorf(status, msg)` for messages the user should see, and any other error for a logged 500. Don't leak internal errors to the client.
- Keep dependencies minimal: standard library first in Go; no new npm packages without a clear reason.
- When you add or change an endpoint, a setting or a package, update its table in README.md (API, Configuration, or How the code is organized).

## Environment gotchas

On the user's machine (WSL + Docker Desktop):

- Containers can't reach a server started in WSL, and `--network host` means the Docker VM, not WSL. Run things in Docker, as the scripts do.
- Playwright's browsers can't launch directly on this host (missing system libraries). Use `./verify.sh e2e`.

In Claude Code cloud sessions, `.claude/hooks/session-start.sh` starts Docker, and makes the base images trust the sandbox's TLS proxy. It also sets `DOCKER_BUILDKIT=0`, which the scripts override: BuildKit uses those local images as long as the Dockerfile has no `# syntax=` line, so don't add one. The scripts then work as above. If Docker isn't running, run the hook again (`CLAUDE_CODE_REMOTE=true CLAUDE_PROJECT_DIR=$PWD .claude/hooks/session-start.sh`).
