-- The song that plays under a year's recap (internal/place/wrapped.go):
-- one per space and year, uploaded by one of the two and kept here, not in
-- the app, so it reaches only their own phones. Kept in 1 MB parts, as
-- photos are, so the server never holds a whole song in memory.
CREATE TABLE wrapped_music (
    space_id     BIGINT NOT NULL REFERENCES spaces (id) ON DELETE CASCADE,
    year         INT NOT NULL,
    content_type TEXT NOT NULL,
    size         BIGINT NOT NULL DEFAULT 0,
    -- Where in the song the recap starts it.
    start_ms     INT NOT NULL DEFAULT 0 CHECK (start_ms >= 0),
    added_by     BIGINT REFERENCES users (id) ON DELETE SET NULL,
    updated_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (space_id, year)
);

CREATE TABLE wrapped_music_parts (
    space_id BIGINT NOT NULL,
    year     INT NOT NULL,
    seq      INT NOT NULL,
    data     BYTEA NOT NULL,
    PRIMARY KEY (space_id, year, seq),
    FOREIGN KEY (space_id, year) REFERENCES wrapped_music (space_id, year) ON DELETE CASCADE
);
ALTER TABLE wrapped_music_parts ALTER COLUMN data SET STORAGE EXTERNAL;
