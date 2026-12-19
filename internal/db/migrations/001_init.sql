-- The whole schema, in SQLite's dialect: what 001–040 built in PostgreSQL,
-- squashed when SamFran moved to SQLite (git history has the old files).
--
-- Timestamps are UTC text in DATETIME columns. Queries pass times from Go
-- (db.Now()); a created_at left out of an INSERT defaults to the database's
-- UTC clock in the same format. Days (shifts.day, place_visits.visited_on,
-- lock_usage.day) are 'YYYY-MM-DD' text and months 'YYYY-MM-01'.
--
-- Lists that are only read whole are JSON arrays in TEXT: shifts.coworkers
-- and others, shift_settings.closing_days, shift_closing_months.days,
-- bus_saved_stops.shifts (a user's few stops are filtered in Go) and
-- mcp_clients.redirect_uris.
--
-- Everything belongs to a space (internal/space); a space whose last member
-- leaves is deleted with everything in it (the trigger at the end).

CREATE TABLE activity (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    space_id INTEGER NOT NULL REFERENCES spaces (id) ON DELETE CASCADE,
    user_id INTEGER REFERENCES users (id) ON DELETE SET NULL,
    via TEXT DEFAULT 'app' NOT NULL,
    kind TEXT NOT NULL,
    details TEXT DEFAULT '{}' NOT NULL,
    created_at DATETIME DEFAULT (strftime('%Y-%m-%d %H:%M:%f+00:00', 'now')) NOT NULL
);
CREATE INDEX activity_space_created_idx ON activity (space_id, created_at DESC);

CREATE TABLE app_codes (
    code_hash BLOB NOT NULL,
    user_id INTEGER NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    challenge BLOB NOT NULL,
    expires_at DATETIME NOT NULL,
    PRIMARY KEY (code_hash)
);
CREATE INDEX app_codes_user_id_idx ON app_codes (user_id);

CREATE TABLE app_lock_requests (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    space_id INTEGER NOT NULL REFERENCES spaces (id) ON DELETE CASCADE,
    user_id INTEGER NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    lock_id INTEGER REFERENCES app_locks (id) ON DELETE SET NULL,
    package TEXT NOT NULL,
    label TEXT NOT NULL,
    kind TEXT NOT NULL,
    minutes INTEGER DEFAULT 0 NOT NULL,
    message TEXT DEFAULT '' NOT NULL,
    status TEXT DEFAULT 'pending' NOT NULL,
    reply TEXT DEFAULT '' NOT NULL,
    open_until DATETIME,
    answered_by INTEGER REFERENCES users (id) ON DELETE SET NULL,
    answered_at DATETIME,
    created_at DATETIME DEFAULT (strftime('%Y-%m-%d %H:%M:%f+00:00', 'now')) NOT NULL,
    CHECK ((kind IN ('open', 'remove', 'override'))),
    CHECK ((status IN ('pending', 'allowed', 'denied', 'cancelled')))
);
CREATE INDEX app_lock_requests_lock_id_idx ON app_lock_requests (lock_id);
CREATE INDEX app_lock_requests_space_id_idx ON app_lock_requests (space_id, created_at DESC);
CREATE INDEX app_lock_requests_user_id_idx ON app_lock_requests (user_id);

CREATE TABLE app_locks (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    space_id INTEGER NOT NULL REFERENCES spaces (id) ON DELETE CASCADE,
    user_id INTEGER NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    package TEXT NOT NULL,
    label TEXT NOT NULL,
    created_at DATETIME DEFAULT (strftime('%Y-%m-%d %H:%M:%f+00:00', 'now')) NOT NULL,
    UNIQUE (user_id, package)
);
CREATE INDEX app_locks_space_id_idx ON app_locks (space_id);

CREATE TABLE bus_saved_stops (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    user_id INTEGER NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    name TEXT DEFAULT '' NOT NULL,
    lat REAL NOT NULL,
    lng REAL NOT NULL,
    alert_meters INTEGER DEFAULT 800 NOT NULL,
    shifts TEXT DEFAULT '[]' NOT NULL,
    used_at DATETIME DEFAULT (strftime('%Y-%m-%d %H:%M:%f+00:00', 'now')) NOT NULL,
    created_at DATETIME DEFAULT (strftime('%Y-%m-%d %H:%M:%f+00:00', 'now')) NOT NULL,
    ask BOOLEAN DEFAULT false NOT NULL,
    kind TEXT DEFAULT 'bus' NOT NULL,
    buzz TEXT DEFAULT 'strong' NOT NULL,
    sound_after INTEGER DEFAULT 60 NOT NULL,
    sound_aloud BOOLEAN DEFAULT false NOT NULL,
    CHECK (((alert_meters >= 200) AND (alert_meters <= 5000))),
    CHECK ((buzz IN ('gentle', 'strong', 'strongest'))),
    CHECK ((kind IN ('bus', 'train'))),
    CHECK ((sound_after IN (0, 30, 60, 120)))
);
CREATE INDEX bus_saved_stops_user ON bus_saved_stops (user_id);

CREATE TABLE bus_stops (
    user_id INTEGER NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    name TEXT DEFAULT '' NOT NULL,
    lat REAL NOT NULL,
    lng REAL NOT NULL,
    alert_meters INTEGER DEFAULT 800 NOT NULL,
    updated_at DATETIME DEFAULT (strftime('%Y-%m-%d %H:%M:%f+00:00', 'now')) NOT NULL,
    buzz TEXT DEFAULT 'strong' NOT NULL,
    PRIMARY KEY (user_id),
    CHECK (((alert_meters >= 200) AND (alert_meters <= 5000))),
    CHECK ((buzz IN ('gentle', 'strong', 'strongest')))
);

CREATE TABLE calendar_links (
    user_id INTEGER NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    space_id INTEGER NOT NULL REFERENCES spaces (id) ON DELETE CASCADE,
    refresh_sealed BLOB NOT NULL,
    calendar_id TEXT DEFAULT '' NOT NULL,
    created_at DATETIME DEFAULT (strftime('%Y-%m-%d %H:%M:%f+00:00', 'now')) NOT NULL,
    synced_at DATETIME,
    last_error TEXT DEFAULT '' NOT NULL,
    PRIMARY KEY (user_id)
);
CREATE INDEX calendar_links_space_id_idx ON calendar_links (space_id);

CREATE TABLE email_tokens (
    token_hash BLOB NOT NULL,
    user_id INTEGER NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    email TEXT NOT NULL,
    expires_at DATETIME NOT NULL,
    created_at DATETIME DEFAULT (strftime('%Y-%m-%d %H:%M:%f+00:00', 'now')) NOT NULL,
    PRIMARY KEY (token_hash)
);
CREATE INDEX email_tokens_user_id_idx ON email_tokens (user_id);

CREATE TABLE lock_checkins (
    user_id INTEGER NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    space_id INTEGER NOT NULL REFERENCES spaces (id) ON DELETE CASCADE,
    usage_access BOOLEAN NOT NULL,
    "overlay" BOOLEAN NOT NULL,
    watching BOOLEAN NOT NULL,
    reason TEXT DEFAULT '' NOT NULL,
    watching_since DATETIME,
    checked_at DATETIME DEFAULT (strftime('%Y-%m-%d %H:%M:%f+00:00', 'now')) NOT NULL,
    quiet_told BOOLEAN DEFAULT false NOT NULL,
    PRIMARY KEY (user_id)
);
CREATE INDEX lock_checkins_space_id_idx ON lock_checkins (space_id);

CREATE TABLE lock_usage (
    user_id INTEGER NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    space_id INTEGER NOT NULL REFERENCES spaces (id) ON DELETE CASCADE,
    package TEXT NOT NULL,
    day TEXT NOT NULL,
    minutes INTEGER NOT NULL,
    updated_at DATETIME DEFAULT (strftime('%Y-%m-%d %H:%M:%f+00:00', 'now')) NOT NULL,
    PRIMARY KEY (user_id, package, day),
    CHECK (((minutes >= 0) AND (minutes <= 1440)))
);
CREATE INDEX lock_usage_space_day_idx ON lock_usage (space_id, day);

CREATE TABLE mcp_auth_codes (
    code_hash BLOB NOT NULL,
    client_id TEXT NOT NULL REFERENCES mcp_clients (client_id) ON DELETE CASCADE,
    user_id INTEGER NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    redirect_uri TEXT NOT NULL,
    code_challenge TEXT NOT NULL,
    expires_at DATETIME NOT NULL,
    PRIMARY KEY (code_hash)
);

CREATE TABLE mcp_clients (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    client_id TEXT NOT NULL,
    name TEXT NOT NULL,
    redirect_uris TEXT NOT NULL,
    created_at DATETIME DEFAULT (strftime('%Y-%m-%d %H:%M:%f+00:00', 'now')) NOT NULL,
    UNIQUE (client_id)
);

CREATE TABLE mcp_tokens (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    token_hash BLOB NOT NULL,
    user_id INTEGER NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    name TEXT DEFAULT '' NOT NULL,
    client_id TEXT REFERENCES mcp_clients (client_id) ON DELETE CASCADE,
    expires_at DATETIME,
    refresh_hash BLOB,
    created_at DATETIME DEFAULT (strftime('%Y-%m-%d %H:%M:%f+00:00', 'now')) NOT NULL,
    last_used_at DATETIME,
    UNIQUE (refresh_hash),
    UNIQUE (token_hash)
);
CREATE INDEX mcp_tokens_user_id_idx ON mcp_tokens (user_id);

CREATE TABLE password_tokens (
    token_hash BLOB NOT NULL,
    user_id INTEGER NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    email TEXT NOT NULL,
    expires_at DATETIME NOT NULL,
    created_at DATETIME DEFAULT (strftime('%Y-%m-%d %H:%M:%f+00:00', 'now')) NOT NULL,
    PRIMARY KEY (token_hash)
);
CREATE INDEX password_tokens_user_id_idx ON password_tokens (user_id);

CREATE TABLE place_comments (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    place_id INTEGER NOT NULL REFERENCES places (id) ON DELETE CASCADE,
    user_id INTEGER NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    body TEXT NOT NULL,
    created_at DATETIME DEFAULT (strftime('%Y-%m-%d %H:%M:%f+00:00', 'now')) NOT NULL,
    visit_id INTEGER REFERENCES place_visits (id) ON DELETE CASCADE
);
CREATE INDEX place_comments_place_id_idx ON place_comments (place_id, created_at);
CREATE INDEX place_comments_user_id_idx ON place_comments (user_id);
CREATE INDEX place_comments_visit_id_idx ON place_comments (visit_id, created_at) WHERE visit_id IS NOT NULL;

CREATE TABLE place_photo_parts (
    photo_id INTEGER NOT NULL REFERENCES place_photos (id) ON DELETE CASCADE,
    seq INTEGER NOT NULL,
    data BLOB NOT NULL,
    PRIMARY KEY (photo_id, seq)
);

CREATE TABLE place_photos (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    place_id INTEGER NOT NULL REFERENCES places (id) ON DELETE CASCADE,
    visit_id INTEGER NOT NULL REFERENCES place_visits (id) ON DELETE CASCADE,
    content_type TEXT NOT NULL,
    size INTEGER DEFAULT 0 NOT NULL,
    width INTEGER DEFAULT 0 NOT NULL,
    height INTEGER DEFAULT 0 NOT NULL,
    thumb BLOB DEFAULT X'' NOT NULL,
    thumb_type TEXT DEFAULT 'image/jpeg' NOT NULL,
    added_by INTEGER REFERENCES users (id) ON DELETE SET NULL,
    created_at DATETIME DEFAULT (strftime('%Y-%m-%d %H:%M:%f+00:00', 'now')) NOT NULL
);
CREATE INDEX place_photos_place_id_idx ON place_photos (place_id, id);
CREATE INDEX place_photos_visit_id_idx ON place_photos (visit_id, id);

CREATE TABLE place_ratings (
    place_id INTEGER NOT NULL REFERENCES places (id) ON DELETE CASCADE,
    user_id INTEGER NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    stars INTEGER NOT NULL,
    updated_at DATETIME DEFAULT (strftime('%Y-%m-%d %H:%M:%f+00:00', 'now')) NOT NULL,
    PRIMARY KEY (place_id, user_id),
    CHECK (((stars >= 1) AND (stars <= 5)))
);
CREATE INDEX place_ratings_user_id_idx ON place_ratings (user_id);

CREATE TABLE place_visits (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    place_id INTEGER NOT NULL REFERENCES places (id) ON DELETE CASCADE,
    visited_on TEXT NOT NULL,
    note TEXT DEFAULT '' NOT NULL,
    added_by INTEGER REFERENCES users (id) ON DELETE SET NULL,
    created_at DATETIME DEFAULT (strftime('%Y-%m-%d %H:%M:%f+00:00', 'now')) NOT NULL
);
CREATE INDEX place_visits_place_id_idx ON place_visits (place_id, visited_on DESC);

CREATE TABLE places (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    space_id INTEGER NOT NULL REFERENCES spaces (id) ON DELETE CASCADE,
    name TEXT NOT NULL,
    area TEXT DEFAULT '' NOT NULL,
    cuisine TEXT DEFAULT '' NOT NULL,
    map_url TEXT DEFAULT '' NOT NULL,
    notes TEXT DEFAULT '' NOT NULL,
    added_by INTEGER REFERENCES users (id) ON DELETE SET NULL,
    created_at DATETIME DEFAULT (strftime('%Y-%m-%d %H:%M:%f+00:00', 'now')) NOT NULL,
    updated_at DATETIME DEFAULT (strftime('%Y-%m-%d %H:%M:%f+00:00', 'now')) NOT NULL,
    category TEXT DEFAULT 'eat' NOT NULL,
    lat REAL,
    lng REAL,
    located BOOLEAN DEFAULT false NOT NULL,
    cover_photo_id INTEGER REFERENCES place_photos (id) ON DELETE SET NULL,
    cover_x INTEGER DEFAULT 50 NOT NULL,
    cover_y INTEGER DEFAULT 50 NOT NULL,
    name_en TEXT DEFAULT '' NOT NULL,
    area_en TEXT DEFAULT '' NOT NULL,
    english_of TEXT,
    CHECK (((cover_x >= 0) AND (cover_x <= 100))),
    CHECK (((cover_y >= 0) AND (cover_y <= 100)))
);
CREATE INDEX places_space_id_idx ON places (space_id);

CREATE TABLE push_tokens (
    token TEXT NOT NULL,
    user_id INTEGER NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    updated_at DATETIME DEFAULT (strftime('%Y-%m-%d %H:%M:%f+00:00', 'now')) NOT NULL,
    PRIMARY KEY (token)
);
CREATE INDEX push_tokens_user_id_idx ON push_tokens (user_id);

CREATE TABLE sessions (
    token_hash BLOB NOT NULL,
    user_id INTEGER NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    expires_at DATETIME NOT NULL,
    created_at DATETIME DEFAULT (strftime('%Y-%m-%d %H:%M:%f+00:00', 'now')) NOT NULL,
    PRIMARY KEY (token_hash)
);
CREATE INDEX sessions_expires_at_idx ON sessions (expires_at);
CREATE INDEX sessions_user_id_idx ON sessions (user_id);

CREATE TABLE shift_closing_months (
    space_id INTEGER NOT NULL REFERENCES spaces (id) ON DELETE CASCADE,
    month TEXT NOT NULL,
    days TEXT NOT NULL,
    updated_at DATETIME DEFAULT (strftime('%Y-%m-%d %H:%M:%f+00:00', 'now')) NOT NULL,
    PRIMARY KEY (space_id, month)
);

CREATE TABLE shift_name_fixes (
    space_id INTEGER NOT NULL REFERENCES spaces (id) ON DELETE CASCADE,
    misread TEXT NOT NULL,
    name TEXT NOT NULL,
    updated_at DATETIME DEFAULT (strftime('%Y-%m-%d %H:%M:%f+00:00', 'now')) NOT NULL,
    PRIMARY KEY (space_id, misread)
);

CREATE TABLE shift_settings (
    space_id INTEGER NOT NULL REFERENCES spaces (id) ON DELETE CASCADE,
    person_name TEXT DEFAULT '' NOT NULL,
    name_on_sheet TEXT DEFAULT '' NOT NULL,
    lengths TEXT,
    time_zone TEXT DEFAULT 'Asia/Tokyo' NOT NULL,
    feed_token TEXT,
    updated_at DATETIME DEFAULT (strftime('%Y-%m-%d %H:%M:%f+00:00', 'now')) NOT NULL,
    closing_days TEXT DEFAULT '[]' NOT NULL,
    meal_reminders TEXT,
    PRIMARY KEY (space_id),
    UNIQUE (feed_token)
);

CREATE TABLE shifts (
    space_id INTEGER NOT NULL REFERENCES spaces (id) ON DELETE CASCADE,
    day TEXT NOT NULL,
    code TEXT NOT NULL,
    updated_at DATETIME DEFAULT (strftime('%Y-%m-%d %H:%M:%f+00:00', 'now')) NOT NULL,
    coworkers TEXT DEFAULT '[]' NOT NULL,
    "others" TEXT DEFAULT '[]' NOT NULL,
    PRIMARY KEY (space_id, day)
);

CREATE TABLE space_invite_links (
    token_hash BLOB NOT NULL,
    space_id INTEGER NOT NULL REFERENCES spaces (id) ON DELETE CASCADE,
    created_by INTEGER REFERENCES users (id) ON DELETE SET NULL,
    expires_at DATETIME NOT NULL,
    used_at DATETIME,
    used_by INTEGER REFERENCES users (id) ON DELETE SET NULL,
    created_at DATETIME DEFAULT (strftime('%Y-%m-%d %H:%M:%f+00:00', 'now')) NOT NULL,
    PRIMARY KEY (token_hash)
);
CREATE INDEX space_invite_links_space_id_idx ON space_invite_links (space_id);

CREATE TABLE space_invites (
    email TEXT NOT NULL,
    space_id INTEGER NOT NULL REFERENCES spaces (id) ON DELETE CASCADE,
    invited_by INTEGER REFERENCES users (id) ON DELETE SET NULL,
    created_at DATETIME DEFAULT (strftime('%Y-%m-%d %H:%M:%f+00:00', 'now')) NOT NULL,
    PRIMARY KEY (email)
);
CREATE INDEX space_invites_space_id_idx ON space_invites (space_id);

CREATE TABLE space_members (
    user_id INTEGER NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    space_id INTEGER NOT NULL REFERENCES spaces (id) ON DELETE CASCADE,
    display_name TEXT DEFAULT '' NOT NULL,
    joined_at DATETIME DEFAULT (strftime('%Y-%m-%d %H:%M:%f+00:00', 'now')) NOT NULL,
    PRIMARY KEY (user_id)
);
CREATE INDEX space_members_space_id_idx ON space_members (space_id);

CREATE TABLE spaces (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    created_at DATETIME DEFAULT (strftime('%Y-%m-%d %H:%M:%f+00:00', 'now')) NOT NULL,
    shifts BOOLEAN DEFAULT false NOT NULL,
    ride BOOLEAN DEFAULT true NOT NULL,
    locks BOOLEAN DEFAULT false NOT NULL,
    set_up BOOLEAN DEFAULT false NOT NULL
);

CREATE TABLE users (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    email TEXT NOT NULL,
    password_hash TEXT NOT NULL,
    created_at DATETIME DEFAULT (strftime('%Y-%m-%d %H:%M:%f+00:00', 'now')) NOT NULL,
    google_sub TEXT,
    email_verified_at DATETIME,
    demo_expires_at DATETIME,
    UNIQUE (email),
    UNIQUE (google_sub)
);
CREATE INDEX users_demo_expires_at_idx ON users (demo_expires_at) WHERE demo_expires_at IS NOT NULL;

CREATE TABLE wrapped_music (
    space_id INTEGER NOT NULL REFERENCES spaces (id) ON DELETE CASCADE,
    year INTEGER NOT NULL,
    content_type TEXT NOT NULL,
    size INTEGER DEFAULT 0 NOT NULL,
    start_ms INTEGER DEFAULT 0 NOT NULL,
    added_by INTEGER REFERENCES users (id) ON DELETE SET NULL,
    updated_at DATETIME DEFAULT (strftime('%Y-%m-%d %H:%M:%f+00:00', 'now')) NOT NULL,
    PRIMARY KEY (space_id, year),
    CHECK ((start_ms >= 0))
);

CREATE TABLE wrapped_music_parts (
    space_id INTEGER NOT NULL,
    year INTEGER NOT NULL,
    seq INTEGER NOT NULL,
    data BLOB NOT NULL,
    PRIMARY KEY (space_id, year, seq),
    FOREIGN KEY (space_id, year) REFERENCES wrapped_music (space_id, year) ON DELETE CASCADE
);

-- A space without members is deleted, with everything in it.
CREATE TRIGGER space_members_delete_empty_space AFTER DELETE ON space_members
BEGIN
    DELETE FROM spaces WHERE id = OLD.space_id
        AND NOT EXISTS (SELECT 1 FROM space_members m WHERE m.space_id = OLD.space_id);
END;
