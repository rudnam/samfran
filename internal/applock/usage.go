package applock

import (
	"context"
	"net/http"
	"time"

	"github.com/rudnam/samfran/internal/db"
	"github.com/rudnam/samfran/internal/httpx"
	"github.com/rudnam/samfran/internal/space"
)

// Screen time: each phone counts how long each of its locked apps was in
// front (covered time doesn't count: the cover is in front then) and sends
// today's and yesterday's minutes with its check-ins. Only apps that are
// locked are counted, from when they're locked; the other person sees the
// same numbers, as they see which apps are locked.
const (
	// UsageDays is how many days back the page lists: this week and last.
	UsageDays = 15
	// keepUsage is how long a day's minutes are kept.
	keepUsage = 90
)

// Usage is the minutes one locked app was in front on one of its phone's days.
type Usage struct {
	// Mine: it's the asking person's phone; otherwise the other's.
	Mine bool `json:"mine"`
	// Owner is the name of whose phone it is.
	Owner   string `json:"owner"`
	Package string `json:"package"`
	Label   string `json:"label"`
	// Day is the phone's calendar date, YYYY-MM-DD.
	Day     string `json:"day"`
	Minutes int    `json:"minutes"`
}

// usageInput is one app's day in a check-in.
type usageInput struct {
	Day     string `json:"day"`
	Package string `json:"package"`
	Minutes int    `json:"minutes"`
}

// checkUsage refuses a check-in's screen time that can't be right: a day
// far from now (a phone's calendar is at most a day off the server's), or
// more minutes than a day has.
func checkUsage(in []usageInput, now time.Time) error {
	if len(in) > 2*maxLocks {
		return httpx.Errorf(http.StatusBadRequest, "at most %d days of apps at once", 2*maxLocks)
	}
	for _, u := range in {
		d, err := time.Parse(time.DateOnly, u.Day)
		if err != nil {
			return httpx.Errorf(http.StatusBadRequest, "a day is YYYY-MM-DD")
		}
		if d.Before(now.AddDate(0, 0, -3)) || d.After(now.AddDate(0, 0, 2)) {
			return httpx.Errorf(http.StatusBadRequest, "a day must be within the last two days")
		}
		if u.Minutes < 0 || u.Minutes > 24*60 {
			return httpx.Errorf(http.StatusBadRequest, "minutes must be 0 to 1440")
		}
	}
	return nil
}

// saveUsage keeps a check-in's minutes for the apps this person has locked
// (any other is left out), and forgets days older than keepUsage.
func (s *Store) saveUsage(ctx context.Context, spaceID, userID int64, in []usageInput) error {
	for _, u := range in {
		if _, err := s.db.ExecContext(ctx, `
			INSERT INTO lock_usage (user_id, space_id, package, day, minutes)
			SELECT $1, $2, $3, $4, $5 WHERE EXISTS (SELECT 1 FROM app_locks WHERE user_id = $1 AND package = $3)
			ON CONFLICT (user_id, package, day) DO UPDATE SET space_id = $2, minutes = $5, updated_at = $6`,
			userID, spaceID, u.Package, u.Day, u.Minutes, db.Now()); err != nil {
			return err
		}
	}
	_, err := s.db.ExecContext(ctx, `DELETE FROM lock_usage WHERE user_id = $1 AND day < $2`, userID, db.Day(db.Now().AddDate(0, 0, -keepUsage)))
	return err
}

// Usage is the space's screen time since a day (YYYY-MM-DD), for the apps
// locked now, by day and then each person's apps by name. Apps with less
// than a minute are left out.
func (s *Store) Usage(ctx context.Context, spaceID, me int64, since string) ([]Usage, error) {
	rows, err := s.db.QueryContext(ctx, `
		SELECT g.user_id, coalesce(m.display_name, ''), u.email, g.package, l.label, g.day, g.minutes
		FROM lock_usage g
		JOIN app_locks l ON l.user_id = g.user_id AND l.package = g.package AND l.space_id = g.space_id
		JOIN users u ON u.id = g.user_id LEFT JOIN space_members m ON m.user_id = g.user_id
		WHERE g.space_id = $1 AND g.day >= $3 AND g.minutes > 0
		ORDER BY g.day, g.user_id <> $2, lower(l.label)`, spaceID, me, since)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := []Usage{}
	for rows.Next() {
		var u Usage
		var who int64
		var name, email string
		if err := rows.Scan(&who, &name, &email, &u.Package, &u.Label, &u.Day, &u.Minutes); err != nil {
			return nil, err
		}
		u.Mine = who == me
		u.Owner = space.DisplayName(name, email)
		out = append(out, u)
	}
	return out, rows.Err()
}
