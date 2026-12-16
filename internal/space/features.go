package space

// Features: what a space uses besides Places, which is always on. They're
// picked once, right after the space is made (SetUp is false until then), and
// changed later from the Us tab. Turning one off hides it in the apps and
// deletes nothing.

import (
	"context"
	"database/sql"
	"errors"
	"net/http"

	"github.com/rudnam/samfran/internal/account"
	"github.com/rudnam/samfran/internal/db"
	"github.com/rudnam/samfran/internal/httpx"
)

// Features are the parts of the app a space has turned on.
type Features struct {
	Shifts bool `json:"shifts"`
	Ride   bool `json:"ride"`
	Locks  bool `json:"locks"`
}

// All is every feature on: spaces from before features, and demos.
var All = Features{Shifts: true, Ride: true, Locks: true}

var errLocked = errors.New("apps are locked")

// Features returns the space's features, and whether they've been picked.
func (s *Store) Features(ctx context.Context, spaceID int64) (Features, bool, error) {
	var f Features
	var setUp bool
	err := s.db.QueryRowContext(ctx, `SELECT shifts, ride, locks, set_up FROM spaces WHERE id = $1`, spaceID).
		Scan(&f.Shifts, &f.Ride, &f.Locks, &setUp)
	if errors.Is(err, sql.ErrNoRows) {
		err = db.ErrNotFound
	}
	return f, setUp, err
}

// SetFeatures saves the space's features and marks them picked. Locked apps
// can't be turned off while either person has an app locked: that would get
// around a lock without asking.
func (s *Store) SetFeatures(ctx context.Context, spaceID int64, f Features) error {
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	if !f.Locks {
		var locked bool
		if err := tx.QueryRowContext(ctx, `SELECT EXISTS (SELECT 1 FROM app_locks WHERE space_id = $1)`, spaceID).Scan(&locked); err != nil {
			return err
		}
		if locked {
			return errLocked
		}
	}
	if _, err := tx.ExecContext(ctx, `UPDATE spaces SET shifts = $2, ride = $3, locks = $4, set_up = true WHERE id = $1`,
		spaceID, f.Shifts, f.Ride, f.Locks); err != nil {
		return err
	}
	return tx.Commit()
}

func (h *Handler) setFeatures(w http.ResponseWriter, r *http.Request) error {
	// Each one is optional: what's left out stays as it is.
	var in struct {
		Shifts *bool `json:"shifts"`
		Ride   *bool `json:"ride"`
		Locks  *bool `json:"locks"`
	}
	if err := httpx.ReadJSON(w, r, httpx.MaxBody, &in); err != nil {
		return err
	}
	sp := SpaceFrom(r)
	before, _, err := h.store.Features(r.Context(), sp)
	if err != nil {
		return err
	}
	after := before
	for _, v := range []struct {
		in  *bool
		out *bool
	}{{in.Shifts, &after.Shifts}, {in.Ride, &after.Ride}, {in.Locks, &after.Locks}} {
		if v.in != nil {
			*v.out = *v.in
		}
	}
	if err := h.store.SetFeatures(r.Context(), sp, after); errors.Is(err, errLocked) {
		return httpx.Errorf(http.StatusConflict, "unlock every app on both phones before turning off locked apps")
	} else if err != nil {
		return err
	}
	if h.Log != nil {
		details := map[string]any{}
		for name, v := range map[string][2]bool{"shifts": {before.Shifts, after.Shifts}, "ride": {before.Ride, after.Ride}, "locks": {before.Locks, after.Locks}} {
			if v[0] != v[1] {
				details[name] = v[1]
			}
		}
		if len(details) > 0 {
			h.Log(r.Context(), sp, account.UserFrom(r).ID, "app", "features", details)
		}
	}
	return h.get(w, r)
}
