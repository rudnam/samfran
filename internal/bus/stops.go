package bus

import (
	"cmp"
	"context"
	"database/sql"
	"encoding/json"
	"errors"
	"log/slog"
	"net/http"
	"slices"
	"strconv"
	"strings"
	"time"
	"unicode/utf8"

	"github.com/rudnam/samfran/internal/account"
	"github.com/rudnam/samfran/internal/activity"
	"github.com/rudnam/samfran/internal/db"
	"github.com/rudnam/samfran/internal/httpx"
)

// SavedStop is one of a person's stops.
type SavedStop struct {
	ID          int64   `json:"id"`
	Name        string  `json:"name"`
	Lat         float64 `json:"lat"`
	Lng         float64 `json:"lng"`
	AlertMeters int     `json:"alert_meters"`
	// Kind is "bus" for a bus stop or "train" for a station (Kinds): how
	// the apps word it and how far before it they offer to buzz.
	Kind string `json:"kind"`
	// Buzz is how the phone buzzes at this stop: one of Buzzes.
	Buzz string `json:"buzz"`
	// Shifts are the kinds of shift this is the stop for (ShiftKinds); each
	// kind is on at most one of a person's stops.
	Shifts []string `json:"shifts"`
	// Ask is whether the Android app asks "Start bus alarm?" when a shift
	// whose stop this is ends. Off until switched on.
	Ask bool `json:"ask"`
}

// Stops are a person's stops, oldest first, and how their phone buzzes.
type Stops struct {
	Stops []SavedStop `json:"stops"`
	// LastID is the stop used last (or the only one): the one to go to when
	// no shift says which. 0 when there are none.
	LastID int64 `json:"last_id"`
	// Buzz is how older apps buzz, at every stop; newer ones use each
	// stop's. Setting it (PUT /api/bus/buzz, as older apps do) sets every
	// stop's too.
	Buzz string `json:"buzz"`
}

// Kinds are the kinds of stop: a bus stop, or a train station.
var Kinds = []string{"bus", "train"}

// ShiftKinds are the kinds of working shift a stop can be for, as
// internal/shift labels them by when they start.
var ShiftKinds = []string{"Early", "Middle", "Late", "Night"}

// MaxStops is how many stops a person can keep.
const MaxStops = 10

// maxName is how long a stop's name can be, in characters.
const maxName = 80

var (
	errLongName = httpx.Errorf(http.StatusBadRequest, "a stop's name must be at most %d characters", maxName)
	errBuzz     = httpx.Errorf(http.StatusBadRequest, "buzz must be gentle, strong or strongest")
	errNoStop   = httpx.Errorf(http.StatusNotFound, "no such stop")
)

func (s Stops) legacy() Stop {
	st := Stop{AlertMeters: 800, Buzz: s.Buzz}
	for _, x := range s.Stops {
		if x.ID == s.LastID {
			st = Stop{Set: true, Name: x.Name, Lat: x.Lat, Lng: x.Lng, AlertMeters: x.AlertMeters, Buzz: s.Buzz}
		}
	}
	return st
}

type querier interface {
	QueryContext(ctx context.Context, query string, args ...any) (*sql.Rows, error)
	QueryRowContext(ctx context.Context, query string, args ...any) *sql.Row
}

func (h *Handler) load(ctx context.Context, q querier, user int64) (Stops, error) {
	all := Stops{Stops: []SavedStop{}, Buzz: defaultBuzz}
	if err := q.QueryRowContext(ctx, `SELECT buzz FROM bus_stops WHERE user_id = $1`, user).Scan(&all.Buzz); err != nil && !errors.Is(err, sql.ErrNoRows) {
		return all, err
	}
	// The one used last comes first here, then they're put in the order they were added.
	rows, err := q.QueryContext(ctx, `SELECT id, name, lat, lng, alert_meters, kind, buzz, shifts, ask FROM bus_saved_stops
		WHERE user_id = $1 ORDER BY used_at DESC, id DESC`, user)
	if err != nil {
		return all, err
	}
	defer rows.Close()
	for rows.Next() {
		var x SavedStop
		var shifts string
		if err := rows.Scan(&x.ID, &x.Name, &x.Lat, &x.Lng, &x.AlertMeters, &x.Kind, &x.Buzz, &shifts, &x.Ask); err != nil {
			return all, err
		}
		if err := json.Unmarshal([]byte(shifts), &x.Shifts); err != nil {
			return all, err
		}
		if all.LastID == 0 {
			all.LastID = x.ID
		}
		x.Shifts = inOrder(x.Shifts)
		all.Stops = append(all.Stops, x)
	}
	if err := rows.Err(); err != nil {
		return all, err
	}
	slices.SortFunc(all.Stops, func(a, b SavedStop) int { return cmp.Compare(a.ID, b.ID) })
	return all, nil
}

// inOrder puts kinds of shift in the order of the day, never nil.
func inOrder(kinds []string) []string {
	out := []string{}
	for _, k := range ShiftKinds {
		if slices.Contains(kinds, k) {
			out = append(out, k)
		}
	}
	return out
}

// settings are how the phone alarms, at every stop, as older apps set
// it: left out (nil), it stays as it was.
type settings struct {
	Buzz *string `json:"buzz"`
}

// change runs f in a transaction with the person's stops as they were, then
// sets the settings given, and copies the stop used last into bus_stops
// (for older apps, and for the previous release while this one rolls out).
func (h *Handler) change(ctx context.Context, user int64, f func(*sql.Tx, Stops) error, set settings) (Stops, error) {
	tx, err := h.db.BeginTx(ctx, nil)
	if err != nil {
		return Stops{}, err
	}
	defer tx.Rollback()
	// One change at a time: the transaction holds the database's write lock
	// from its start (internal/db).
	before, err := h.load(ctx, tx, user)
	if err != nil {
		return Stops{}, err
	}
	if err := f(tx, before); err != nil {
		return Stops{}, err
	}
	if set.Buzz != nil {
		// Older apps buzz one way everywhere: so does every stop.
		if _, err := tx.ExecContext(ctx, `UPDATE bus_saved_stops SET buzz = $2 WHERE user_id = $1`, user, *set.Buzz); err != nil {
			return Stops{}, err
		}
	}
	after, err := h.load(ctx, tx, user)
	if err != nil {
		return Stops{}, err
	}
	if set.Buzz != nil {
		after.Buzz = *set.Buzz
	}
	if last := after.legacy(); last.Set {
		if _, err := tx.ExecContext(ctx, `
			INSERT INTO bus_stops (user_id, name, lat, lng, alert_meters, buzz) VALUES ($1, $2, $3, $4, $5, $6)
			ON CONFLICT (user_id) DO UPDATE SET name = $2, lat = $3, lng = $4, alert_meters = $5, buzz = $6, updated_at = $7`,
			user, last.Name, last.Lat, last.Lng, last.AlertMeters, after.Buzz, db.Now()); err != nil {
			return Stops{}, err
		}
	} else if set.Buzz != nil {
		// No stop to keep it with yet.
		return Stops{}, httpx.Errorf(http.StatusBadRequest, "choose a stop first")
	}
	return after, tx.Commit()
}

// stopInput is a stop as the apps send it.
type stopInput struct {
	Name        string   `json:"name"`
	Lat         *float64 `json:"lat"`
	Lng         *float64 `json:"lng"`
	AlertMeters int      `json:"alert_meters"`
}

// check tidies the name and fills in the distance, or says what's wrong.
func (in *stopInput) check() error {
	in.Name = strings.TrimSpace(in.Name)
	switch {
	case in.Lat == nil || in.Lng == nil || *in.Lat < -90 || *in.Lat > 90 || *in.Lng < -180 || *in.Lng > 180:
		return httpx.Errorf(http.StatusBadRequest, "choose where the stop is")
	case utf8.RuneCountInString(in.Name) > maxName:
		return errLongName
	case in.AlertMeters == 0:
		in.AlertMeters = 800
	case in.AlertMeters < 200 || in.AlertMeters > 5000:
		return httpx.Errorf(http.StatusBadRequest, "ring between 200 m and 5 km before the stop")
	}
	return nil
}

// savedInput is a stop with the kinds of shift it's for.
type savedInput struct {
	stopInput
	// Left out, a changed stop keeps the ones it had (a new one has none).
	Shifts *[]string `json:"shifts"`
	// Left out, a changed stop keeps it as it was (a new one doesn't ask).
	Ask *bool `json:"ask"`
	// Left out (as older apps do), a changed stop keeps its own (a new one is "bus").
	Kind *string `json:"kind"`
	// Left out, a changed stop keeps its own (a new one is "strong").
	Buzz *string `json:"buzz"`
}

func (h *Handler) readSaved(w http.ResponseWriter, r *http.Request) (savedInput, error) {
	var in savedInput
	if err := httpx.ReadJSON(w, r, httpx.MaxBody, &in); err != nil {
		return in, err
	}
	if err := in.check(); err != nil {
		return in, err
	}
	if in.Kind != nil && !slices.Contains(Kinds, *in.Kind) {
		return in, httpx.Errorf(http.StatusBadRequest, "kind must be bus or train")
	}
	if in.Buzz != nil && !slices.Contains(Buzzes, *in.Buzz) {
		return in, errBuzz
	}
	if in.Shifts != nil {
		for _, k := range *in.Shifts {
			if !slices.Contains(ShiftKinds, k) {
				return in, httpx.Errorf(http.StatusBadRequest, "a stop can be for Early, Middle, Late or Night shifts")
			}
		}
		kinds := inOrder(*in.Shifts)
		in.Shifts = &kinds
	}
	return in, nil
}

// takeShifts takes the kinds of shift from the person's other stops: each is on one stop at most.
func takeShifts(ctx context.Context, tx *sql.Tx, user, id int64, kinds *[]string) error {
	if kinds == nil || len(*kinds) == 0 {
		return nil
	}
	// A person has a few stops: they're read and changed here, not in SQL.
	rows, err := tx.QueryContext(ctx, `SELECT id, shifts FROM bus_saved_stops WHERE user_id = $1 AND id <> $2`, user, id)
	if err != nil {
		return err
	}
	changed := map[int64][]string{}
	for rows.Next() {
		var other int64
		var raw string
		var shifts []string
		if err := rows.Scan(&other, &raw); err != nil {
			rows.Close()
			return err
		}
		if err := json.Unmarshal([]byte(raw), &shifts); err != nil {
			rows.Close()
			return err
		}
		kept := slices.DeleteFunc(slices.Clone(shifts), func(k string) bool { return slices.Contains(*kinds, k) })
		if len(kept) != len(shifts) {
			changed[other] = kept
		}
	}
	rows.Close()
	if err := rows.Err(); err != nil {
		return err
	}
	for other, kept := range changed {
		if _, err := tx.ExecContext(ctx, `UPDATE bus_saved_stops SET shifts = $2 WHERE id = $1`, other, jsonList(kept)); err != nil {
			return err
		}
	}
	return nil
}

// jsonList is a list as a JSON array, [] for none.
func jsonList(l []string) string {
	if l == nil {
		l = []string{}
	}
	b, _ := json.Marshal(l)
	return string(b)
}

func (h *Handler) listStops(w http.ResponseWriter, r *http.Request) error {
	all, err := h.load(r.Context(), h.db, account.UserFrom(r).ID)
	if err != nil {
		return err
	}
	httpx.WriteJSON(w, http.StatusOK, all)
	return nil
}

func (h *Handler) addStop(w http.ResponseWriter, r *http.Request) error {
	in, err := h.readSaved(w, r)
	if err != nil {
		return err
	}
	user := account.UserFrom(r).ID
	kinds := []string{}
	if in.Shifts != nil {
		kinds = *in.Shifts
	}
	all, err := h.change(r.Context(), user, func(tx *sql.Tx, before Stops) error {
		if len(before.Stops) >= MaxStops {
			return httpx.Errorf(http.StatusBadRequest, "you can keep up to %d stops", MaxStops)
		}
		// A new stop isn't the one used last, unless it's the first: the
		// others start at Go's zero time, before any use.
		var usedAt time.Time
		if len(before.Stops) == 0 {
			usedAt = db.Now()
		}
		var id int64
		if err := tx.QueryRowContext(r.Context(), `
			INSERT INTO bus_saved_stops (user_id, name, lat, lng, alert_meters, shifts, used_at, ask, kind, buzz)
			VALUES ($1, $2, $3, $4, $5, $6, $7, COALESCE($8, FALSE), COALESCE($9, 'bus'), COALESCE($10, 'strong')) RETURNING id`,
			user, in.Name, *in.Lat, *in.Lng, in.AlertMeters, jsonList(kinds), usedAt, in.Ask, in.Kind, in.Buzz).Scan(&id); err != nil {
			return err
		}
		return takeShifts(r.Context(), tx, user, id, &kinds)
	}, settings{})
	if err != nil {
		return err
	}
	httpx.WriteJSON(w, http.StatusCreated, all)
	return nil
}

func pathID(r *http.Request) (int64, error) {
	id, err := strconv.ParseInt(r.PathValue("id"), 10, 64)
	if err != nil || id <= 0 {
		return 0, errNoStop
	}
	return id, nil
}

// changeOne runs f on one of the person's stops: another person's is a 404.
func (h *Handler) changeOne(w http.ResponseWriter, r *http.Request, f func(tx *sql.Tx, user, id int64) error) error {
	id, err := pathID(r)
	if err != nil {
		return err
	}
	user := account.UserFrom(r).ID
	all, err := h.change(r.Context(), user, func(tx *sql.Tx, before Stops) error {
		if !slices.ContainsFunc(before.Stops, func(x SavedStop) bool { return x.ID == id }) {
			return errNoStop
		}
		return f(tx, user, id)
	}, settings{})
	if err != nil {
		return err
	}
	httpx.WriteJSON(w, http.StatusOK, all)
	return nil
}

func (h *Handler) changeStop(w http.ResponseWriter, r *http.Request) error {
	in, err := h.readSaved(w, r)
	if err != nil {
		return err
	}
	return h.changeOne(w, r, func(tx *sql.Tx, user, id int64) error {
		if _, err := tx.ExecContext(r.Context(), `UPDATE bus_saved_stops SET name = $3, lat = $4, lng = $5, alert_meters = $6,
			shifts = COALESCE($7, shifts), ask = COALESCE($8, ask), kind = COALESCE($9, kind), buzz = COALESCE($10, buzz)
			WHERE user_id = $1 AND id = $2`,
			user, id, in.Name, *in.Lat, *in.Lng, in.AlertMeters, nullArray(in.Shifts), in.Ask, in.Kind, in.Buzz); err != nil {
			return err
		}
		return takeShifts(r.Context(), tx, user, id, in.Shifts)
	})
}

func nullArray(kinds *[]string) any {
	if kinds == nil {
		return nil
	}
	return jsonList(*kinds)
}

func (h *Handler) deleteStop(w http.ResponseWriter, r *http.Request) error {
	return h.changeOne(w, r, func(tx *sql.Tx, user, id int64) error {
		_, err := tx.ExecContext(r.Context(), `DELETE FROM bus_saved_stops WHERE user_id = $1 AND id = $2`, user, id)
		return err
	})
}

// useStop says a trip to the stop has started: it's the one used last, and
// the history says so ("bus_started", with the stop's name).
func (h *Handler) useStop(w http.ResponseWriter, r *http.Request) error {
	var name string
	err := h.changeOne(w, r, func(tx *sql.Tx, user, id int64) error {
		if err := tx.QueryRowContext(r.Context(), `UPDATE bus_saved_stops SET used_at = $3 WHERE user_id = $1 AND id = $2 RETURNING name`, user, id, db.Now()).Scan(&name); err != nil {
			return err
		}
		return nil
	})
	if err == nil {
		h.logStarted(r, name)
	}
	return err
}

// rideDone says a ride to the stop has ended: {arrived} is true when the
// phone got within the stop's alert distance and buzzed, false when the
// ride was stopped before that (or ran out of time). The history says so
// ("bus_ended", with the stop's name and arrived), so the other person is
// told, as when it started.
func (h *Handler) rideDone(w http.ResponseWriter, r *http.Request) error {
	var in struct {
		Arrived bool `json:"arrived"`
	}
	if err := httpx.ReadJSON(w, r, httpx.MaxBody, &in); err != nil {
		return err
	}
	var name string
	err := h.changeOne(w, r, func(tx *sql.Tx, user, id int64) error {
		return tx.QueryRowContext(r.Context(), `SELECT name FROM bus_saved_stops WHERE user_id = $1 AND id = $2`, user, id).Scan(&name)
	})
	if err == nil {
		h.logRide(r, activity.BusEnded, map[string]any{"name": name, "arrived": in.Arrived})
	}
	return err
}

// onceStarted says a ride to a stop that isn't saved has started: {name}.
// Only the name is told, and only the history keeps it ("bus_started"); the
// person's stops, and which was used last, stay as they were.
func (h *Handler) onceStarted(w http.ResponseWriter, r *http.Request) error {
	in, err := readOnce(w, r)
	if err != nil {
		return err
	}
	h.logStarted(r, in.Name)
	w.WriteHeader(http.StatusNoContent)
	return nil
}

// onceDone says a ride to a stop that isn't saved has ended: {name,
// arrived}, as rideDone does for a saved one.
func (h *Handler) onceDone(w http.ResponseWriter, r *http.Request) error {
	in, err := readOnce(w, r)
	if err != nil {
		return err
	}
	h.logRide(r, activity.BusEnded, map[string]any{"name": in.Name, "arrived": in.Arrived})
	w.WriteHeader(http.StatusNoContent)
	return nil
}

type onceInput struct {
	Name    string `json:"name"`
	Arrived bool   `json:"arrived"`
}

func readOnce(w http.ResponseWriter, r *http.Request) (onceInput, error) {
	var in onceInput
	if err := httpx.ReadJSON(w, r, httpx.MaxBody, &in); err != nil {
		return in, err
	}
	in.Name = strings.TrimSpace(in.Name)
	if utf8.RuneCountInString(in.Name) > maxName {
		return in, errLongName
	}
	return in, nil
}

func (h *Handler) logStarted(r *http.Request, stop string) {
	h.logRide(r, activity.BusStarted, map[string]any{"name": stop})
}

// logRide records a ride starting or ending in the history. It never fails
// the request: the ride itself has already started or ended on the phone.
func (h *Handler) logRide(r *http.Request, kind string, details map[string]any) {
	if h.Log == nil || h.SpaceOf == nil {
		return
	}
	user := account.UserFrom(r).ID
	spaceID, err := h.SpaceOf(r.Context(), user)
	if err != nil {
		slog.WarnContext(r.Context(), kind+": find space", "err", err)
		return
	}
	h.Log(r.Context(), spaceID, user, "app", kind, details)
}

// setBuzz is how older apps set how the phone buzzes: {buzz}, at every stop.
func (h *Handler) setBuzz(w http.ResponseWriter, r *http.Request) error {
	var in settings
	if err := httpx.ReadJSON(w, r, httpx.MaxBody, &in); err != nil {
		return err
	}
	if in.Buzz == nil || !slices.Contains(Buzzes, *in.Buzz) {
		return errBuzz
	}
	all, err := h.change(r.Context(), account.UserFrom(r).ID, func(*sql.Tx, Stops) error { return nil }, in)
	if err != nil {
		return err
	}
	httpx.WriteJSON(w, http.StatusOK, all)
	return nil
}
