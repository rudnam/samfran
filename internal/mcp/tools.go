package mcp

import (
	"encoding/json"
	"errors"
	"fmt"
	"net/http"
	"slices"
	"strconv"
	"strings"
	"time"

	"github.com/rudnam/samfran/internal/applock"
	"github.com/rudnam/samfran/internal/db"
	"github.com/rudnam/samfran/internal/httpx"
	"github.com/rudnam/samfran/internal/place"
	"github.com/rudnam/samfran/internal/shift"
)

// call is one tool call by a signed-in user, in their space.
type call struct {
	r       *http.Request
	h       *Handler
	userID  int64
	spaceID int64
}

// space finds the user's space the first time a tool needs it.
func (c *call) space() (int64, error) {
	if c.spaceID == 0 {
		id, err := c.h.spaces.Of(c.r.Context(), c.userID)
		if err != nil {
			return 0, err
		}
		c.spaceID = id
	}
	return c.spaceID, nil
}

// shiftSpace is space for the shift tools: an error the model passes on
// while the space has Shifts turned off.
func (c *call) shiftSpace() (int64, error) {
	sp, err := c.space()
	if err != nil {
		return 0, err
	}
	f, _, err := c.h.spaces.Features(c.r.Context(), sp)
	if err != nil {
		return 0, err
	}
	if !f.Shifts {
		return 0, toolErrorf("Shifts are turned off in SamFran. Either of you can turn them on in the app: Us › Features.")
	}
	return sp, nil
}

// log records a change made through Claude.
func (c *call) log(kind string, details map[string]any) {
	if c.h.Log != nil && c.spaceID != 0 {
		c.h.Log(c.r.Context(), c.spaceID, c.userID, "claude", kind, details)
	}
}

// toolError is a problem the model should see and can fix, e.g. a bad
// argument; other errors are logged and reported as internal.
type toolError struct{ msg string }

func (e *toolError) Error() string { return e.msg }

func toolErrorf(format string, args ...any) error { return &toolError{fmt.Sprintf(format, args...)} }

// asToolError turns the features' expected errors (bad input, not found)
// into tool errors the model can act on.
func asToolError(err error, what string) error {
	var he *httpx.Error
	var inv *shift.InvalidError
	switch {
	case errors.Is(err, db.ErrNotFound):
		return toolErrorf("no such %s", what)
	case errors.As(err, &he):
		return toolErrorf("%s", he.Message)
	case errors.As(err, &inv):
		return toolErrorf("%s", inv.Msg)
	}
	return err
}

var errBadID = errors.New("bad id")

func parseID(s string) (int64, error) {
	id, err := strconv.ParseInt(s, 10, 64)
	if err != nil || id <= 0 {
		return 0, errBadID
	}
	return id, nil
}

type tool struct {
	Name        string         `json:"name"`
	Title       string         `json:"title"`
	Description string         `json:"description"`
	InputSchema map[string]any `json:"inputSchema"`
	Annotations map[string]any `json:"annotations"`
	run         func(c *call, args json.RawMessage) (any, error)
}

// decode reads a tool's arguments into dst.
func decode(args json.RawMessage, dst any) error {
	if err := json.Unmarshal(args, dst); err != nil {
		return toolErrorf("bad arguments: %v", err)
	}
	return nil
}

func object(props map[string]any, required ...string) map[string]any {
	s := map[string]any{"type": "object", "properties": props, "additionalProperties": false}
	if len(required) > 0 {
		s["required"] = required
	}
	return s
}

var (
	readOnly = map[string]any{"readOnlyHint": true, "openWorldHint": false}
	adds     = map[string]any{"readOnlyHint": false, "destructiveHint": false, "idempotentHint": false, "openWorldHint": false}
	replaces = map[string]any{"readOnlyHint": false, "destructiveHint": true, "idempotentHint": true, "openWorldHint": false}
	str      = func(desc string) map[string]any { return map[string]any{"type": "string", "description": desc} }
	monthArg = str("A month, YYYY-MM (e.g. 2026-11).")
	dateArg  = str("A date, YYYY-MM-DD.")
	idArg    = map[string]any{"type": "integer", "description": "The place's id, from list_places."}
)

// categoryArg is a place's category, one of place.Categories.
func categoryArg(desc string) map[string]any {
	return map[string]any{"type": "string", "enum": place.Categories, "description": desc}
}

var toolList = []*tool{
	{
		Name:  "get_shift_settings",
		Title: "Shift settings",
		Description: "Whose shifts SamFran keeps (person_name), their name as printed on the shift sheet (name_on_sheet: read only that row), " +
			"the hours on site for each letter of a shift code (lengths: 13F starts at 13:00 and lasts lengths.F hours), and the time zone. " +
			"Codes: a start hour and a letter for a working day (7F, 13F, 22F; a night shift ends the next morning); 普 and 法 are days off; 有休 is paid leave; トレ and 研修 are training.",
		InputSchema: object(map[string]any{}),
		Annotations: readOnly,
		run: func(c *call, _ json.RawMessage) (any, error) {
			sp, err := c.shiftSpace()
			if err != nil {
				return nil, err
			}
			st, _, err := c.h.shifts.Settings(c.r.Context(), sp)
			if err != nil {
				return nil, err
			}
			st.FeedPath = "" // the calendar's secret stays in the app
			return st, nil
		},
	},
	{
		Name:  "set_shift_lengths",
		Title: "Set shift lengths",
		Description: "Changes how many hours on site (break included) a shift letter means, e.g. {\"F\": 9} when 13F ends at 22:00. " +
			"Only the letters given change. Every saved day's times follow at once.",
		InputSchema: object(map[string]any{
			"lengths": map[string]any{"type": "object", "description": "Letter to hours, e.g. {\"F\": 9}.",
				"additionalProperties": map[string]any{"type": "number", "exclusiveMinimum": 0, "maximum": 24}},
		}, "lengths"),
		Annotations: map[string]any{"readOnlyHint": false, "destructiveHint": false, "idempotentHint": true, "openWorldHint": false},
		run: func(c *call, args json.RawMessage) (any, error) {
			var in struct{ Lengths map[string]float64 }
			if err := decode(args, &in); err != nil {
				return nil, err
			}
			sp, err := c.shiftSpace()
			if err != nil {
				return nil, err
			}
			before, _, err := c.h.shifts.Settings(c.r.Context(), sp)
			if err != nil {
				return nil, err
			}
			st, err := c.h.shifts.SetLengths(c.r.Context(), sp, in.Lengths)
			if err != nil {
				return nil, asToolError(err, "settings")
			}
			if d := shift.SettingsChanges(before, st); len(d) > 0 {
				c.log("shift_settings", d)
				if c.h.Notify != nil && (d["lengths"] != nil || d["time_zone"] != nil || d["meal_reminders"] != nil) {
					c.h.Notify(c.r.Context(), sp)
				}
			}
			st.FeedPath = ""
			return st, nil
		},
	},
	{
		Name:        "get_shifts",
		Title:       "Shifts for a month",
		Description: "The saved shifts for a month: each day's code as on the sheet, its kind and label, and start and end times (RFC 3339) for working days.",
		InputSchema: object(map[string]any{"month": monthArg}),
		Annotations: readOnly,
		run: func(c *call, args json.RawMessage) (any, error) {
			var in struct{ Month string }
			if err := decode(args, &in); err != nil {
				return nil, err
			}
			sp, err := c.shiftSpace()
			if err != nil {
				return nil, err
			}
			view, err := c.h.shifts.Month(c.r.Context(), sp, in.Month, time.Now())
			if err != nil {
				return nil, asToolError(err, "month")
			}
			view.Settings.FeedPath = ""
			return withoutPeople(view), nil
		},
	},
	{
		Name:  "save_month_shifts",
		Title: "Save a month of shifts",
		Description: "Replaces a whole month of shifts with the days given: days left out, or with an empty code, are cleared. " +
			"Only call this after showing the user the full month you read (day, weekday, code, times) and getting their OK. " +
			"Give every day that has a code, copied exactly as printed (e.g. 13F, 22F, 普, 法, 有休). Returns the month as saved, with times worked out.",
		InputSchema: object(map[string]any{
			"month": monthArg,
			"days": map[string]any{
				"type": "array",
				"items": object(map[string]any{
					"date": dateArg,
					"code": str("The code as on the sheet."),
				}, "date", "code"),
			},
		}, "month", "days"),
		Annotations: replaces,
		run: func(c *call, args json.RawMessage) (any, error) {
			var in struct {
				Month string
				Days  []shift.DayCode
			}
			if err := decode(args, &in); err != nil {
				return nil, err
			}
			sp, err := c.shiftSpace()
			if err != nil {
				return nil, err
			}
			view, err := c.h.shifts.SaveMonth(c.r.Context(), sp, in.Month, in.Days, nil)
			if err != nil {
				return nil, asToolError(err, "month")
			}
			c.log("shifts_saved", map[string]any{"month": view.Month, "days": len(view.Days)})
			if c.h.Notify != nil {
				c.h.Notify(c.r.Context(), sp)
			}
			view.Settings.FeedPath = ""
			return withoutPeople(view), nil
		},
	},
	{
		Name:        "list_places",
		Title:       "Places",
		Description: "The places in SamFran (restaurants, parks, shrines, onsen…): ones you've been to (visit_count > 0; last_visit is the date the apps show) and ones you want to go to (no visits), with each person's rating and the place's category.",
		InputSchema: object(map[string]any{
			"list":     map[string]any{"type": "string", "enum": []string{"all", "been", "want"}, "description": "Which list; all by default."},
			"category": categoryArg("Only places in this category; all by default."),
		}),
		Annotations: readOnly,
		run: func(c *call, args json.RawMessage) (any, error) {
			var in struct{ List, Category string }
			if err := decode(args, &in); err != nil {
				return nil, err
			}
			sp, err := c.space()
			if err != nil {
				return nil, err
			}
			list, err := c.h.places.List(c.r.Context(), sp, c.userID)
			if err != nil {
				return nil, err
			}
			out := []place.Place{}
			for _, r := range list {
				if in.List == "been" && r.VisitCount == 0 || in.List == "want" && r.VisitCount > 0 || in.Category != "" && r.Category != in.Category {
					continue
				}
				out = append(out, r)
			}
			return map[string]any{"places": out}, nil
		},
	},
	{
		Name:  "add_place",
		Title: "Add a place",
		Description: "Adds a place to go: a restaurant, park, shrine, onsen… With visited_on it's a place you've been (that visit is logged); without, it goes on the want-to-go list. " +
			"Check list_places first so a place isn't added twice.",
		InputSchema: object(map[string]any{
			"name":       str("The place's name."),
			"area":       str("Where it is, e.g. a neighbourhood or station."),
			"cuisine":    str("The kind of place, e.g. Ramen, Park, Shrine."),
			"category":   categoryArg("Why you'd go: eat (restaurants, cafés, bars), nature (parks, beaches, hikes), culture (shrines, temples, castles, museums), fun (theme parks, aquariums, zoos, sports, shows), relax (onsen, saunas, spas), shopping, or other. eat by default."),
			"map_url":    str("A Google Maps link (https://…), if there is one."),
			"notes":      str("Anything worth remembering: what to order, when to book."),
			"visited_on": dateArg,
		}, "name"),
		Annotations: adds,
		run: func(c *call, args json.RawMessage) (any, error) {
			var in struct {
				place.Fields
				VisitedOn string `json:"visited_on"`
			}
			if err := decode(args, &in); err != nil {
				return nil, err
			}
			f, err := place.Clean(in.Fields)
			if err != nil {
				return nil, asToolError(err, "place")
			}
			on := ""
			if in.VisitedOn != "" {
				if on, _, err = place.CheckVisit(in.VisitedOn, "", time.Now()); err != nil {
					return nil, asToolError(err, "visit")
				}
			}
			sp, err := c.space()
			if err != nil {
				return nil, err
			}
			ctx := c.r.Context()
			id, err := c.h.places.Create(ctx, sp, c.userID, f)
			if err != nil {
				return nil, err
			}
			if on != "" {
				if err := c.h.places.AddVisit(ctx, sp, c.userID, id, on, ""); err != nil {
					return nil, err
				}
			}
			c.log("place_added", map[string]any{"name": f.Name, "been": on != ""})
			return c.h.places.Get(ctx, sp, c.userID, id)
		},
	},
	{
		Name:  "log_visit",
		Title: "Log a visit",
		Description: "Records that you went to a place on a date: a visit, with an optional note. A want-to-go place moves to the been-there list; " +
			"going again adds another visit (the apps list each, with its photos). Logging the same date again changes nothing.",
		InputSchema: object(map[string]any{"place_id": idArg, "visited_on": dateArg, "note": str("Optional: what you had, how it was.")}, "place_id", "visited_on"),
		Annotations: adds,
		run: func(c *call, args json.RawMessage) (any, error) {
			var in struct {
				PlaceID   int64  `json:"place_id"`
				VisitedOn string `json:"visited_on"`
				Note      string
			}
			if err := decode(args, &in); err != nil {
				return nil, err
			}
			on, note, err := place.CheckVisit(in.VisitedOn, in.Note, time.Now())
			if err != nil {
				return nil, asToolError(err, "visit")
			}
			sp, err := c.space()
			if err != nil {
				return nil, err
			}
			ctx := c.r.Context()
			cur, err := c.h.places.Get(ctx, sp, c.userID, in.PlaceID)
			if err != nil {
				return nil, asToolError(err, "place")
			}
			// The same day again (Claude asked twice): its note, if new, joins that visit's.
			if i := slices.IndexFunc(cur.Visits, func(v place.Visit) bool { return v.VisitedOn == on }); i >= 0 {
				v := cur.Visits[i]
				if note != "" && !strings.Contains(v.Note, note) {
					joined := strings.TrimSpace(v.Note + "\n" + note)
					if _, joined, err = place.CheckVisit(on, joined, time.Now()); err == nil {
						if err := c.h.places.UpdateVisit(ctx, sp, c.userID, in.PlaceID, v.ID, on, joined); err != nil {
							return nil, asToolError(err, "place")
						}
					}
				}
			} else {
				if err := c.h.places.AddVisit(ctx, sp, c.userID, in.PlaceID, on, note); err != nil {
					return nil, asToolError(err, "place")
				}
				c.log("visit_logged", map[string]any{"name": cur.Name, "date": on})
			}
			return c.h.places.Get(ctx, sp, c.userID, in.PlaceID)
		},
	},
	{
		Name:  "get_screen_time",
		Title: "Screen time in locked apps",
		Description: "How long each person spent in the apps they've locked on their phone, per day: each day's total and each app's minutes, most first. " +
			"Days are each phone's own calendar dates; today's numbers grow until the day ends (phones send them every 15 minutes). " +
			"Only locked apps are counted, from when they were locked; a day that's missing had less than a minute in them, or the phone didn't report.",
		InputSchema: object(map[string]any{
			"days": map[string]any{"type": "integer", "minimum": 1, "maximum": 60, "description": "How many days back, today included; 7 by default."},
		}),
		Annotations: readOnly,
		run: func(c *call, args json.RawMessage) (any, error) {
			var in struct{ Days int }
			if err := decode(args, &in); err != nil {
				return nil, err
			}
			if in.Days == 0 {
				in.Days = 7
			}
			if in.Days < 1 || in.Days > 60 {
				return nil, toolErrorf("days must be 1 to 60")
			}
			sp, err := c.space()
			if err != nil {
				return nil, err
			}
			_, loc, err := c.h.shifts.Settings(c.r.Context(), sp)
			if err != nil {
				return nil, err
			}
			today := time.Now().In(loc)
			since := today.AddDate(0, 0, 1-in.Days).Format(time.DateOnly)
			rows, err := c.h.locks.Usage(c.r.Context(), sp, c.userID, since)
			if err != nil {
				return nil, err
			}
			return map[string]any{"today": today.Format(time.DateOnly), "people": screenTime(rows)}, nil
		},
	},
}

var tools = func() map[string]*tool {
	m := make(map[string]*tool, len(toolList))
	for _, t := range toolList {
		if !strings.Contains(t.Name, " ") {
			m[t.Name] = t
		}
	}
	return m
}()

// withoutPeople leaves out everyone kept around each day: those on the same
// shift and there during it (with, others) are what a client needs.
func withoutPeople(view shift.MonthView) shift.MonthView {
	for i := range view.Days {
		view.Days[i].People = nil
	}
	return view
}

type appTime struct {
	App     string `json:"app"`
	Minutes int    `json:"minutes"`
}

type dayTime struct {
	Date    string    `json:"date"`
	Minutes int       `json:"minutes"`
	Apps    []appTime `json:"apps"`
}

type personTime struct {
	Name    string    `json:"name"`
	Me      bool      `json:"me"`
	Minutes int       `json:"minutes"`
	Days    []dayTime `json:"days"`
}

// screenTime groups the usage rows (by day, then person) by person, then day,
// with each day's apps most-used first.
func screenTime(rows []applock.Usage) []personTime {
	people := []personTime{}
	for _, u := range rows {
		i := slices.IndexFunc(people, func(p personTime) bool { return p.Me == u.Mine && p.Name == u.Owner })
		if i < 0 {
			people = append(people, personTime{Name: u.Owner, Me: u.Mine, Days: []dayTime{}})
			i = len(people) - 1
		}
		p := &people[i]
		if len(p.Days) == 0 || p.Days[len(p.Days)-1].Date != u.Day {
			p.Days = append(p.Days, dayTime{Date: u.Day})
		}
		d := &p.Days[len(p.Days)-1]
		d.Apps = append(d.Apps, appTime{App: u.Label, Minutes: u.Minutes})
		d.Minutes += u.Minutes
		p.Minutes += u.Minutes
	}
	for _, p := range people {
		for _, d := range p.Days {
			slices.SortStableFunc(d.Apps, func(a, b appTime) int { return b.Minutes - a.Minutes })
		}
	}
	slices.SortStableFunc(people, func(a, b personTime) int {
		if a.Me == b.Me {
			return 0
		}
		if a.Me {
			return -1
		}
		return 1
	})
	return people
}
