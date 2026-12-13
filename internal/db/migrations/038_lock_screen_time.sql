-- Screen time for locked apps (internal/applock/usage.go): how many minutes
-- each locked app was in front on each day, as its phone counted them on
-- the phone's own calendar. The phone sends today's and yesterday's with
-- each check-in, so a day's number grows until the day is over.
CREATE TABLE lock_usage (
    user_id    BIGINT NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    space_id   BIGINT NOT NULL REFERENCES spaces (id) ON DELETE CASCADE,
    package    TEXT NOT NULL,
    day        DATE NOT NULL,
    minutes    INT NOT NULL CHECK (minutes BETWEEN 0 AND 1440),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, package, day)
);
CREATE INDEX lock_usage_space_day_idx ON lock_usage (space_id, day);
