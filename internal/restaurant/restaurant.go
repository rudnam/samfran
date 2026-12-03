// Package restaurant keeps the places you've been to together, or want to go
// to: restaurants, parks, shrines, onsen… each in a category (category.go),
// with each time you went (a visit: its date, a note and photos, photo.go),
// what you thought, and each person's own rating. It began as a list of
// restaurants, which is why it, its table and its API are named so. A place
// with no visits is on the want-to-go list. Apps from before visits came back
// show only the newest visit's date, which PUT .../been sets. Everything belongs
// to the space (internal/space), so both of you see and change the same list.
package restaurant

import (
	"context"
	"database/sql"
	"errors"
	"net/http"
	"net/url"
	"slices"
	"strconv"
	"strings"
	"time"
	"unicode/utf8"

	"github.com/lib/pq"

	"github.com/rudnam/samfran/internal/account"
	"github.com/rudnam/samfran/internal/db"
	"github.com/rudnam/samfran/internal/httpx"
	"github.com/rudnam/samfran/internal/space"
)

const (
	maxName    = 200
	maxArea    = 100
	maxCuisine = 60
	maxURL     = 2000
	maxNotes   = 5000
	maxNote    = 1000
	maxComment = 1000
)

// Rating is one person's rating of a restaurant.
type Rating struct {
	Name  string `json:"name"`
	Me    bool   `json:"me"`
	Stars int    `json:"stars"`
}

// Visit is a time you went.
type Visit struct {
	ID        int64  `json:"id"`
	VisitedOn string `json:"visited_on"` // YYYY-MM-DD
	Note      string `json:"note"`
	AddedBy   string `json:"added_by"`
	// Photos, oldest first (photo.go).
	Photos []Photo `json:"photos"`
	// Comments, oldest first.
	Comments []Comment `json:"comments,omitempty"`
}

// VisitNote is a visit's date and what was written about it.
type VisitNote struct {
	VisitedOn string `json:"visited_on"` // YYYY-MM-DD
	Note      string `json:"note"`
}

// Comment is something one of you said about a place you've been to.
type Comment struct {
	ID        int64     `json:"id"`
	Body      string    `json:"body"`
	By        string    `json:"by"`
	Me        bool      `json:"me"` // written by the person asking, who alone can delete it
	CreatedAt time.Time `json:"created_at"`
}

type Restaurant struct {
	ID       int64  `json:"id"`
	Name     string `json:"name"`
	Area     string `json:"area"`
	Cuisine  string `json:"cuisine"` // the kind of place: "Ramen", "公園"
	Category string `json:"category"`
	// Lat and Lng are where it is; null until known (locate.go).
	Lat        *float64  `json:"lat"`
	Lng        *float64  `json:"lng"`
	MapURL     string    `json:"map_url"`
	Notes      string    `json:"notes"`
	AddedBy    string    `json:"added_by"`
	CreatedAt  time.Time `json:"created_at"`
	VisitCount int       `json:"visit_count"`
	LastVisit  *string   `json:"last_visit"` // YYYY-MM-DD, or null if you haven't been
	Ratings    []Rating  `json:"ratings"`
	// Cover is the thumbnail of the photo you chose for it (SetCover), or
	// else its newest, which the apps show instead of its category's icon;
	// null without photos. CoverPhotoID is that photo's id.
	Cover        *string `json:"cover"`
	CoverPhotoID *int64  `json:"cover_photo_id"`
	CoverX       int     `json:"cover_x"`
	CoverY       int     `json:"cover_y"`
	PhotoCount   int     `json:"photo_count"`
	// NameEn and AreaEn are the name and area in English, from Google, for
	// the list's search: "starbucks" finds スターバックス (english.go). Empty
	// until looked up, and when Google has no English for them.
	NameEn string `json:"name_en"`
	AreaEn string `json:"area_en"`
	// What was written about visits (those with a note), newest first, so a
	// search can find "where did we have that?".
	VisitNotes []VisitNote `json:"visit_notes,omitempty"`
	// Visits, newest first, only when one restaurant is asked for.
	Visits []Visit `json:"visits,omitempty"`
	// Comments, oldest first, only when one restaurant is asked for.
	Comments []Comment `json:"comments,omitempty"`
}

// Fields are what a person types in about a restaurant.
type Fields struct {
	Name    string `json:"name"`
	Area    string `json:"area"`
	Cuisine string `json:"cuisine"`
	// Category is one of Categories; empty is eat, what every place was
	// before there were categories.
	Category string `json:"category"`
	MapURL   string `json:"map_url"`
	Notes    string `json:"notes"`
	// Lat and Lng, both or neither: where it is, when the person picked it
	// from the search. Without them, it's looked up (locate.go).
	Lat *float64 `json:"lat"`
	Lng *float64 `json:"lng"`
}

// ---------- Store: every query is scoped by space ----------

type Store struct{ db *sql.DB }

func NewStore(conn *sql.DB) *Store { return &Store{db: conn} }

// list's query: restaurants with their visit count and latest visit. The
// caller adds the WHERE.
const selectRestaurants = `
	SELECT r.id, r.name, r.area, r.cuisine, r.category, r.lat, r.lng, r.map_url, r.notes, coalesce(m.display_name, ''), coalesce(u.email, ''), r.created_at,
		(SELECT count(*) FROM restaurant_visits v WHERE v.restaurant_id = r.id),
		(SELECT to_char(max(v.visited_on), 'YYYY-MM-DD') FROM restaurant_visits v WHERE v.restaurant_id = r.id),
		coalesce(r.cover_photo_id, (SELECT max(p.id) FROM restaurant_photos p WHERE p.restaurant_id = r.id)),
		CASE WHEN r.cover_photo_id IS NULL THEN 50 ELSE r.cover_x END,
		CASE WHEN r.cover_photo_id IS NULL THEN 50 ELSE r.cover_y END,
		(SELECT count(*) FROM restaurant_photos p WHERE p.restaurant_id = r.id),
		CASE WHEN r.english_of = r.name || E'\n' || r.area THEN r.name_en ELSE '' END,
		CASE WHEN r.english_of = r.name || E'\n' || r.area THEN r.area_en ELSE '' END
	FROM restaurants r
	LEFT JOIN users u ON u.id = r.added_by
	LEFT JOIN space_members m ON m.user_id = r.added_by`

func (s *Store) query(ctx context.Context, me int64, where string, args ...any) ([]Restaurant, error) {
	rows, err := s.db.QueryContext(ctx, selectRestaurants+" WHERE "+where+" ORDER BY r.id", args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := []Restaurant{}
	byID := map[int64]int{}
	for rows.Next() {
		var r Restaurant
		var addedName, addedEmail string
		var cover sql.NullInt64
		if err := rows.Scan(&r.ID, &r.Name, &r.Area, &r.Cuisine, &r.Category, &r.Lat, &r.Lng, &r.MapURL, &r.Notes, &addedName, &addedEmail,
			&r.CreatedAt, &r.VisitCount, &r.LastVisit, &cover, &r.CoverX, &r.CoverY, &r.PhotoCount, &r.NameEn, &r.AreaEn); err != nil {
			return nil, err
		}
		if cover.Valid {
			u, id := thumbURL(cover.Int64), cover.Int64
			r.Cover, r.CoverPhotoID = &u, &id
		}
		if addedEmail != "" {
			r.AddedBy = space.DisplayName(addedName, addedEmail)
		}
		r.Ratings = []Rating{}
		byID[r.ID] = len(out)
		out = append(out, r)
	}
	if err := rows.Err(); err != nil {
		return nil, err
	}
	if len(out) == 0 {
		return out, nil
	}
	ids := make([]int64, 0, len(out))
	for _, r := range out {
		ids = append(ids, r.ID)
	}
	ratings, err := s.db.QueryContext(ctx, `
		SELECT x.restaurant_id, x.user_id, x.stars, coalesce(m.display_name, ''), u.email
		FROM restaurant_ratings x JOIN users u ON u.id = x.user_id LEFT JOIN space_members m ON m.user_id = x.user_id
		WHERE x.restaurant_id = ANY($1)
		ORDER BY x.user_id <> $2, m.joined_at, x.user_id`, pq.Array(ids), me)
	if err != nil {
		return nil, err
	}
	defer ratings.Close()
	for ratings.Next() {
		var rid, uid int64
		var rt Rating
		var name, email string
		if err := ratings.Scan(&rid, &uid, &rt.Stars, &name, &email); err != nil {
			return nil, err
		}
		rt.Name, rt.Me = space.DisplayName(name, email), uid == me
		out[byID[rid]].Ratings = append(out[byID[rid]].Ratings, rt)
	}
	if err := ratings.Err(); err != nil {
		return nil, err
	}
	notes, err := s.db.QueryContext(ctx, `
		SELECT v.restaurant_id, to_char(v.visited_on, 'YYYY-MM-DD'), v.note
		FROM restaurant_visits v
		WHERE v.restaurant_id = ANY($1) AND v.note <> ''
		ORDER BY v.visited_on DESC, v.id DESC`, pq.Array(ids))
	if err != nil {
		return nil, err
	}
	defer notes.Close()
	for notes.Next() {
		var rid int64
		var n VisitNote
		if err := notes.Scan(&rid, &n.VisitedOn, &n.Note); err != nil {
			return nil, err
		}
		out[byID[rid]].VisitNotes = append(out[byID[rid]].VisitNotes, n)
	}
	return out, notes.Err()
}

// List returns all the space's restaurants. me is the person asking, whose
// rating comes first.
func (s *Store) List(ctx context.Context, spaceID, me int64) ([]Restaurant, error) {
	return s.query(ctx, me, "r.space_id = $1", spaceID)
}

// Get returns one restaurant with its visits, or db.ErrNotFound.
func (s *Store) Get(ctx context.Context, spaceID, me, id int64) (Restaurant, error) {
	list, err := s.query(ctx, me, "r.space_id = $1 AND r.id = $2", spaceID, id)
	if err != nil {
		return Restaurant{}, err
	}
	if len(list) == 0 {
		return Restaurant{}, db.ErrNotFound
	}
	r := list[0]
	photos, err := s.photosOf(ctx, id)
	if err != nil {
		return r, err
	}
	rows, err := s.db.QueryContext(ctx, `
		SELECT v.id, to_char(v.visited_on, 'YYYY-MM-DD'), v.note, coalesce(m.display_name, ''), coalesce(u.email, '')
		FROM restaurant_visits v LEFT JOIN users u ON u.id = v.added_by LEFT JOIN space_members m ON m.user_id = v.added_by
		WHERE v.restaurant_id = $1 ORDER BY v.visited_on DESC, v.id DESC`, id)
	if err != nil {
		return r, err
	}
	defer rows.Close()
	r.Visits = []Visit{}
	for rows.Next() {
		var v Visit
		var name, email string
		if err := rows.Scan(&v.ID, &v.VisitedOn, &v.Note, &name, &email); err != nil {
			return r, err
		}
		if email != "" {
			v.AddedBy = space.DisplayName(name, email)
		}
		v.Photos = photos[v.ID]
		if v.Photos == nil {
			v.Photos = []Photo{}
		}
		r.Visits = append(r.Visits, v)
	}
	if err := rows.Err(); err != nil {
		return r, err
	}
	placeComments, visitComments, err := s.comments(ctx, me, id)
	if err != nil {
		return r, err
	}
	r.Comments = placeComments
	for i := range r.Visits {
		r.Visits[i].Comments = visitComments[r.Visits[i].ID]
	}
	return r, nil
}

// comments are a restaurant's comments, oldest first, split into place-level
// comments and comments on each visit.
func (s *Store) comments(ctx context.Context, me, id int64) ([]Comment, map[int64][]Comment, error) {
	rows, err := s.db.QueryContext(ctx, `
		SELECT c.id, c.body, c.user_id, c.created_at, coalesce(m.display_name, ''), u.email, c.visit_id
		FROM restaurant_comments c JOIN users u ON u.id = c.user_id LEFT JOIN space_members m ON m.user_id = c.user_id
		WHERE c.restaurant_id = $1 ORDER BY c.created_at, c.id`, id)
	if err != nil {
		return nil, nil, err
	}
	defer rows.Close()
	place := []Comment{}
	byVisit := map[int64][]Comment{}
	for rows.Next() {
		var c Comment
		var uid int64
		var visitID sql.NullInt64
		var name, email string
		if err := rows.Scan(&c.ID, &c.Body, &uid, &c.CreatedAt, &name, &email, &visitID); err != nil {
			return nil, nil, err
		}
		c.By, c.Me = space.DisplayName(name, email), uid == me
		if visitID.Valid {
			byVisit[visitID.Int64] = append(byVisit[visitID.Int64], c)
		} else {
			place = append(place, c)
		}
	}
	return place, byVisit, rows.Err()
}

// AddComment adds the user's comment to one of the space's restaurants.
func (s *Store) AddComment(ctx context.Context, spaceID, by, id int64, body string) error {
	var exists bool
	if err := s.db.QueryRowContext(ctx, `
		SELECT EXISTS (SELECT 1 FROM restaurants WHERE id = $1 AND space_id = $2)`, id, spaceID).Scan(&exists); err != nil {
		return err
	}
	if !exists {
		return db.ErrNotFound
	}
	_, err := s.db.ExecContext(ctx, `INSERT INTO restaurant_comments (restaurant_id, user_id, body) VALUES ($1, $2, $3)`, id, by, body)
	return err
}

// AddVisitComment adds the user's comment to one of the space's visits.
func (s *Store) AddVisitComment(ctx context.Context, spaceID, by, id, visitID int64, body string) error {
	res, err := s.db.ExecContext(ctx, `
		INSERT INTO restaurant_comments (restaurant_id, visit_id, user_id, body)
		SELECT r.id, v.id, $4, $5
		FROM restaurants r
		JOIN restaurant_visits v ON v.restaurant_id = r.id
		WHERE r.id = $1 AND r.space_id = $2 AND v.id = $3`, id, spaceID, visitID, by, body)
	return oneRow(res, err)
}

// DeleteComment removes the user's own comment on one of the space's
// restaurants; another's, or one not there, is db.ErrNotFound.
func (s *Store) DeleteComment(ctx context.Context, spaceID, userID, id, commentID int64) error {
	res, err := s.db.ExecContext(ctx, `
		DELETE FROM restaurant_comments c USING restaurants r
		WHERE c.id = $4 AND c.user_id = $3 AND c.restaurant_id = r.id AND r.id = $1 AND r.space_id = $2`, id, spaceID, userID, commentID)
	return oneRow(res, err)
}

func (s *Store) Create(ctx context.Context, spaceID, by int64, f Fields) (int64, error) {
	if f.Category == "" {
		f.Category = CategoryEat
	}
	var id int64
	err := s.db.QueryRowContext(ctx, `
		INSERT INTO restaurants (space_id, name, area, cuisine, category, map_url, notes, added_by, lat, lng, located)
		VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9::float8, $10::float8, $9::float8 IS NOT NULL) RETURNING id`,
		spaceID, f.Name, f.Area, f.Cuisine, f.Category, f.MapURL, f.Notes, by, f.Lat, f.Lng).Scan(&id)
	return id, err
}

// Update saves f. A position in f replaces the one saved; without one, a
// changed map link clears it, to be looked up again from the new link.
func (s *Store) Update(ctx context.Context, spaceID, id int64, f Fields) error {
	res, err := s.db.ExecContext(ctx, `
		UPDATE restaurants SET name = $3, area = $4, cuisine = $5, category = $6, notes = $8, updated_at = now(),
			lat = CASE WHEN $9::float8 IS NOT NULL THEN $9 WHEN map_url <> $7 THEN NULL ELSE lat END,
			lng = CASE WHEN $10::float8 IS NOT NULL THEN $10 WHEN map_url <> $7 THEN NULL ELSE lng END,
			located = CASE WHEN $9::float8 IS NOT NULL THEN true WHEN map_url <> $7 THEN false ELSE located END,
			map_url = $7
		WHERE id = $1 AND space_id = $2`, id, spaceID, f.Name, f.Area, f.Cuisine, f.Category, f.MapURL, f.Notes, f.Lat, f.Lng)
	return oneRow(res, err)
}

// Unlocated are up to limit of the space's places whose position hasn't
// been looked up yet.
func (s *Store) Unlocated(ctx context.Context, spaceID int64, limit int) ([]Restaurant, error) {
	rows, err := s.db.QueryContext(ctx, `
		SELECT id, name, area, map_url FROM restaurants
		WHERE space_id = $1 AND NOT located ORDER BY id DESC LIMIT $2`, spaceID, limit)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []Restaurant
	for rows.Next() {
		var r Restaurant
		if err := rows.Scan(&r.ID, &r.Name, &r.Area, &r.MapURL); err != nil {
			return nil, err
		}
		out = append(out, r)
	}
	return out, rows.Err()
}

// Located saves where a place is (nil when it couldn't be found), and that
// it was looked up. A place whose link changed since it was read keeps
// waiting for the new link's turn.
func (s *Store) Located(ctx context.Context, spaceID, id int64, mapURL string, lat, lng *float64) error {
	_, err := s.db.ExecContext(ctx, `
		UPDATE restaurants SET lat = $4, lng = $5, located = true
		WHERE id = $1 AND space_id = $2 AND map_url = $3 AND NOT located`, id, spaceID, mapURL, lat, lng)
	return err
}

func (s *Store) Delete(ctx context.Context, spaceID, id int64) error {
	res, err := s.db.ExecContext(ctx, `DELETE FROM restaurants WHERE id = $1 AND space_id = $2`, id, spaceID)
	return oneRow(res, err)
}

// AddVisit logs a visit to one of the space's restaurants.
func (s *Store) AddVisit(ctx context.Context, spaceID, by, id int64, on, note string) error {
	res, err := s.db.ExecContext(ctx, `
		INSERT INTO restaurant_visits (restaurant_id, visited_on, note, added_by)
		SELECT id, $3, $4, $5 FROM restaurants WHERE id = $1 AND space_id = $2`, id, spaceID, on, note, by)
	return oneRow(res, err)
}

// UpdateVisit changes a visit's date and note.
func (s *Store) UpdateVisit(ctx context.Context, spaceID, id, visitID int64, on, note string) error {
	res, err := s.db.ExecContext(ctx, `
		UPDATE restaurant_visits v SET visited_on = $4, note = $5 FROM restaurants r
		WHERE v.id = $3 AND v.restaurant_id = r.id AND r.id = $1 AND r.space_id = $2`, id, spaceID, visitID, on, note)
	return oneRow(res, err)
}

func (s *Store) DeleteVisit(ctx context.Context, spaceID, id, visitID int64) error {
	res, err := s.db.ExecContext(ctx, `
		DELETE FROM restaurant_visits v USING restaurants r
		WHERE v.id = $3 AND v.restaurant_id = r.id AND r.id = $1 AND r.space_id = $2`, id, spaceID, visitID)
	return oneRow(res, err)
}

// SetBeen marks one of the space's restaurants as been there on a date: a
// first visit when it has none, else the newest visit moves to that date (the
// app shows one date; older visits and their notes stay as they were). It
// reports whether a visit was added.
func (s *Store) SetBeen(ctx context.Context, spaceID, by, id int64, on string) (bool, error) {
	res, err := s.db.ExecContext(ctx, `
		UPDATE restaurant_visits SET visited_on = $3
		WHERE id = (SELECT v.id FROM restaurant_visits v JOIN restaurants r ON r.id = v.restaurant_id
			WHERE r.id = $1 AND r.space_id = $2 ORDER BY v.visited_on DESC, v.id DESC LIMIT 1)`, id, spaceID, on)
	if err != nil {
		return false, err
	}
	if n, err := res.RowsAffected(); err != nil || n > 0 {
		return false, err
	}
	return true, s.AddVisit(ctx, spaceID, by, id, on, "")
}

// ClearBeen puts one of the space's restaurants back on the want-to-go list:
// its visits go.
func (s *Store) ClearBeen(ctx context.Context, spaceID, id int64) error {
	var exists bool
	if err := s.db.QueryRowContext(ctx, `
		WITH r AS (SELECT id FROM restaurants WHERE id = $1 AND space_id = $2),
		gone AS (DELETE FROM restaurant_visits WHERE restaurant_id IN (SELECT id FROM r))
		SELECT EXISTS (SELECT 1 FROM r)`, id, spaceID).Scan(&exists); err != nil {
		return err
	}
	if !exists {
		return db.ErrNotFound
	}
	return nil
}

// Rate sets the user's rating of one of the space's restaurants; 0 clears it.
func (s *Store) Rate(ctx context.Context, spaceID, userID, id int64, stars int) error {
	var exists bool
	if err := s.db.QueryRowContext(ctx,
		`SELECT EXISTS (SELECT 1 FROM restaurants WHERE id = $1 AND space_id = $2)`, id, spaceID).Scan(&exists); err != nil {
		return err
	}
	if !exists {
		return db.ErrNotFound
	}
	if stars == 0 {
		_, err := s.db.ExecContext(ctx, `DELETE FROM restaurant_ratings WHERE restaurant_id = $1 AND user_id = $2`, id, userID)
		return err
	}
	_, err := s.db.ExecContext(ctx, `
		INSERT INTO restaurant_ratings (restaurant_id, user_id, stars) VALUES ($1, $2, $3)
		ON CONFLICT (restaurant_id, user_id) DO UPDATE SET stars = $3, updated_at = now()`, id, userID, stars)
	return err
}

func oneRow(res sql.Result, err error) error {
	if err != nil {
		return err
	}
	if n, err := res.RowsAffected(); err != nil {
		return err
	} else if n == 0 {
		return db.ErrNotFound
	}
	return nil
}

// ---------- HTTP ----------

type Handler struct {
	// Log, if set, records changes for the Us tab's history (internal/activity).
	Log   func(ctx context.Context, spaceID, userID int64, via, kind string, details map[string]any)
	store *Store
	now   func() time.Time
	// maps follows Google Maps links one redirect at a time (maps.go).
	maps *http.Client
	// places finds a place's position by name when its link has none (geocode.go).
	places *geocoder
	// search finds places by name as it's typed (search.go).
	search *placeSearch
	// google finds places with Google Places when it has a key (google.go);
	// nil without one.
	google *googlePlaces
	// Locate turns on the background lookups (locate.go): positions, and
	// with Google, English names; locating is their state.
	Locate   bool
	locating locating
	// MapKey is the Google Maps JavaScript API key the web page's map uses
	// (GOOGLE_MAPS_BROWSER_KEY); empty for no map.
	MapKey string
}

// UseGoogle makes suggestions come from Google Places, with this API key
// (GOOGLE_PLACES_API_KEY); base is the API's address, empty for Google's own.
func (h *Handler) UseGoogle(key, base string) {
	if key == "" {
		h.google = nil
		return
	}
	if base == "" {
		base = googlePlacesBase
	}
	h.google = &googlePlaces{base: base, key: key, client: &http.Client{Timeout: 5 * time.Second}}
}

func NewHandler(st *Store) *Handler {
	return &Handler{store: st, now: time.Now, maps: &http.Client{CheckRedirect: noRedirects, Timeout: 6 * time.Second},
		places: &geocoder{base: nominatim, client: &http.Client{Timeout: 5 * time.Second}, gap: time.Second},
		search: &placeSearch{base: photon, client: &http.Client{Timeout: 5 * time.Second}}}
}

// Register adds the routes; requireSpace is space.Handler.Require.
func (h *Handler) Register(mux *http.ServeMux, requireSpace func(http.Handler) http.Handler) {
	route := func(pattern string, fn httpx.HandlerFunc) { mux.Handle(pattern, requireSpace(fn)) }
	route("GET /api/restaurants", h.list)
	route("POST /api/restaurants", h.create)
	route("POST /api/restaurants/lookup", h.lookupHandler)
	route("GET /api/restaurants/search", h.searchHandler)
	route("GET /api/restaurants/suggest", h.suggestHandler)
	route("GET /api/restaurants/place/{id}", h.placeHandler)
	route("GET /api/restaurants/map", h.mapHandler)
	route("GET /api/restaurants/{id}", h.get)
	route("PATCH /api/restaurants/{id}", h.update)
	route("DELETE /api/restaurants/{id}", h.delete)
	route("POST /api/restaurants/{id}/visits", h.addVisit)
	route("PATCH /api/restaurants/{id}/visits/{visit}", h.updateVisit)
	route("DELETE /api/restaurants/{id}/visits/{visit}", h.deleteVisit)
	route("POST /api/restaurants/{id}/visits/{visit}/photos", h.addPhoto)
	route("DELETE /api/restaurants/{id}/photos/{photo}", h.deletePhoto)
	route("PUT /api/restaurants/{id}/cover", h.setCover)
	route("GET /api/photos/{id}", h.servePhoto(false))
	route("GET /api/photos/{id}/thumb", h.servePhoto(true))
	route("PUT /api/restaurants/{id}/been", h.setBeen)
	route("DELETE /api/restaurants/{id}/been", h.clearBeen)
	route("PUT /api/restaurants/{id}/rating", h.rate)
	route("POST /api/restaurants/{id}/comments", h.addComment)
	route("POST /api/restaurants/{id}/visits/{visit}/comments", h.addVisitComment)
	route("DELETE /api/restaurants/{id}/comments/{comment}", h.deleteComment)
}

var errNoSuch = httpx.Errorf(http.StatusNotFound, "no such restaurant") // the words installed apps translate

func pathID(r *http.Request, name string) (int64, bool) {
	id, err := strconv.ParseInt(r.PathValue(name), 10, 64)
	return id, err == nil && id > 0
}

// log records a change to restaurant id, by name.
func (h *Handler) log(r *http.Request, kind string, id int64, details map[string]any) {
	if h.Log == nil {
		return
	}
	if details == nil {
		details = map[string]any{}
	}
	if _, ok := details["name"]; !ok {
		if cur, err := h.store.Get(r.Context(), space.SpaceFrom(r), account.UserFrom(r).ID, id); err == nil {
			details["name"] = cur.Name
		}
	}
	h.Log(r.Context(), space.SpaceFrom(r), account.UserFrom(r).ID, "app", kind, details)
}

// respond answers with the restaurant as it now is.
func (h *Handler) respond(w http.ResponseWriter, r *http.Request, status int, id int64) error {
	out, err := h.store.Get(r.Context(), space.SpaceFrom(r), account.UserFrom(r).ID, id)
	if errors.Is(err, db.ErrNotFound) {
		return errNoSuch
	}
	if err != nil {
		return err
	}
	httpx.WriteJSON(w, status, out)
	return nil
}

func (h *Handler) list(w http.ResponseWriter, r *http.Request) error {
	list, err := h.store.List(r.Context(), space.SpaceFrom(r), account.UserFrom(r).ID)
	if err != nil {
		return err
	}
	if slices.ContainsFunc(list, func(x Restaurant) bool { return x.Lat == nil }) {
		h.lookUpSoon(space.SpaceFrom(r), false)
	}
	httpx.WriteJSON(w, http.StatusOK, list)
	return nil
}

// mapHandler is GET /api/restaurants/map: the key the web page's map loads
// Google Maps with; empty without one, and the page shows no map.
func (h *Handler) mapHandler(w http.ResponseWriter, r *http.Request) error {
	httpx.WriteJSON(w, http.StatusOK, map[string]string{"key": h.MapKey})
	return nil
}

func (h *Handler) get(w http.ResponseWriter, r *http.Request) error {
	id, ok := pathID(r, "id")
	if !ok {
		return errNoSuch
	}
	return h.respond(w, r, http.StatusOK, id)
}

// Clean trims what was typed in and checks it; the error is an *httpx.Error
// whose message is for people.
func Clean(f Fields) (Fields, error) {
	f.Name, f.Area, f.Cuisine = strings.TrimSpace(f.Name), strings.TrimSpace(f.Area), strings.TrimSpace(f.Cuisine)
	f.MapURL, f.Notes = strings.TrimSpace(f.MapURL), strings.TrimSpace(f.Notes)
	f.Category = strings.TrimSpace(f.Category)
	if (f.Lat == nil) != (f.Lng == nil) || f.Lat != nil && (*f.Lat < -90 || *f.Lat > 90 || *f.Lng < -180 || *f.Lng > 180) {
		return f, httpx.Errorf(http.StatusBadRequest, "a position needs lat (-90 to 90) and lng (-180 to 180)")
	}
	if f.Category == "" {
		f.Category = CategoryEat
	}
	switch {
	case f.Name == "" || utf8.RuneCountInString(f.Name) > maxName:
		return f, httpx.Errorf(http.StatusBadRequest, "a name must be 1 to %d characters", maxName)
	case utf8.RuneCountInString(f.Area) > maxArea:
		return f, httpx.Errorf(http.StatusBadRequest, "an area must be at most %d characters", maxArea)
	case utf8.RuneCountInString(f.Cuisine) > maxCuisine:
		return f, httpx.Errorf(http.StatusBadRequest, "a cuisine must be at most %d characters", maxCuisine)
	case !validCategory(f.Category):
		return f, httpx.Errorf(http.StatusBadRequest, "a category must be one of %s", strings.Join(Categories, ", "))
	case utf8.RuneCountInString(f.Notes) > maxNotes:
		return f, httpx.Errorf(http.StatusBadRequest, "notes must be at most %d characters", maxNotes)
	}
	if f.MapURL != "" {
		// Only web links: the app puts this in an href.
		u, err := url.Parse(f.MapURL)
		if err != nil || (u.Scheme != "https" && u.Scheme != "http") || u.Host == "" || len(f.MapURL) > maxURL {
			return f, httpx.Errorf(http.StatusBadRequest, "a map link must be a web address starting with https://")
		}
	}
	return f, nil
}

// visitIn is a visit as it arrives: a date and an optional note.
type visitIn struct {
	VisitedOn string `json:"visited_on"`
	Note      string `json:"note"`
}

func (h *Handler) checkVisit(v visitIn) (visitIn, error) {
	var err error
	v.VisitedOn, v.Note, err = CheckVisit(v.VisitedOn, v.Note, h.now())
	return v, err
}

// CheckVisit checks a visit's date (YYYY-MM-DD, no later than today) and
// trims its note; the error is an *httpx.Error whose message is for people.
func CheckVisit(on, note string, now time.Time) (string, string, error) {
	note = strings.TrimSpace(note)
	d, err := time.Parse(time.DateOnly, on)
	// A day ahead of the server allows for any time zone.
	if err != nil || d.Year() < 1900 || d.After(now.AddDate(0, 0, 1)) {
		return on, note, httpx.Errorf(http.StatusBadRequest, "enter the date you went, no later than today")
	}
	if utf8.RuneCountInString(note) > maxNote {
		return on, note, httpx.Errorf(http.StatusBadRequest, "a visit's note must be at most %d characters", maxNote)
	}
	return on, note, nil
}

func (h *Handler) create(w http.ResponseWriter, r *http.Request) error {
	var in struct {
		Fields
		// Visit, if given, logs a first visit along with it.
		Visit *visitIn `json:"visit"`
		// Stars, if given (1 to 5), is the creator's rating.
		Stars int `json:"stars"`
	}
	if err := httpx.ReadJSON(w, r, httpx.MaxBody, &in); err != nil {
		return err
	}
	f, err := Clean(in.Fields)
	if err != nil {
		return err
	}
	if in.Stars < 0 || in.Stars > 5 {
		return httpx.Errorf(http.StatusBadRequest, "a rating must be 1 to 5 stars")
	}
	var visit visitIn
	if in.Visit != nil {
		if visit, err = h.checkVisit(*in.Visit); err != nil {
			return err
		}
	}
	sp, me := space.SpaceFrom(r), account.UserFrom(r).ID
	id, err := h.store.Create(r.Context(), sp, me, f)
	if err != nil {
		return err
	}
	if in.Visit != nil {
		if err := h.store.AddVisit(r.Context(), sp, me, id, visit.VisitedOn, visit.Note); err != nil {
			return err
		}
	}
	if in.Stars > 0 {
		if err := h.store.Rate(r.Context(), sp, me, id, in.Stars); err != nil {
			return err
		}
	}
	h.log(r, "restaurant_added", id, map[string]any{"name": f.Name, "been": in.Visit != nil, "stars": in.Stars})
	if f.Lat == nil {
		h.lookUpSoon(sp, true)
	}
	return h.respond(w, r, http.StatusCreated, id)
}

func (h *Handler) update(w http.ResponseWriter, r *http.Request) error {
	id, ok := pathID(r, "id")
	if !ok {
		return errNoSuch
	}
	// Fields left out keep their value, so an older app that doesn't know a
	// newer field can't clear it.
	var in struct {
		Name     *string  `json:"name"`
		Area     *string  `json:"area"`
		Cuisine  *string  `json:"cuisine"`
		Category *string  `json:"category"`
		MapURL   *string  `json:"map_url"`
		Notes    *string  `json:"notes"`
		Lat      *float64 `json:"lat"`
		Lng      *float64 `json:"lng"`
	}
	if err := httpx.ReadJSON(w, r, httpx.MaxBody, &in); err != nil {
		return err
	}
	cur, err := h.store.Get(r.Context(), space.SpaceFrom(r), account.UserFrom(r).ID, id)
	if errors.Is(err, db.ErrNotFound) {
		return errNoSuch
	}
	if err != nil {
		return err
	}
	f := Fields{Name: cur.Name, Area: cur.Area, Cuisine: cur.Cuisine, Category: cur.Category, MapURL: cur.MapURL, Notes: cur.Notes}
	for _, p := range []struct {
		dst *string
		src *string
	}{{&f.Name, in.Name}, {&f.Area, in.Area}, {&f.Cuisine, in.Cuisine}, {&f.Category, in.Category}, {&f.MapURL, in.MapURL}, {&f.Notes, in.Notes}} {
		if p.src != nil {
			*p.dst = *p.src
		}
	}
	f.Lat, f.Lng = in.Lat, in.Lng // only a new position; the saved one stays unless the link changes
	if f, err = Clean(f); err != nil {
		return err
	}
	if err := h.store.Update(r.Context(), space.SpaceFrom(r), id, f); errors.Is(err, db.ErrNotFound) {
		return errNoSuch
	} else if err != nil {
		return err
	}
	h.log(r, "restaurant_edited", id, nil)
	h.lookUpSoon(space.SpaceFrom(r), true)
	return h.respond(w, r, http.StatusOK, id)
}

func (h *Handler) delete(w http.ResponseWriter, r *http.Request) error {
	id, ok := pathID(r, "id")
	if !ok {
		return errNoSuch
	}
	name := ""
	if cur, err := h.store.Get(r.Context(), space.SpaceFrom(r), account.UserFrom(r).ID, id); err == nil {
		name = cur.Name
	}
	if err := h.store.Delete(r.Context(), space.SpaceFrom(r), id); errors.Is(err, db.ErrNotFound) {
		return errNoSuch
	} else if err != nil {
		return err
	}
	h.log(r, "restaurant_deleted", id, map[string]any{"name": name})
	w.WriteHeader(http.StatusNoContent)
	return nil
}

func (h *Handler) addVisit(w http.ResponseWriter, r *http.Request) error {
	id, ok := pathID(r, "id")
	if !ok {
		return errNoSuch
	}
	var in visitIn
	if err := httpx.ReadJSON(w, r, httpx.MaxBody, &in); err != nil {
		return err
	}
	v, err := h.checkVisit(in)
	if err != nil {
		return err
	}
	err = h.store.AddVisit(r.Context(), space.SpaceFrom(r), account.UserFrom(r).ID, id, v.VisitedOn, v.Note)
	if errors.Is(err, db.ErrNotFound) {
		return errNoSuch
	} else if err != nil {
		return err
	}
	h.log(r, "visit_logged", id, map[string]any{"date": v.VisitedOn})
	return h.respond(w, r, http.StatusCreated, id)
}

// updateVisit is PATCH .../visits/{visit}: its date and note; one left out
// keeps its value.
func (h *Handler) updateVisit(w http.ResponseWriter, r *http.Request) error {
	id, ok := pathID(r, "id")
	visit, ok2 := pathID(r, "visit")
	if !ok || !ok2 {
		return errNoVisit
	}
	var in struct {
		VisitedOn *string `json:"visited_on"`
		Note      *string `json:"note"`
	}
	if err := httpx.ReadJSON(w, r, httpx.MaxBody, &in); err != nil {
		return err
	}
	cur, err := h.store.Get(r.Context(), space.SpaceFrom(r), account.UserFrom(r).ID, id)
	if errors.Is(err, db.ErrNotFound) {
		return errNoSuch
	} else if err != nil {
		return err
	}
	i := slices.IndexFunc(cur.Visits, func(v Visit) bool { return v.ID == visit })
	if i < 0 {
		return errNoVisit
	}
	v := visitIn{VisitedOn: cur.Visits[i].VisitedOn, Note: cur.Visits[i].Note}
	if in.VisitedOn != nil {
		v.VisitedOn = *in.VisitedOn
	}
	if in.Note != nil {
		v.Note = *in.Note
	}
	if v, err = h.checkVisit(v); err != nil {
		return err
	}
	if err := h.store.UpdateVisit(r.Context(), space.SpaceFrom(r), id, visit, v.VisitedOn, v.Note); errors.Is(err, db.ErrNotFound) {
		return errNoVisit
	} else if err != nil {
		return err
	}
	if v.VisitedOn != cur.Visits[i].VisitedOn {
		h.log(r, "been_date_changed", id, map[string]any{"name": cur.Name, "date": v.VisitedOn})
	}
	return h.respond(w, r, http.StatusOK, id)
}

func (h *Handler) deleteVisit(w http.ResponseWriter, r *http.Request) error {
	id, ok := pathID(r, "id")
	visit, ok2 := pathID(r, "visit")
	if !ok || !ok2 {
		return errNoVisit
	}
	err := h.store.DeleteVisit(r.Context(), space.SpaceFrom(r), id, visit)
	if errors.Is(err, db.ErrNotFound) {
		return errNoVisit
	} else if err != nil {
		return err
	}
	h.log(r, "visit_removed", id, nil)
	return h.respond(w, r, http.StatusOK, id)
}

// setBeen sets the one date the apps show: when you went.
func (h *Handler) setBeen(w http.ResponseWriter, r *http.Request) error {
	id, ok := pathID(r, "id")
	if !ok {
		return errNoSuch
	}
	var in struct {
		VisitedOn string `json:"visited_on"`
	}
	if err := httpx.ReadJSON(w, r, httpx.MaxBody, &in); err != nil {
		return err
	}
	v, err := h.checkVisit(visitIn{VisitedOn: in.VisitedOn})
	if err != nil {
		return err
	}
	added, err := h.store.SetBeen(r.Context(), space.SpaceFrom(r), account.UserFrom(r).ID, id, v.VisitedOn)
	if errors.Is(err, db.ErrNotFound) {
		return errNoSuch
	} else if err != nil {
		return err
	}
	if added {
		h.log(r, "visit_logged", id, map[string]any{"date": v.VisitedOn})
	} else {
		h.log(r, "been_date_changed", id, map[string]any{"date": v.VisitedOn})
	}
	return h.respond(w, r, http.StatusOK, id)
}

// clearBeen is "not been yet": back on the want-to-go list.
func (h *Handler) clearBeen(w http.ResponseWriter, r *http.Request) error {
	id, ok := pathID(r, "id")
	if !ok {
		return errNoSuch
	}
	if err := h.store.ClearBeen(r.Context(), space.SpaceFrom(r), id); errors.Is(err, db.ErrNotFound) {
		return errNoSuch
	} else if err != nil {
		return err
	}
	h.log(r, "been_cleared", id, nil)
	return h.respond(w, r, http.StatusOK, id)
}

func (h *Handler) rate(w http.ResponseWriter, r *http.Request) error {
	id, ok := pathID(r, "id")
	if !ok {
		return errNoSuch
	}
	var in struct {
		Stars int `json:"stars"`
	}
	if err := httpx.ReadJSON(w, r, httpx.MaxBody, &in); err != nil {
		return err
	}
	if in.Stars < 0 || in.Stars > 5 {
		return httpx.Errorf(http.StatusBadRequest, "a rating must be 1 to 5 stars")
	}
	err := h.store.Rate(r.Context(), space.SpaceFrom(r), account.UserFrom(r).ID, id, in.Stars)
	if errors.Is(err, db.ErrNotFound) {
		return errNoSuch
	} else if err != nil {
		return err
	}
	h.log(r, "rated", id, map[string]any{"stars": in.Stars})
	return h.respond(w, r, http.StatusOK, id)
}

func (h *Handler) addComment(w http.ResponseWriter, r *http.Request) error {
	id, ok := pathID(r, "id")
	if !ok {
		return errNoSuch
	}
	var in struct {
		Body string `json:"body"`
	}
	if err := httpx.ReadJSON(w, r, httpx.MaxBody, &in); err != nil {
		return err
	}
	body := strings.TrimSpace(in.Body)
	if body == "" || utf8.RuneCountInString(body) > maxComment {
		return httpx.Errorf(http.StatusBadRequest, "a comment must be 1 to %d characters", maxComment)
	}
	err := h.store.AddComment(r.Context(), space.SpaceFrom(r), account.UserFrom(r).ID, id, body)
	if errors.Is(err, db.ErrNotFound) {
		return errNoSuch
	} else if err != nil {
		return err
	}
	h.log(r, "commented", id, nil)
	return h.respond(w, r, http.StatusCreated, id)
}

func (h *Handler) addVisitComment(w http.ResponseWriter, r *http.Request) error {
	id, ok := pathID(r, "id")
	visit, ok2 := pathID(r, "visit")
	if !ok || !ok2 {
		return errNoVisit
	}
	var in struct {
		Body string `json:"body"`
	}
	if err := httpx.ReadJSON(w, r, httpx.MaxBody, &in); err != nil {
		return err
	}
	body := strings.TrimSpace(in.Body)
	if body == "" || utf8.RuneCountInString(body) > maxComment {
		return httpx.Errorf(http.StatusBadRequest, "a comment must be 1 to %d characters", maxComment)
	}
	err := h.store.AddVisitComment(r.Context(), space.SpaceFrom(r), account.UserFrom(r).ID, id, visit, body)
	if errors.Is(err, db.ErrNotFound) {
		return errNoVisit
	} else if err != nil {
		return err
	}
	h.log(r, "commented", id, nil)
	return h.respond(w, r, http.StatusCreated, id)
}

func (h *Handler) deleteComment(w http.ResponseWriter, r *http.Request) error {
	id, ok := pathID(r, "id")
	comment, ok2 := pathID(r, "comment")
	if !ok || !ok2 {
		return errNoComment
	}
	err := h.store.DeleteComment(r.Context(), space.SpaceFrom(r), account.UserFrom(r).ID, id, comment)
	if errors.Is(err, db.ErrNotFound) {
		return errNoComment
	} else if err != nil {
		return err
	}
	return h.respond(w, r, http.StatusOK, id)
}

var errNoComment = httpx.Errorf(http.StatusNotFound, "no such comment")
