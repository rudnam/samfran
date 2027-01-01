# Samfran

An app for two.

A Go API, a React frontend, and SQLite, shipped as one Docker image.

- **Backend:** Go, standard library plus one SQLite driver (`modernc.org/sqlite`, pure Go, so the binary stays static). The account and MCP tables' queries are plain SQL in `queries.sql`, turned into typed Go by [sqlc](https://sqlc.dev); the other features keep their SQL in their stores.
- **Frontend:** React + TypeScript, bundled by Vite and embedded in the Go binary. An introduction page at `/` and the app at `/app/`, both in English and Japanese. Installable as a PWA.
- **Database:** SQLite, in WAL mode, in the file `/data/app.db` on the app's volume; in production, Litestream on the host streams every change to S3. Migrations are embedded SQL files, applied on startup.
- **Packaging:** one small, non-root Docker image (under 20 MB) with no shell.
- **Android:** a native app (Kotlin, Jetpack Compose, Material 3) on the same API, with the bus-stop alarm, notifications and sharing from Google Maps (see [android/README.md](android/README.md)). The website stays for browsers; nothing of it is inside the app.

## Quick start

You need Docker. Node is only needed for frontend hot reload.

```sh
cp .env.example .env            # the defaults run it on this machine only
docker compose up -d --build    # http://localhost:8080
```

## The three commands

| Command | What it does | When |
|---|---|---|
| `./verify.sh` | Go vet, Go unit and integration tests, and browser tests, in throwaway containers | Before every commit or deploy. CI runs it too. |
| `./preview.sh` | Builds the working tree (or `--ref <branch>`) and runs it privately at http://localhost:8081 with a fresh database of sample data | To **see** a change, e.g. what an AI just did, before deploying it |
| `./ci-results.sh <number>` | Downloads a pull request's CI screenshots (browser tests and Android screens) into `ci-results/pr-<number>/` | To **see** a change CI just tested, without running anything (works from a Claude Code cloud session, where `gh run download` is blocked) |
| `docker compose up -d --build` | Builds and (re)starts the local stack at http://localhost:8080 | To use it on this machine |

### Previewing a change before you deploy it

```sh
./preview.sh                          # what's in the working tree right now
./preview.sh --ref ai/new-feature     # a branch, without checking it out
./preview.sh --restore backup.sql.gz  # with a copy of production data (see Backups)
./preview.sh down                     # stop it and delete its data
PREVIEW_MINUTES=0 ./preview.sh        # keep it until `down` (default: it stops after 120 minutes)
```

Sign in as `preview@example.com` / `preview-password`. A fresh preview comes with some sample data (`e2e/seed`, which adds it through the API). The preview runs exactly the image production would run, in its own Compose project with its own database, so it cannot touch the live app or its data. `/healthz` shows which version you are looking at. It cleans up after itself: it stops, data and all, after two hours, when a pull request from the branch it shows is merged (it asks GitHub every minute, through the `gh` CLI if it is signed in), or when the Claude Code session in that folder ends. `verify.sh` tears its stack down when it exits, and clears what a killed run left before it starts. Both share one Go module and build cache per app (Docker volumes `samfran-gomod` and `samfran-gobuild`), so a run compiles only what changed.

You can also skip running anything: `./verify.sh` saves screenshots of the main screens at phone and desktop width in `e2e/test-results/`, and CI attaches them to every push and pull request as the `e2e-results` artifact (on a pull request, `./ci-results.sh <number>` downloads them and the Android screens).

### Frontend hot reload

With the local stack running (Quick start), start Vite's dev server. It forwards `/api` to `localhost:8080`:

```sh
cd web && npm install && npm run dev  # http://localhost:5173 (the introduction), /index.html (the app)
```

After Go changes, run `docker compose up -d --build` again.

## Production

Production runs on AWS: one EC2 instance behind CloudFront, shared with the other rudnam apps. The infrastructure, backups and server access are in [rudnam/rudnam-infra](https://github.com/rudnam/rudnam-infra).

- **Deploy:** push to `main`. CI (`.github/workflows/ci.yml`) runs `./verify.sh`, builds the image, pushes it to ECR and starts it on the instance with `deploy/aws.yml`. A failed check stops the deploy.
- **Roll back:** Actions → CI → **Run workflow** on `main`, with the full SHA of an earlier commit. It reuses that commit's image, or rebuilds it.
- **Settings and secrets:** the production `.env` is the SSM parameter `/rudnam/samfran/env`, not a file in this repo.
- **Backups:** Litestream on the host streams the database to S3 as it changes (30 days of history, restore-tested every night), and the disk is snapshotted daily (7 days). `litestream restore` gives an `app.db` (rudnam-infra README), and `./preview.sh --restore app.db` runs a change against it.
- **Migrations** run on startup and only go forward, and a deploy briefly runs the old and new versions side by side. So every migration must keep the previous release working: adding a table, a nullable column or a column with a default is safe; renaming or dropping a column takes two releases (stop using it, then drop it). Don't roll back past a commit that changed the schema.

### Put a new app on AWS

Until these steps are done, CI only verifies: the deploy job waits for the repository's `AWS_DEPLOY_ROLE_ARN` variable.

1. In rudnam-infra, add the app to `apps` in `terraform/variables.tf` with `live = false`, then `terraform plan` and `apply`. That creates its ECR repository and lets the deploy role and the server use it.
2. Store its production settings: `.env.example`'s variables with real values, as the SecureString `/rudnam/samfran/env` (rudnam-infra README, "App secrets").
3. Give the repository the deploy credentials: `scripts/rotate-github-key.sh` in rudnam-infra (it covers every app in `apps`), then set the variables `AWS_DEPLOY_ROLE_ARN` and `DEPLOY_BUCKET` from `terraform output`.
4. Push to `main` and check the deploy job.
5. Set `live = true`, plan and apply. That points the app's DNS name at CloudFront and adds it to Caddy.

## Contributing

1. Fork the repository (or branch, if you have write access) and run it locally (Quick start).
2. Make the change, following `AGENTS.md` (it applies to people too).
3. Run `./verify.sh` until it prints `VERIFY PASSED`, and look at the change with `./preview.sh`.
4. Open a pull request against `main`. CI runs the same checks and attaches screenshots; nothing deploys until it is merged.

You never need production credentials: pull requests, including ones from forks, run without them.

## Configuration

All settings are environment variables (read in `internal/config`).

| Variable | Default | Meaning |
|---|---|---|
| `DATABASE_PATH` | `/data/app.db` | The SQLite database file. Keep the default in production: the host's backups expect it there. |
| `ADDR` | `:8080` | Listen address |
| `LOG_LEVEL` | `info` | `debug`, `info`, `warn` or `error`. Logs are JSON on stdout. |
| `COOKIE_SECURE` | `true` | Send the session cookie over HTTPS only. Set `false` only for local http. |
| `TRUST_PROXY` | `false` | Read the client IP from the last `X-Forwarded-For` entry, which the reverse proxy adds. Enable only when the app is reachable solely through that proxy. `docker-compose.yml` enables it; `deploy/local.yml` turns it off. |
| `PUBLIC_ORIGIN` | empty | The site's public address, e.g. `https://app.example.com`. Accepted by the CSRF check even if a proxy changes `Host`. |
| `ALLOW_SIGNUP` | `true` | Set `false` to stop new accounts being created, except by `SIGNUP_EMAILS` and invited addresses. Production runs with `false`. |
| `ANDROID_APK` | empty | The Android app's APK (`docker-compose.yml` sets `/downloads/samfran.apk`). While the file exists, copies of the app installed from it are told its version and update from it. The site itself links to the Play Store instead (`web/src/playStore.ts`). See [android/README.md](android/README.md). |
| `GOOGLE_PLACES_API_KEY` | empty | Finds places (restaurants, parks, shrines…) with Google Places as their names are typed in the add form, with romaji and readings ("ishimatsu" finds 石松), and fills in Area, Kind, the category and the Maps link from the one picked (`internal/place/google.go`). A key from the Google Cloud console with **Places API (New)** enabled, restricted to that API. Without it, the search uses OpenStreetMap. |
| `GOOGLE_MAPS_BROWSER_KEY` | empty | Shows the places on a Google map on the web page (List / Map). A key from the Google Cloud console with the **Maps JavaScript API** enabled, restricted to that API and to this site's address (HTTP referrers, e.g. `https://samfran.rudnam.com/*`): the browser sends it to Google, so anyone can read it. The map is its own page (`/map.html`, `internal/server/mappage.go`) with the looser Content-Security-Policy Google Maps needs, in a frame sandboxed away from the app. Without it, there's no map; Nearby still works. |
| `YOUTUBE_API_KEY` | empty | Watch together: finds which video someone opened in YouTube mid-session from its title, channel and length (YouTube tells other apps only those), so their phone offers to play it for both (`internal/watch/find.go`). A key from the Google Cloud console with **YouTube Data API v3** enabled, restricted to that API. A search costs 100 of the 10,000 units a day Google gives free, so about 100 a day. Without it, nothing is offered. |
| `LOCATE_PLACES` | `true` | Looks up what's missing about saved places, in the background (`internal/place/locate.go`): where they are, from their map link, Google Places (with `GOOGLE_PLACES_API_KEY`) or OpenStreetMap, for Nearby and the map; and with Google, their names and areas in English (`english.go`), for the list's search. The browser tests turn it off. |
| `GEMINI_API_KEY` | empty | Lets the app read photos of shift sheets with Gemini (`internal/shift/reader.go`). Without it, shifts are entered by hand. |
| `SIGNUP_EMAILS` | empty | Comma-separated addresses that may create an account even with `ALLOW_SIGNUP=false`: the owner's, who then invites their partner. |
| `AUTH_RATE_LIMIT` | `10` | Sign-in and sign-up attempts per minute per client IP. |
| `ANDROID_PACKAGE`, `ANDROID_CERT_FINGERPRINTS` | empty | Publish `/.well-known/assetlinks.json` for the Android app. See [android/README.md](android/README.md). |
| `DEMO` | as `ALLOW_SIGNUP` | Offer "Try the demo": each visitor gets a throwaway account with sample data in their language (`internal/demo`), without signing up. It has no password and is deleted when they end it or after a day. |
| `GOOGLE_CLIENT_ID`, `GOOGLE_CLIENT_SECRET` | empty | Show "Continue with Google" on the sign-in page. Needs `PUBLIC_ORIGIN`. See [Sign in with Google](#sign-in-with-google). |
| `SMTP_HOST`, `SMTP_PORT`, `SMTP_USERNAME`, `SMTP_PASSWORD`, `MAIL_FROM` | empty, `587` | Email a link to confirm each new account's address, and links to reset forgotten passwords (port 587 with STARTTLS, or 465). `MAIL_FROM` is e.g. `Samfran <no-reply@example.com>`. Needs `PUBLIC_ORIGIN`. Without these, nobody is asked to confirm, and "Forgot your password?" isn't offered. |
| `FIREBASE_SERVICE_ACCOUNT` | empty | Sends push notifications to the Android app through Firebase Cloud Messaging (`internal/push`), so asking to open a locked app, and each change to what you share, reaches the other phone at once. A service account's JSON key from the Firebase project (Project settings › Service accounts › Generate new private key), or that JSON in base64 (`base64 -w0 key.json`), which fits on one line of `.env`. Without it nothing is pushed: a request waits until the other person opens the app, and changes wait for the phone's half-hourly check. See [android/README.md](android/README.md), "Locked apps". |

### Sign in with Google

1. In the [Google Cloud console](https://console.cloud.google.com/apis/credentials), create a project, set up the OAuth consent screen (External; it asks only for the email address, so Google doesn't need to verify the app), then create an **OAuth client ID** of type *Web application*.
2. Add the authorized redirect URI `https://<your domain>/api/auth/google/callback`, the same origin as `PUBLIC_ORIGIN`.
3. Put the client ID and secret in `.env` as `GOOGLE_CLIENT_ID` and `GOOGLE_CLIENT_SECRET`, and redeploy.

A Google sign-in uses the account with the same email if there is one. If that account's email was never confirmed, its password stops working and its other sessions end, because whoever set the password never proved they own the address.

### Confirming email addresses

With the `SMTP_*` settings, new accounts get an email with a link, and the app shows a reminder until it's opened. People can keep using the app meanwhile. Signing in with Google counts as confirmed. Any SMTP provider works (Resend, Amazon SES, Postmark, or a Gmail account with an app password). The email is in Japanese for someone using the app in Japanese.

The same settings turn on **Forgot your password?** on the sign-in page: it emails a link that works once, for an hour, to choose a new password, which signs out every other session.

## What it does

Everything in it is shared between you: the places you've been to (restaurants, parks, shrines, onsen…, each marked as been, with when, or not yet, and each person's own 1–5 star rating) and the ones you want to go to, and one person's work shifts, read from a photo of the monthly sheet and offered as a calendar feed. And a wake-up alarm on the Android app that buzzes before your bus stop or train station, so you don't sleep past it. And locked apps, on the Android app: each of you can lock apps on your own phone, and opening one asks the other first (for how long and why), who allows or denies it from a notification.

Sign-up is closed in production: only the owner's address (`SIGNUP_EMAILS`) can create an account, and the owner invites their partner from the **Us** tab with an invite link (single use, until it's used or cancelled). Whoever signs up through it, with Google or a password and any email, joins the owner's space. Each space picks what it uses besides Places (Shifts, Ride alarm, Locked apps) right after it's made, and changes it from **Us › Features**; what's off is hidden in both apps, and nothing is deleted. A new space starts with Shifts and Locked apps off.

## How the code is organized

The code is split by **feature**: each one owns its SQL, HTTP handlers and page. The layers underneath are shared and small.

| Path | What it does |
|---|---|
| `cmd/server/` | Entry point: loads config, connects, migrates, serves, and shuts down cleanly on `SIGTERM`. |
| `internal/activity/` | Recent changes: who changed what the two of you share (shifts and their settings, the calendar link, places, invitations), from the app or via Claude, and bus alarms started (for the phone's notifications; the Us tab leaves them out). Features record through a `Log` hook, which also pushes to the other person's phones (`Notify`, `internal/push`); the Us tab shows the latest. |
| `internal/bus/` | Feature: where each person gets off the bus or the train (`/api/bus/stops`, `stops.go`), for the Android app's wake-up alarm (the Ride tab): several stops, each a bus stop or a station, each optionally the one for some kinds of shift, which the apps pick for the shift that's ending. The phone watches its own position during a trip; the server never stores it. Finding a stop by name (`search.go`) asks Photon, an OpenStreetMap search; a name with its town ("新林 知立") finds that town's stops first. |
| `internal/applock/` | Feature: locked apps. Each person locks apps on their own phone (the Android app covers them), and opening one asks the other: for how long and why, answered Allow (for that long or a time of their own) or Deny, with a reply. Unlocking for good is asked the same way; an emergency opening is allowed at once and the other person told. Requests wait 15 minutes. The phones also report each locked app's daily screen time (`usage.go`). |
| `internal/watch/` | Feature: watching YouTube together, each in their own YouTube app (the Android app keeps it in step). The session lives in memory per space (`session.go`): the video, playing or paused at which point, and who has joined, been asked, or is ready; it plays only once everyone in it is ready. Phones follow it over a server-sent event stream. The queue of what plays next is in the database (`store.go`); titles come from YouTube's oEmbed. |
| `internal/push/` | Push notifications to the Android app through Firebase Cloud Messaging's HTTP v1 API (`fcm.go`, signed in as a service account with the standard library), and the phones' tokens. |
| `internal/geo/` | Distances between positions on the map. |
| `internal/config/` | Reads and validates every setting from the environment. |
| `internal/db/` | Opens the SQLite database, migrations (`migrations/*.sql`, embedded), shared errors, and helpers for SQL that SQLite and PostgreSQL share: `db.Now()` (timestamps are stored as UTC), `db.Day()`, `db.In()` and `db.NullTime` (see [Writing SQL](#writing-sql)). |
| `internal/httpx/` | HTTP plumbing every feature shares: handlers that return errors, JSON in and out, middleware (security headers, CSRF origin check, logging, panic recovery), rate limiting. |
| `internal/account/` | Feature: sign-up, sign-in, sessions and the `RequireUser` middleware; also Sign in with Google (`google.go`), confirming emails (`verify.go`), password reset (`reset.go`), demo accounts (`demo.go`) and an Android app's bearer-token sign-in (`app.go`). |
| `internal/mailer/` | Sends the app's emails over SMTP (`SMTP_*`). |
| `internal/demo/` | Fills a demo account with sample places, in English and Japanese. |
| `internal/space/` | The space the two of you share: members, display names, invitations, what it uses (`features.go`), and `Require`, the middleware that gives every other feature the space to scope its queries by. A new account joins its space at sign-up (`account.Config.Created`). |
| `internal/shift/` | Feature: one person's shifts. `codes.go` turns a sheet's codes (`13F` or `HPA 13LE`, `普`, `有休`) into times with an editable table of shift lengths (by the letters after the hour), `reader.go` reads a person's row from a photo with Gemini, streamed so the apps can show the days as they're read, and, in a second call alongside, who else is at work around each shift, added if it arrives in time (the photo is never stored), `others.go` keeps, for each saved working day, those on the same shift and those whose hours overlap it (including a night shift from the day before), and works out which is which each time a day is shown, `names.go` remembers corrected coworker names and matches close misreadings to known ones, `ics.go` writes the calendar feed, with the 締め申請通知 days. |
| `internal/mcp/` | Feature: Claude as a connector, as in RudWallet: the MCP server at `/mcp` and its OAuth 2.1 sign-in (`oauth.go`). Its tools (`tools.go`) let Claude read a shift-sheet photo on the person's own Claude plan and save the month after they confirm, and list places, add them and log visits (ratings and comments stay in the apps). |
| `internal/place/` | Feature: places to go, their visits, each member's rating, and the comments you both write about places you've been to. Each place has a category, by why you'd go (`category.go`: eat, nature, culture, fun, relax, shopping, other). A place with no visits is on the want-to-go list. Each visit has its date, a note and photos (`photo.go`), kept in the database exactly as they were taken, in 1 MB parts so the server never holds a whole one in memory; the apps send a thumbnail with each. What's missing about a place is looked up in the background (`locate.go`): where it is, and with Google, its name and area in English (`english.go`), for the list's search. Adding one finds it by name as it's typed (`google.go`, Google Places, when it has a key; else `search.go`, Photon over OpenStreetMap), or reads a Google Maps link (`maps.go`). A year's places told as a story, and its song (`wrapped.go`). |
| `internal/server/` | Wires the features into one handler; serves the web app, and the places' map page with its own Content-Security-Policy (`mappage.go`). Its tests run the whole API against a real database (a fresh SQLite file per test). |
| `internal/testdb/` | Gives each test an empty, migrated database file of its own, so plain `go test ./...` runs every test. |
| `web/src/` | The React app: `api.ts` (typed API client), `App.tsx` (sign-in gate), `cache.ts` and `kept.ts` (what each page last loaded, and who was signed in, kept on the device until signing out, so the app opens on them at once while it asks the server), `components/`, and `features/<name>/` pages. `i18n.tsx`, `language.ts` and `locales/ja.ts` translate it (below); `theme.ts` keeps the light or dark pick (Us → This device → Appearance). |
| `web/src/features/places/kana.ts`, `kanji/` | The Places list's search, in kanji, kana or romaji, through each place's name and area (each also in English, `name_en`/`area_en`), kind and notes: "matsuya", "まつや" and "マツヤ" find 松屋, by each kanji's readings in `kanji/kanji-readings.txt` (from [KANJIDIC2](https://www.edrdg.org/wiki/index.php/KANJIDIC_Project), © EDRDG, CC BY-SA 4.0; remade by `web/scripts/kanji-readings.py`), loaded when search is opened. All on the device. The Android app packs the same file and does the same (`android/core/model/…/Kana.kt`). |
| `web/landing.html`, `web/src/landing.*` | The introduction page at `/`. Its Japanese is in each element's `data-ja`. |
| `e2e/` | Playwright browser tests, the throwaway stack that `verify.sh` and `preview.sh` use, and `seed/`, the preview's sample data. |
| `.claude/` | Claude Code hooks: make Docker work in cloud sessions, and stop this folder's preview when a session ends. |
| `deploy/` | Where the app runs: `local.yml` (this machine) and `aws.yml` (production). |
| `android/` | The native Android app: `core/*` (models, the API client, the phone's copy of the server's answers in Room, repositories, the design system), `feature/*` (signing in and one module per tab: Places, Shifts, Bus, Us) and `app/` (the activity, tabs, the bus alarm service and the notifications). See [android/README.md](android/README.md). |

### Adding a feature

Follow `internal/place`; a feature is about five files:

1. `internal/db/migrations/00N_<name>.sql`: the tables, numbered one above the highest. Never edit a migration that has been deployed, and never reuse a number, even a deleted one's: a database that ran it would skip the new file.
2. `internal/<name>/<name>.go`: a `Store` (all the SQL, every query scoped by the space, written as in [Writing SQL](#writing-sql)) and a `Handler` with `Register(mux, requireSpace)`, its routes behind `space.Handler.Require`. Handlers return errors: `httpx.Errorf(404, "...")` reaches the user, and anything else becomes a logged 500.
3. One line in `internal/server/server.go` to register it.
4. `internal/server/<name>_test.go`: API tests against the real database.
5. `web/src/api.ts` (types and calls), `web/src/features/<name>/` (the page), and `e2e/tests/<name>.spec.js` (a browser test). Build the page from `web/src/components/` so it looks like the others: `BackLink` for the way back (named after where it goes), `Skeleton` while loading, `ErrorText` for what went wrong, and `Icon` (the paths Android draws too) rather than typed ‹ › × + ✓.
6. Optionally, sample data for the preview in `e2e/seed/main.go`.
7. In the Android app, if it should have it: the call in `android/core/network` (`SamFranNetwork`), a repository in `android/core/data`, and the screen in the tab's `android/feature/<tab>`, with its strings in English and Japanese (android/README.md, "Native app").

### Writing SQL

Queries stay in the SQL that SQLite and PostgreSQL share, so if an app ever outgrows one server it moves to PostgreSQL with new migrations and a data copy, not new queries:

- **Parameters are numbered**, `$1`, `$2`, in the stores, and `sqlc.arg(name)` in `queries.sql`. A list becomes one parameter each with `db.In(first, values)`, never `= ANY($1)`.
- **Times come from Go.** Pass `db.Now()` (UTC) or a time computed from it, instead of `now()`, intervals or time-zone math in SQL, and convert other times with `.UTC()` before storing them. Stored as UTC text, timestamps then sort and compare correctly. Days (a visit's or a shift's date) are `YYYY-MM-DD` text: compare them with `db.Day(t)`, not a `time.Time`. A time that SQL computes (`max(at)`) comes back as text; scan it into `db.NullTime`.
- **Lists a query filters on get their own table**, not a JSON or array column: SQLite can't index inside JSON. JSON text (`json_each` to read it in SQL) is fine for short lists that are read whole or filtered in Go: a shift's coworkers, the closing days, a stop's shifts, `mcp_clients.redirect_uris`.
- **No `UPDATE … FROM`, `DELETE … USING`, aliases on the updated table or data-modifying `WITH`**: use `WHERE EXISTS (…)` or a subquery, or two statements in one transaction.
- **One writer at a time.** Each transaction starts with `BEGIN IMMEDIATE` (internal/db), so a write transaction holds the lock from its first statement; keep them short, and do slow work (calls to Google or Firebase) before opening one.

### Translating

The app is written in English, and the English is the key: `t('Save')` shows "Save", or its entry in `web/src/locales/ja.ts` in Japanese. A key missing from `ja.ts` fails the type check, so nothing ships half-translated. Use `tn()` for counts and `tx()` for text with elements in it. The server's messages stay in English (old clients show them as they are); list each in `jaServer`, and `errorMessage()` shows it in Japanese. The app sends its language as `Accept-Language`, and `httpx.Language(r)` reads it, for anything the server writes, such as emails.

The language follows the device until someone picks one (the picker in the top bar, or the switch on the introduction page); the choice is kept in the browser and shared by both pages.

The Android app has its own strings, in each module's `res/values/strings.xml` and `res/values-ja/strings.xml`, worded as the website's. Its Japanese for the server's messages is `jaServer` itself, copied into `android/core/ui`'s `ServerText.kt`; a test there fails when the two differ, so a message added to `jaServer` is added there too.

## API

| Method | Path | Auth | Returns |
|---|---|---|---|
| POST | `/api/signup`, `/api/login` | – | `{email}` and a session cookie. Body `{email, password}`. |
| POST | `/api/logout` | – | `204` |
| GET | `/api/me` | user | `{email, has_password, confirm_email, demo}` |
| DELETE | `/api/me` | user | `204`. Deletes the account and all its data. Body `{password}`, or `{email}` for accounts without a password. |
| GET | `/api/auth/options` | – | `{google, demo, reset}`: which ways to sign in exist, whether visitors can try a demo, and whether a forgotten password can be reset by email |
| POST | `/api/demo` | – | Body `{tz}` (the visitor's time zone). Signs in to a new demo account filled with sample data, in the `Accept-Language` language; `201` with `/api/me`'s answer. Only when `DEMO` is on; rate-limited like sign-up. |
| GET | `/api/auth/google`, `/api/auth/google/callback` | – | Sign in with Google (redirects) |
| GET | `/api/verify-email?token=` | – | The link in a confirmation email; redirects to the app |
| POST | `/api/verify-email` | user | `204`. Sends the confirmation email again. |
| POST | `/api/password/forgot` | – | Body `{email}`. `204` whether or not an account uses it; if one does, a link to `/app/#/reset?token=…` is emailed (at most one a minute). `404` without the `SMTP_*` settings. Rate-limited like sign-in. |
| POST | `/api/password/reset` | – | Body `{token, password}`, the token from that link (single use, an hour). Sets the password, confirms the email, ends every other session and signs in: returns `/api/me`'s answer. `400` if the link expired or was used. |
| POST | `/api/auth/app-token` | – | For an Android app: trades the one-time code from Google sign-in in the phone's browser for a session token (`internal/account/app.go`). |
| GET | `/api/space` | user | `{members: [{name, email, me}], invites: [{email, created_at}], features: {shifts, ride, locks}, set_up}`. `set_up` is false until the features are first picked. |
| PUT | `/api/space/me` | user | Body `{name}` (empty: the part of the email before the @). The space, as above. |
| PUT | `/api/space/features` | user | Body `{shifts?, ride?, locks?}`: turns those on or off (left out: unchanged) and marks the space set up. The space, as above. `409` turning off locks while an app is locked. |
| POST, DELETE | `/api/space/invite-link` | user | POST makes an invite link, replacing an unused one: `201 {path, expires_at}` (`/join/<secret>`, shown once; single use, until used or cancelled: `expires_at` is a far-off date, for older apps). DELETE cancels it. `/api/space` shows `invite_link: {expires_at}` while one is open. |
| GET | `/join/{secret}` | – | Where an invite link points: keeps the secret in a cookie for sign-up (which it then allows, with any email, even with sign-up closed), and opens `/app/#/join`. |
| POST | `/api/space/invites` | user | Body `{email}`. The space. `409` if the address has an account or is invited elsewhere. Not in a demo. |
| DELETE | `/api/space/invites/{email}` | user | The space, or `404` |
| GET | `/api/places` | user | `[place]`: `{id, name, area, cuisine, category, lat, lng, map_url, notes, added_by, created_at, visit_count, last_visit, ratings: [{name, me, stars}], cover, cover_photo_id, cover_x, cover_y, photo_count, name_en, area_en, visit_notes: [{visited_on, note}]}`. `cover` is the thumbnail of the photo chosen as its cover (`PUT …/cover`), or else of its newest (`null` without photos), which the apps show instead of the category's icon; `cover_photo_id` is that photo's id, and `cover_x`/`cover_y` (`0`–`100`, default `50`) its focal point. A place is any place to go; `cuisine` is its kind ("Ramen", "公園") and `category` one of `eat`, `nature`, `culture`, `fun`, `relax`, `shopping`, `other`. `lat`/`lng` are where it is, `null` until known: a place added without them is looked up in the background (`LOCATE_PLACES`), and listing a space's places starts a round for those still missing (at most every 10 minutes). `visit_notes` are the visits with a note, newest first (left out when there are none), so the list can be searched by them. `name_en`/`area_en` are the name and area in English from Google Places, also for the search ("starbucks" finds スターバックス): looked up in the same background rounds as positions, with `GOOGLE_PLACES_API_KEY`; empty until then, and when Google has no English. |
| POST | `/api/places` | user | `201` and the place with its `visits`. Body `{name, area, cuisine, category, map_url, notes, lat, lng}` (`category` left out is `eat`; `lat` and `lng` both or neither, from the place picked in the search), plus optionally `visit: {visited_on, note}` (a first visit; its note also goes in `notes`, as for `…/visits`) and `stars` (your rating). |
| GET | `/api/places/search?q=&lat=&lng=` | user | Places to go (restaurants, cafés, parks, shrines, museums, onsen, malls…) whose names match `q` (2 to 100 characters; fewer gives `[]`), up to 8: `[{name, area, street, kind, category, lat, lng, meters, source}]`, `category` from the kind of place, near `lat`/`lng` first when given (the apps send where the phone is, when they may know without asking, else the person's bus stop); `meters` is how far each is from there (left out without `lat`/`lng`), and `source` is `openstreetmap`. From Photon (photon.komoot.io, OpenStreetMap data; `internal/place/search.go`). `502` when Photon doesn't answer. |
| GET | `/api/places/suggest?q=&lat=&lng=&lang=&session=` | user | What the add form suggests as a name is typed, as `search` gives (up to 8), or from Google Places when `GOOGLE_PLACES_API_KEY` is set: Autocomplete's (up to 8) and up to 3 well-known places (3,000 Google reviews or more, not places to eat) that a Text Search anywhere in Japan finds, each once: those within 20 km first, one named just what was typed first (unless a place to eat), then nearest first; then the well-known ones farther away; then the rest of Autocomplete's. So "ラーメン" lists the shops in town nearest first, and "大仏" far from Kamakura starts with 高徳院. A suggestion from Google has `place_id`, `name`, `street` (an address line), `kind` (Google's type), `category`, `source: "google"` and, given `lat`/`lng`, `meters` only; addresses and towns are left out; ask `google/{place_id}` for the rest. Without a key, or when Google fails, from Photon, as `search`. `lang` is `ja` or `en` (else `Accept-Language`); `session` is the form's token, the same for the `google` call, so Google bills them as one. (`internal/place/google.go`) |
| GET | `/api/places/google/{place_id}?lang=&session=` | user | A place Google suggested: `{name, area, street, kind, category, lat, lng, place_id, food, map_url}`. `name`, `area` and `street` are always in Japanese, as on the shop's sign; `food` is the kind of place in `lang` ("ラーメン屋", "公園", "Ramen restaurant"), empty for a plain restaurant; `map_url` is its own Google Maps link; `source` is `google`. `404` without a key, `502` when Google doesn't answer. |
| POST | `/api/places/lookup` | user | Body `{url, position?, details?, name?}`, a Google Maps link. `{name, map_url, area?, category?, food?, lat?, lng?, found_by_name?}`: the place's name read from where the link leads (`""` if it can't be read, or `name` if given). `lat`/`lng` come from the address (a pin, coordinates, or the place ID, `s2.go`); with `details: true` and `GOOGLE_PLACES_API_KEY` set, Google Places fills `area`, `category`, `food`, and coordinates when close to the link's position; with `position: true` and none of those, they are looked up by the name on OpenStreetMap (`found_by_name`; only when every match is in one spot, `geocode.go`). `400` for anything but a Google Maps address; it follows only Maps redirects (`internal/place/maps.go`). |
| GET | `/api/places/{id}` | user | The place, with `visits: [{id, visited_on, note, added_by, photos, comments}]`, newest first, and `comments: [{id, body, by, me, created_at}]`, oldest first (left out when there are none; `me` is whether you wrote it) |
| PATCH | `/api/places/{id}` | user | Changes the fields given (`category`, `lat`/`lng` too); others stay. A new `map_url` without `lat`/`lng` clears the position, to be looked up again. The place. |
| GET | `/api/places/map` | user | `{key}`: the Google Maps key the web page's map uses (`GOOGLE_MAPS_BROWSER_KEY`), `""` without one. |
| DELETE | `/api/places/{id}` | user | `204`. Its visits and ratings go with it. |
| POST | `/api/places/{id}/visits` | user | `201` and the place. Body `{visited_on: "YYYY-MM-DD", note}`: another time you went. |
| PATCH | `/api/places/{id}/visits/{visit}` | user | The place. Body `{visited_on, note}`, either left out to keep it. A note added to a visit without one is credited to who wrote it in the year's recap, not to who logged the visit. |
| DELETE | `/api/places/{id}/visits/{visit}` | user | The place. Its photos go with it; the last visit puts the place back on the want-to-go list. |
| POST | `/api/places/{id}/visits/{visit}/photos` | user | `201` and the place, whose visits carry `photos` (`{id, url, thumb_url, width, height, added_by}`). A multipart form: `width`, `height` (the original's pixels), `thumb` (a small JPEG or WebP the app made, up to 1 MB), then `photo`, the original file exactly as taken (JPEG, PNG, WebP, GIF or AVIF, up to 40 MB), never shrunk. `415` for anything else. |
| DELETE | `/api/places/{id}/photos/{photo}` | user | The place. If it was the cover, the newest photo is again. |
| PUT | `/api/places/{id}/cover` | user | `{photo_id?, x?, y?}`: sets the place's `cover` to `photo_id` (resetting `cover_x`/`cover_y` to `50` unless `x`/`y` are given), and/or adjusts the focal point (`x`, `y` in `0`–`100`). The place; `404` for a photo not the place's. |
| GET | `/api/photos/{id}` | user | The original photo, as it was sent. Cached by the browser (`private`, a year): a photo never changes. Another space's is a `404`. |
| GET | `/api/photos/{id}/thumb` | user | Its thumbnail. A place's `cover` (in the list) is its chosen photo's, or its newest's. |
| PUT | `/api/places/{id}/been` | user | The place. Body `{visited_on: "YYYY-MM-DD"}`. Logs a first visit, or moves the newest one there (older visits stay). Apps from before visits came back show only that date. |
| DELETE | `/api/places/{id}/been` | user | The place. Not been yet: its visits go, putting it back on the want-to-go list. |
| PUT | `/api/places/{id}/rating` | user | Body `{stars}`, 1 to 5, or 0 to clear yours. The place. |
| POST | `/api/places/{id}/comments` | user | `201` and the place. Body `{body}`, 1 to 1000 characters: what you thought of a place (been or want-to-go). |
| POST | `/api/places/{id}/visits/{visit}/comments` | user | `201` and the place. Body `{body}`, 1 to 1000 characters: what you thought of a specific visit. |
| DELETE | `/api/places/{id}/comments/{comment}` | user | The place. Only your own (place or visit comment); anyone else's is a `404`. |
| GET | `/api/wrapped` | user | `{years: [2026, 2025]}`: the calendar years that have at least one visit in the space, newest first. Used by the Android app's **Us › Our years** to rewatch past recaps year-round. |
| GET | `/api/wrapped/{year}` | user | The year's places as a story (`internal/place/wrapped.go`), from the visits that year: counts (`places`, `visits`, `days`, `cities`), `categories` most first, `months` (12), `stops` (the visits with a position, in the order they went), the farthest two places apart (`farthest`, `farthest_km`), the `biggest_day` (more than one place), `photos` and `most_photos`, a `collage` of up to 15, `loved` (places both gave five stars), up to 4 `words` (visit notes, place notes and comments, each with who wrote it), `first`, `last`, the want-to-go count and the newest 5 (`want`, `next`), and `music` (`{url, start_ms, version, mine}` or `null`; `mine`: you uploaded it). `404` for a year before 2000 or after 3000. The Android app shows it all January; before that, only to whoever uploaded the song (holding the Places title). |
| GET | `/api/wrapped/{year}/music` | user | The year's song, as uploaded (`ETag`, `Cache-Control: private, no-cache`). `404` without one. |
| PUT | `/api/wrapped/{year}/music?start=` | user | The body is the song itself (MP3, M4A, OGG, WAV or FLAC, at most 40 MB; `415` for anything else); `start` is where it starts playing, seconds or `m:ss`. `{url, start_ms, version, size, content_type}`. Kept in the database in 1 MB parts, never in the repository or the app. Uploaded from the website's hidden `#/wrapped/music`. |
| PATCH | `/api/wrapped/{year}/music` | user | Body `{start_ms}`: where the song starts. As PUT. |
| DELETE | `/api/wrapped/{year}/music` | user | `204`. |
| GET | `/api/shifts?month=YYYY-MM` | user | `{month, settings, days: [{date, code, kind, label, start, end, problem, with, others, people}], closing_days, closing_custom}`; the current month by default. `closing_days` are the month's 締め申請通知 days as dates in it: the usual ones from the settings, or its own (`closing_custom`). `with` (working days only, left out when empty) names the others on the same shift. `others` (left out when empty) are the others on other shifts whose hours overlap it, by start: `[{name, code, day_offset, start, end}]`, where `day_offset` is -1 for a night shift from the day before and 1 for an early shift the next day. `people` (working days only, left out when empty) is everyone kept for the day, `[{name, code, day_offset}]`: those on the same shift or whose hours overlap it (and anyone whose hours aren't known yet, from a letter with no length). `with` and `others` are worked out from them each time. Times are worked out from the codes when read. |
| PUT | `/api/shifts/month` | user | Body `{month, days: [{date, code, people?: [{name, code, day_offset?}]}], corrections?: [{from, to}], closing_days?}`: replaces the month's days (an empty code clears a day). `people`: everyone around the day, up to 80, names up to 40 characters, each once; kept for working days only, and only those on the day's shift or whose hours overlap it (or can't be told yet); those with a code that isn't a shift are left out. App versions from before `people` send `with` (up to 30 names, taken to be on the day's code) and `others` instead, used when `people` is left out. `corrections` are names the photo reader got wrong, as fixed while checking a scan (up to 200): they're remembered, and later scans use them. `closing_days`, if sent, are this month's 締め申請通知 days (dates in it, up to 10; `[]` for none); the usual days make it follow the settings again, and leaving it out keeps them. The month, as above. |
| POST | `/api/shifts/read` | user | Multipart `photo` (JPEG, PNG or WebP, up to 8 MB). Reads the person's row (settings `name_on_sheet`) and answers with the month as above plus `name_as_read` and `notes`; **saves nothing**. A shift with a small 有休 printed under it comes back as 有休 (paid leave), and `notes` lists those days. On working days, `with` lists the others with exactly the same code that day, `others` the others whose hours overlap the shift (including a night shift from the day before, and the next morning's early shifts a night shift runs into), and `people` both; nobody whose hours don't overlap is kept, and nothing else about them is. Names are matched to what the space already knows: a remembered correction, else the one saved coworker a character or two off (`notes` lists what changed), and the reader is told the known names. `503` without `GEMINI_API_KEY`. Reading takes a few minutes, longer than CloudFront waits, so the apps use the two below instead; this stays for app versions already installed. |
| POST | `/api/shifts/reads` | user | The same photo, read in the background: answers `202` `{"id"}` at once (or the same errors as above, checked before reading), or `429` with 3 reads already going in the space. |
| GET | `/api/shifts/reads/{id}` | user | A read started above: `202` `{"status": "reading", "name_as_read", "days_read", "days_in_month", "row_done", "work_days", "people_read"}` until it's done (how far it's got: the name once found, then the days as they're read, `days_read` staying 0 while the sheet is looked over; then, once `row_done`, who else is working, read alongside: `people_read` of the row's `work_days`), then exactly what `POST /api/shifts/read` answers (the month, or its error). `404` for another space's read, or one finished over 10 minutes ago or lost to a restart: send the photo again. |
| GET, PUT | `/api/shifts/settings` | user | `{person_name, name_on_sheet, lengths: {letters: hours}, time_zone, closing_days, meal_reminders, feed_path, reader}`. `lengths` are by the 1–3 letters after a code's hour (`F` for `13F`, `LE` for `HPA 13LE`). `closing_days`: the days of the month the hours are sent in (締め申請通知), marked on the calendar; 31 means the last day (default `[15, 31]`). `meal_reminders`: customizable `{breakfast, lunch, dinner}` rules per shift kind (`Early`, `Middle`, `Late`, `Night`) and `Off`. PUT changes the fields given. |
| POST, DELETE | `/api/shifts/feed` | user | Turns the calendar feed on with a new secret address (`feed_path`), or off. |
| GET | `/api/shifts/feed/{secret}.ics` | – | The calendar feed (iCalendar): shifts (titles only: no coworkers' names, since it can be shared) and all-day 締め申請通知 events (`closing_days`, or a month's own), two months back to a year ahead, for Google Calendar's "From URL". The secret address is the key. |
| POST | `/mcp` | MCP token | The MCP server (Streamable HTTP, JSON responses only). `Authorization: Bearer <token>`; without one, `401` with `WWW-Authenticate: Bearer resource_metadata="…"`. Tools: `get_shift_settings`, `get_shifts`, `save_month_shifts`, `list_places`, `add_place`, `log_visit`, `get_screen_time` (both people's daily minutes in their locked apps, 1 to 60 days, by app). |
| GET, DELETE | `/api/mcp/tokens[/{id}]` | user | Claude's connections: `{id, name, created_at, last_used_at, signed_in}`. Deleting one disconnects it. |
| GET | `/.well-known/oauth-protected-resource[/mcp]`, `/.well-known/oauth-authorization-server` | – | Sign-in metadata for MCP clients (RFC 9728, RFC 8414). |
| POST | `/oauth/register` | – | Dynamic client registration (RFC 7591). |
| GET | `/oauth/authorize` | – | Checks the client, redirect URI and PKCE (S256), then sends the browser to the Connect page (`/app/#/connect`). |
| GET, POST | `/api/mcp/authorize` | user | For the Connect page: who is asking, then allow or deny; answers `{redirect_to}`. |
| POST | `/oauth/token` | – | `authorization_code` or `refresh_token` grants: `{access_token, token_type, expires_in: 3600, refresh_token}`. |
| GET | `/privacy` | – | The privacy page (Google's consent screen links to it). |
| GET | `/api/activity` | user | The space's latest 50 changes: `[{id, at, who, me, via, kind, details}]`, newest first. `via` is `app` or `claude`; the app words each `kind` (`shifts_saved`, `shift_settings`, `rated`, …). `?bus=1` (the phone's notification check) includes ride alarms started and ended (`bus_started`, with the stop's `name`; `bus_ended`, with `name` and `arrived`), which are otherwise left out. |
| GET, PUT | `/api/bus/stop` | user | For older apps: `{set, name, lat, lng, alert_meters, buzz}`, the signed-in person's stop used last, and how the phone buzzes (`gentle`, `strong` or `strongest`; `strong` by default). PUT `{name, lat, lng, alert_meters, buzz?}` (200 m to 5 km; 800 by default) changes that stop (or adds the first), keeping its shifts. Without `buzz`, it stays as it was. |
| GET, POST | `/api/bus/stops` | user | The signed-in person's stops: `{stops: [{id, name, lat, lng, alert_meters, kind, buzz, shifts, ask}], last_id, buzz}`, oldest first. `kind` is `bus` (a bus stop; stops saved before it existed) or `train` (a station). Each stop's `buzz` is how the phone buzzes there (`gentle`, `strong` or `strongest`); the top-level `buzz` is for older apps, which buzz one way at every stop. `shifts` are the kinds of shift (`Early`, `Middle`, `Late`, `Night`) a stop is for; each is on one stop at most. `ask` is whether the Android app asks "Start the ride alarm?" when a shift whose stop it is ends (`false` until switched on; that's done stop by stop, as stops are each person's but the shifts are one person's). `last_id` is the stop used last (0 for none), for when no shift says. POST `{name, lat, lng, alert_meters, shifts?, ask?, kind?, buzz?}` adds one (up to 10; `201`; a bus stop without `kind`, strong without `buzz`), taking its shifts from the others; it's the one used last only if it's the first. |
| PUT, DELETE | `/api/bus/stops/{id}` | user | Changes a stop (`{name, lat, lng, alert_meters, shifts?, ask?, kind?, buzz?}`; any of the last four left out, it keeps its own) or removes it. Answers the stops. Another person's stop is a `404`. |
| POST | `/api/bus/stops/{id}/use` | user | A trip to the stop has started: it's the one used last, and the history records `bus_started` with the stop's name. Answers the stops. |
| POST | `/api/bus/stops/{id}/done` | user | A ride to the stop has ended: `{arrived}`, true when the phone got within the alert distance and buzzed, false when it was stopped before. The history records `bus_ended` with the stop's name and `arrived`, so the other person is told. Answers the stops. |
| POST | `/api/bus/rides` | user | A ride to a stop that isn't saved has started: `{name}`. The history records `bus_started` with the name; the stops, and which was used last, stay as they were. `204`. |
| POST | `/api/bus/rides/done` | user | That ride has ended: `{name, arrived}`, recorded as `bus_ended` like a saved stop's. `204`. |
| PUT | `/api/bus/buzz` | user | `{buzz}`, as older apps set how the phone buzzes: every stop's. Answers the stops; `400` before there's a stop. |
| GET | `/api/bus/search?q=&lat=&lng=` | user | Bus stops and stations whose names match `q` (2 to 80 characters; fewer gives `[]`), up to 8: `[{name, area, kind: "bus"\|"train", lat, lng}]`, near `lat`/`lng` first when given. With more than one word, the last (or else the first) can be the town: `新林 知立` puts 新林 stops within 15 km of Chiryu first. From Photon (photon.komoot.io, OpenStreetMap data); a stop's two sides of the road come back as one. `502` when Photon doesn't answer. |
| PUT, DELETE | `/api/push/token` | user | `204`. Body `{token}`: the phone's Firebase Cloud Messaging token, kept for (or, on sign-out, taken from) the signed-in person. A token kept for someone else moves to them. |
| GET | `/api/locks` | user | `{locks: [{id, package, label, mine, owner, created_at, open_until}], requests: [request], partner}`. Both people's locked apps, yours first; `open_until` is when an allowed opening ends (`null` while locked). `requests` are the latest 30, newest first: `{id, lock_id, package, label, kind, minutes, message, status, reply, open_until, mine, who, created_at, answered_at, expires_at?}`, `kind` `open`, `remove` (unlock for good) or `override` (opened without asking), `status` `pending`, `allowed`, `denied`, `cancelled` or `expired` (15 minutes without an answer). `partner` is the other person's name, `""` before they've joined. `phones`: how each phone with locked apps last checked in, `[{mine, owner, covering, usage_access, overlay, watching, reason, checked_at, quiet}]` (`quiet`: no check-in for a day). `usage`: screen time in the apps still locked, the last 15 days, `[{mine, owner, package, label, day, minutes}]` (`day` is the phone's date; days with no time left out). |
| POST | `/api/locks` | user | Body `{package, label}` (an Android package name; the app's name, up to 80 characters). Locks one of your own apps: `201` and the page above. `409` before your partner has joined, for an app already locked, or past 50. Pushes `lock_added` to the other phone. |
| POST | `/api/locks/requests` | user | Body `{lock_id, kind?, minutes, message?}`: asks the other person to open one of your locked apps for `minutes` (1 to 240), or with `kind: "remove"` to unlock it for good. `message` up to 200 characters. Replaces a request still waiting for the same app. `201` and the request; pushes `lock_request` to the other phone. |
| GET | `/api/locks/requests/{id}` | user | The request, as the asking phone waits for an answer. |
| POST | `/api/locks/requests/{id}/answer` | user | Body `{allow, minutes?, reply?}`: the other person's answer, allowing it for what was asked or `minutes` of their own. Allowing a `remove` deletes the lock. The request; `403` for your own, `409` once answered, cancelled or expired. Pushes `lock_answer` to the asker. |
| DELETE | `/api/locks/requests/{id}` | user | Takes back your own request while it waits; the request. Pushes `lock_cancelled`. |
| PUT | `/api/locks/check-in` | user | `204`. Body `{usage_access, overlay, watching, watching_since?, booted_at?, reason?, usage?}`: a phone with locked apps saying, every 15 minutes, whether it can cover them (`reason: "signed_out"` when signing out). The other phone gets `lock_check` when covering stops (`state: "off"`, `reason` `usage_access`, `overlay`, `stopped` or `signed_out`), starts again (`on`), when the watcher started after the last check-in other than by the phone starting (`restarted`, `from`, `to`), and once when a phone that was covering hasn't checked in for a day (`quiet`, `since`; looked for as phones check in). `usage`: `[{day, package, minutes}]`, each locked app's minutes in front on the phone's day (today and yesterday; at most 100, days within 3 days, 0 to 1440 minutes, else `400`); apps that aren't locked are ignored, and rows go after 90 days. |
| POST | `/api/locks/{id}/override` | user | Body `{minutes, message?}`: opens one of your locked apps now without asking (an emergency). `201` and the request, allowed at once; pushes `lock_override` to the other phone. |
| GET | `/api/watch` | user | `{session, queue, now_ms}`. `session` (`null` when nothing is playing): `{seq, rev, video_id, title, channel, playing, position_ms, at_ms, paused, finished, started_by, people: [{name, me, joined, invited, ready, why}], did}`; where the video is now is `position_ms` plus `now_ms - at_ms` while `playing`. `seq` names the video, `rev` bumps on every change. `why`, for someone joined but not ready: `loading`, `ad` or `elsewhere` (another video opened). `did` is the latest thing someone did, for the other phone to say (`null` before any): `{id, who, me, what, from_ms, position_ms, video_id, title}`, `what` `paused`, `moved` (`from_ms` is where it was before several moves in a row), `skipped`, `started`, `joined`, `left` or `queued` (`video_id`, `title`). `queue`: `[{id, video_id, title, channel, added_by, created_at}]`, next first. |
| GET | `/api/watch/video/{id}` | user | `{video_id, title, channel}`: a video's title and channel from YouTube, to name one shared from YouTube; both `""` when YouTube doesn't say (a private video). |
| GET | `/api/watch/events` | user | Server-sent events: the state above each time it changes (`data:` lines), a comment every 15 seconds, closed after 5 minutes for the phone to reconnect. |
| POST | `/api/watch/find` | user | Body `{title, channel?, duration_ms?}`: what YouTube says of a video it's showing. `{video_id, title, channel}`: the video, found with the YouTube Data API, only when its length is within 2 seconds and its title or channel is the same (so a translated title is found by its channel); `404` when none is, `503` without `YOUTUBE_API_KEY`. |
| POST | `/api/watch/start` | user | Body `{video_id, position_ms?}` or `{queue_id}`: plays a video for both of you. Starts a session and asks the other person (push `watch_invite`, waiting 2 minutes), or, in one already going, plays it next for everyone in it. The state. |
| POST | `/api/watch/join`, `/decline`, `/leave` | user | Joins the session (or answers its invitation), turns it down, or leaves it; the last one out ends it. The state. |
| POST | `/api/watch/control` | user | Body `{seq, playing, position_ms}`: someone played, paused or moved the video. `409` once `seq` has moved on. The state. |
| POST | `/api/watch/ready` | user | Body `{seq, ready, why?}`: this phone has the video open and waiting (or no longer, and `why`: `loading`, the default, `ad` or `elsewhere`). The video plays once every phone in it is ready; a phone not ready for 15 seconds (it can't see its YouTube) is played without when someone presses play, until it's ready again. The state. |
| POST | `/api/watch/next` | user | Body `{seq, skipped?}`: video `seq` ended, or this person `skipped` it; the first in the queue plays, or the session is finished. The state. |
| POST | `/api/watch/queue` | user | Body `{video_id}`: adds a video to the end of the queue (at most 100), and tells the other person: through the session (`did`) if they're in it, or else with a push (`watch_queued`: `who`, `title`, `video_id`). `201` and the state. |
| DELETE | `/api/watch/queue/{id}` | user | Takes a video out of the queue. The state. |
| POST | `/api/watch/queue/{id}/up` | user | Moves a queued video up one. The state. |
| GET | `/api/downloads` | – | `{android: {url, size, updated, version, version_name, changelog?} \| null}`: the APK, while there is one. `version` is its `versionCode`, which the app compares with its own. Optional `?since=<versionCode>` filters `changelog` to entries newer than `since`. |
| GET | `/download/samfran.apk` | – | The Android app |
| GET | `/healthz` | – | `{status: "ok", version}` if the database is reachable, else `503` |

Errors are `{"error": "message"}` with a matching status code. Requests that change data must come from the site itself (the `Origin` check), and the session cookie is `HttpOnly` and `SameSite=Lax`.
