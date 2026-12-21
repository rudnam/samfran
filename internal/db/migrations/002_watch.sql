-- Watch together (internal/watch): the videos the two of you have queued.
-- The session itself (what's playing, where, who's in) lives in the
-- server's memory: it's gone with the process, and the phones start it again.
CREATE TABLE watch_queue (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    space_id INTEGER NOT NULL REFERENCES spaces (id) ON DELETE CASCADE,
    video_id TEXT NOT NULL,
    title TEXT DEFAULT '' NOT NULL,
    channel TEXT DEFAULT '' NOT NULL,
    added_by INTEGER REFERENCES users (id) ON DELETE SET NULL,
    -- Order in the queue: lowest plays first.
    sort INTEGER NOT NULL,
    created_at DATETIME DEFAULT (strftime('%Y-%m-%d %H:%M:%f+00:00', 'now')) NOT NULL
);
CREATE INDEX watch_queue_space_sort_idx ON watch_queue (space_id, sort);
