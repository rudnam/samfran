package place

// A year's recap of the places you went together: how many, where, when,
// the photos, the ones you both loved and what you wrote, for the apps'
// story at the start of the next year (GET /api/wrapped/{year}). And the
// song that plays under it, which one of you uploads and the server keeps
// for the space (PUT /api/wrapped/{year}/music), so it never goes into the
// app itself.

import (
	"bytes"
	"context"
	"database/sql"
	"errors"
	"io"
	"log/slog"
	"math"
	"net/http"
	"slices"
	"sort"
	"strconv"
	"strings"
	"time"

	"github.com/rudnam/samfran/internal/account"
	"github.com/rudnam/samfran/internal/db"
	"github.com/rudnam/samfran/internal/httpx"
	"github.com/rudnam/samfran/internal/space"
)

const (
	// MaxMusic is the largest song accepted: a few minutes of MP3 or AAC.
	MaxMusic    = 40 << 20
	maxWords    = 4
	maxWordLen  = 120
	maxCollage  = 15
	maxWantShow = 5
)

// Wrapped is a year of places.
type Wrapped struct {
	Year int `json:"year"`
	// Places is how many different places you went to; Visits counts each
	// time, Days the days you went out.
	Places int `json:"places"`
	Visits int `json:"visits"`
	Days   int `json:"days"`
	// Cities is how many different cities or towns (an area's first word).
	Cities     int             `json:"cities"`
	Categories []CategoryCount `json:"categories"`
	// Months are the visits in each month, January first.
	Months [12]int `json:"months"`
	// Stops are the visits with a known position, in the order you went:
	// the map's route.
	Stops []Stop `json:"stops"`
	// FarthestKm is how far apart the two places farthest from each
	// other are; Farthest names them.
	FarthestKm int      `json:"farthest_km"`
	Farthest   []string `json:"farthest"`
	// BiggestDay is the day you went to the most places, when that's
	// more than one.
	BiggestDay *Day `json:"biggest_day"`
	Photos     int  `json:"photos"`
	// MostPhotos is the place with the most photos from the year.
	MostPhotos *Counted `json:"most_photos"`
	// Collage is a photo from each of the places with the most photos,
	// most first.
	Collage []Shot `json:"collage"`
	// Loved are the places everyone who rated them gave five stars (at
	// least two of you), in the order you went.
	Loved []Stop `json:"loved"`
	// Words are a few things you wrote: visits' notes, comments and
	// places' notes, in the order you went.
	Words []Words `json:"words"`
	First *Stop   `json:"first"`
	Last  *Stop   `json:"last"`
	// Want is the want-to-go list: how long it is, and its newest.
	Want  int      `json:"want"`
	Next  []string `json:"next"`
	Music *Music   `json:"music"`
}

type CategoryCount struct {
	Category string `json:"category"`
	Count    int    `json:"count"`
}

// Stop is a place on a day.
type Stop struct {
	PlaceID  int64    `json:"place_id"`
	Name     string   `json:"name"`
	Area     string   `json:"area"`
	Category string   `json:"category"`
	Lat      *float64 `json:"lat"`
	Lng      *float64 `json:"lng"`
	On       string   `json:"on"` // YYYY-MM-DD
	// Photo is the place's cover (or a photo from this visit); null without.
	Photo *Shot `json:"photo"`
}

// Shot is a photo: the original and a thumbnail.
type Shot struct {
	URL      string `json:"url"`
	ThumbURL string `json:"thumb_url"`
	Place    string `json:"place"`
}

type Day struct {
	On    string `json:"on"`
	Stops []Stop `json:"stops"`
}

type Counted struct {
	Name  string `json:"name"`
	Count int    `json:"count"`
}

// Words are something one of you wrote; By is empty when nobody's known.
type Words struct {
	Text  string `json:"text"`
	By    string `json:"by"`
	Place string `json:"place"`
	On    string `json:"on"`
}

// Music is the year's song: where to get it, from where in it to play,
// and Version, which changes with each upload so the apps know to fetch it again.
type Music struct {
	URL     string `json:"url"`
	StartMs int    `json:"start_ms"`
	Version int64  `json:"version"`
	// Mine: the one asking uploaded it. Before New Year's Day only they
	// can open the recap in the app, to see it before it's a surprise.
	Mine bool `json:"mine"`
	by   int64
}

// yearVisit is a visit in the year with what's needed of its place.
type yearVisit struct {
	id, placeID     int64
	on              string
	note, by        string
	name, area, cat string
	notes, placeBy  string
	lat, lng        *float64
	cover           sql.NullInt64
	visitPhoto      sql.NullInt64
	visitPhotos     int
}

// Wrapped works out the space's year.
func (s *Store) Wrapped(ctx context.Context, spaceID int64, year int) (Wrapped, error) {
	w := Wrapped{Year: year, Categories: []CategoryCount{}, Stops: []Stop{}, Farthest: []string{}, Collage: []Shot{}, Loved: []Stop{}, Words: []Words{}, Next: []string{}}
	from, to := time.Date(year, 1, 1, 0, 0, 0, 0, time.UTC), time.Date(year+1, 1, 1, 0, 0, 0, 0, time.UTC)
	rows, err := s.db.QueryContext(ctx, `
		SELECT v.id, r.id, v.visited_on, v.note,
			coalesce(vm.display_name, ''), coalesce(vu.email, ''),
			r.name, r.area, r.category, r.notes, coalesce(pm.display_name, ''), coalesce(pu.email, ''), r.lat, r.lng,
			coalesce(r.cover_photo_id, (SELECT max(p.id) FROM place_photos p WHERE p.place_id = r.id)),
			(SELECT min(p.id) FROM place_photos p WHERE p.visit_id = v.id),
			(SELECT count(*) FROM place_photos p WHERE p.visit_id = v.id)
		FROM place_visits v JOIN places r ON r.id = v.place_id
		LEFT JOIN users vu ON vu.id = coalesce(v.note_by, v.added_by) LEFT JOIN space_members vm ON vm.user_id = vu.id
		LEFT JOIN users pu ON pu.id = r.added_by LEFT JOIN space_members pm ON pm.user_id = r.added_by
		WHERE r.space_id = $1 AND v.visited_on >= $2 AND v.visited_on < $3
		ORDER BY v.visited_on, v.id`, spaceID, db.Day(from), db.Day(to))
	if err != nil {
		return w, err
	}
	defer rows.Close()
	var visits []yearVisit
	for rows.Next() {
		var v yearVisit
		var vName, vEmail, pName, pEmail string
		if err := rows.Scan(&v.id, &v.placeID, &v.on, &v.note, &vName, &vEmail, &v.name, &v.area, &v.cat, &v.notes, &pName, &pEmail,
			&v.lat, &v.lng, &v.cover, &v.visitPhoto, &v.visitPhotos); err != nil {
			return w, err
		}
		if vEmail != "" {
			v.by = space.DisplayName(vName, vEmail)
		}
		if pEmail != "" {
			v.placeBy = space.DisplayName(pName, pEmail)
		}
		visits = append(visits, v)
	}
	if err := rows.Err(); err != nil {
		return w, err
	}
	rows.Close()

	stop := func(v yearVisit) Stop {
		st := Stop{PlaceID: v.placeID, Name: v.name, Area: v.area, Category: v.cat, Lat: v.lat, Lng: v.lng, On: v.on}
		if id := v.cover; id.Valid {
			st.Photo = &Shot{URL: photoURL(id.Int64), ThumbURL: thumbURL(id.Int64), Place: v.name}
		} else if id := v.visitPhoto; id.Valid {
			st.Photo = &Shot{URL: photoURL(id.Int64), ThumbURL: thumbURL(id.Int64), Place: v.name}
		}
		return st
	}

	places := map[int64]yearVisit{} // the first visit of each place
	photosByPlace := map[int64]int{}
	days := map[string][]yearVisit{}
	cities := map[string]bool{}
	cats := map[string]int{}
	for _, v := range visits {
		w.Visits++
		w.Photos += v.visitPhotos
		photosByPlace[v.placeID] += v.visitPhotos
		if m, err := strconv.Atoi(v.on[5:7]); err == nil && m >= 1 && m <= 12 {
			w.Months[m-1]++
		}
		if _, seen := places[v.placeID]; !seen {
			places[v.placeID] = v
			cats[v.cat]++
			if f := strings.Fields(v.area); len(f) > 0 {
				cities[f[0]] = true
			}
		}
		if !slices.ContainsFunc(days[v.on], func(x yearVisit) bool { return x.placeID == v.placeID }) {
			days[v.on] = append(days[v.on], v)
		}
		if v.lat != nil && v.lng != nil {
			w.Stops = append(w.Stops, stop(v))
		}
	}
	w.Places, w.Days, w.Cities = len(places), len(days), len(cities)
	for _, c := range Categories {
		if n := cats[c]; n > 0 {
			w.Categories = append(w.Categories, CategoryCount{c, n})
		}
	}
	sort.SliceStable(w.Categories, func(i, j int) bool { return w.Categories[i].Count > w.Categories[j].Count })
	if len(visits) > 0 {
		first, last := stop(visits[0]), stop(visits[len(visits)-1])
		w.First, w.Last = &first, &last
	}

	// The two places farthest apart.
	for i, a := range w.Stops {
		for _, b := range w.Stops[i+1:] {
			if km := distanceKm(*a.Lat, *a.Lng, *b.Lat, *b.Lng); int(math.Round(km)) > w.FarthestKm {
				w.FarthestKm, w.Farthest = int(math.Round(km)), []string{a.Name, b.Name}
			}
		}
	}

	// The biggest day: the most places; of those, the earliest.
	var best string
	for on, vs := range days {
		if len(vs) > 1 && (len(vs) > len(days[best]) || (len(vs) == len(days[best]) && on < best)) {
			best = on
		}
	}
	if best != "" {
		d := Day{On: best}
		for _, v := range days[best] {
			d.Stops = append(d.Stops, stop(v))
		}
		w.BiggestDay = &d
	}

	// Photos: the place with the most, and one from each of the most photographed.
	ids := make([]int64, 0, len(places))
	for id := range places {
		ids = append(ids, id)
	}
	sort.Slice(ids, func(i, j int) bool {
		a, b := photosByPlace[ids[i]], photosByPlace[ids[j]]
		return a > b || (a == b && places[ids[i]].on < places[ids[j]].on)
	})
	if len(ids) > 0 && photosByPlace[ids[0]] > 0 {
		w.MostPhotos = &Counted{Name: places[ids[0]].name, Count: photosByPlace[ids[0]]}
	}
	for _, id := range ids {
		if len(w.Collage) == maxCollage {
			break
		}
		if st := stop(places[id]); st.Photo != nil && photosByPlace[id] > 0 {
			w.Collage = append(w.Collage, *st.Photo)
		}
	}

	if err := s.wrappedRatings(ctx, &w, places, stop); err != nil {
		return w, err
	}
	if err := s.wrappedWords(ctx, &w, spaceID, visits, places, from, to); err != nil {
		return w, err
	}
	// Places not been to yet: how many, and the newest few by name.
	want, err := s.db.QueryContext(ctx, `
		SELECT name FROM places r WHERE r.space_id = $1 AND NOT EXISTS (SELECT 1 FROM place_visits v WHERE v.place_id = r.id)
		ORDER BY created_at DESC, id DESC`, spaceID)
	if err != nil {
		return w, err
	}
	defer want.Close()
	for want.Next() {
		var name string
		if err := want.Scan(&name); err != nil {
			return w, err
		}
		if w.Want++; len(w.Next) < maxWantShow {
			w.Next = append(w.Next, name)
		}
	}
	if err := want.Err(); err != nil {
		return w, err
	}
	m, err := s.music(ctx, spaceID, year)
	if err == nil {
		w.Music = &Music{URL: musicURL(year), StartMs: m.startMs, Version: m.updated.Unix(), by: m.addedBy}
	} else if !errors.Is(err, db.ErrNotFound) {
		return w, err
	}
	return w, nil
}

// wrappedRatings fills Loved: the year's places everyone who rated gave
// five stars, when at least two did.
func (s *Store) wrappedRatings(ctx context.Context, w *Wrapped, places map[int64]yearVisit, stop func(yearVisit) Stop) error {
	if len(places) == 0 {
		return nil
	}
	ids := make([]int64, 0, len(places))
	for id := range places {
		ids = append(ids, id)
	}
	in, args := db.In(1, ids)
	rows, err := s.db.QueryContext(ctx, `
		SELECT place_id FROM place_ratings WHERE place_id IN (`+in+`)
		GROUP BY place_id HAVING count(*) >= 2 AND min(stars) = 5`, args...)
	if err != nil {
		return err
	}
	defer rows.Close()
	for rows.Next() {
		var id int64
		if err := rows.Scan(&id); err != nil {
			return err
		}
		w.Loved = append(w.Loved, stop(places[id]))
	}
	sort.SliceStable(w.Loved, func(i, j int) bool { return w.Loved[i].On < w.Loved[j].On })
	return rows.Err()
}

// wrappedWords fills Words: visits' notes, comments from the year on the
// year's places, and those places' own notes; short ones, a place each,
// spread over the year.
// tokyo is Japan's time (no daylight saving), where the year's comments are
// dated.
var tokyo = time.FixedZone("JST", 9*60*60)

// tokyoMidnight is the start of date d (a UTC midnight) in Japan.
func tokyoMidnight(d time.Time) time.Time {
	return time.Date(d.Year(), d.Month(), d.Day(), 0, 0, 0, 0, tokyo).UTC()
}

func (s *Store) wrappedWords(ctx context.Context, w *Wrapped, spaceID int64, visits []yearVisit, places map[int64]yearVisit, from, to time.Time) error {
	var all []Words
	add := func(text, by, place, on string) {
		text = strings.Join(strings.Fields(text), " ")
		if text == "" || len([]rune(text)) > maxWordLen {
			return
		}
		all = append(all, Words{Text: text, By: by, Place: place, On: on})
	}
	for _, v := range visits {
		add(v.note, v.by, v.name, v.on)
	}
	for _, v := range places {
		add(v.notes, v.placeBy, v.name, v.on)
	}
	rows, err := s.db.QueryContext(ctx, `
		SELECT c.body, coalesce(m.display_name, ''), u.email, r.name, v.visited_on, c.created_at
		FROM place_comments c JOIN places r ON r.id = c.place_id JOIN users u ON u.id = c.user_id
		LEFT JOIN space_members m ON m.user_id = c.user_id LEFT JOIN place_visits v ON v.id = c.visit_id
		WHERE r.space_id = $1 AND (v.visited_on >= $2 AND v.visited_on < $3
			OR v.visited_on IS NULL AND c.created_at >= $4 AND c.created_at < $5)
		ORDER BY c.created_at, c.id`, spaceID, db.Day(from), db.Day(to), tokyoMidnight(from), tokyoMidnight(to))
	if err != nil {
		return err
	}
	defer rows.Close()
	for rows.Next() {
		var body, name, email, place string
		var visited sql.NullString
		var at time.Time
		if err := rows.Scan(&body, &name, &email, &place, &visited, &at); err != nil {
			return err
		}
		// A comment on the place itself counts on the day it was written, in Japan.
		on := visited.String
		if !visited.Valid {
			on = at.In(tokyo).Format("2006-01-02")
		}
		add(body, space.DisplayName(name, email), place, on)
	}
	if err := rows.Err(); err != nil {
		return err
	}
	sort.SliceStable(all, func(i, j int) bool { return all[i].On < all[j].On })
	// One a place, the first said about it.
	var one []Words
	for _, x := range all {
		if !slices.ContainsFunc(one, func(y Words) bool { return y.Place == x.Place }) {
			one = append(one, x)
		}
	}
	if len(one) <= maxWords {
		w.Words = append(w.Words, one...)
		return nil
	}
	// Spread over the year: evenly from first to last.
	for k := range maxWords {
		w.Words = append(w.Words, one[k*(len(one)-1)/(maxWords-1)])
	}
	return nil
}

// distanceKm is the great-circle distance between two points.
func distanceKm(lat1, lng1, lat2, lng2 float64) float64 {
	const r = 6371
	p1, p2 := lat1*math.Pi/180, lat2*math.Pi/180
	dp, dl := p2-p1, (lng2-lng1)*math.Pi/180
	a := math.Sin(dp/2)*math.Sin(dp/2) + math.Cos(p1)*math.Cos(p2)*math.Sin(dl/2)*math.Sin(dl/2)
	return 2 * r * math.Asin(math.Sqrt(a))
}

// ---------- The song ----------

func musicURL(year int) string { return "/api/wrapped/" + strconv.Itoa(year) + "/music" }

type musicInfo struct {
	contentType string
	size        int64
	startMs     int
	updated     time.Time
	addedBy     int64 // 0 once they've left
}

func (s *Store) music(ctx context.Context, spaceID int64, year int) (musicInfo, error) {
	var m musicInfo
	var by sql.NullInt64
	err := s.db.QueryRowContext(ctx, `SELECT content_type, size, start_ms, updated_at, added_by FROM wrapped_music WHERE space_id = $1 AND year = $2`,
		spaceID, year).Scan(&m.contentType, &m.size, &m.startMs, &m.updated, &by)
	m.addedBy = by.Int64
	if errors.Is(err, sql.ErrNoRows) {
		return m, db.ErrNotFound
	}
	return m, err
}

// SetMusic keeps the year's song, read from body a part at a time, in
// place of any before it.
func (s *Store) SetMusic(ctx context.Context, spaceID, by int64, year int, contentType string, startMs int, body io.Reader) error {
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	if _, err := tx.ExecContext(ctx, `DELETE FROM wrapped_music WHERE space_id = $1 AND year = $2`, spaceID, year); err != nil {
		return err
	}
	if _, err := tx.ExecContext(ctx, `INSERT INTO wrapped_music (space_id, year, content_type, start_ms, added_by) VALUES ($1, $2, $3, $4, $5)`,
		spaceID, year, contentType, startMs, by); err != nil {
		return err
	}
	buf := make([]byte, partSize)
	var size int64
	for seq := 0; ; seq++ {
		n, rerr := io.ReadFull(body, buf)
		if n > 0 {
			size += int64(n)
			if size > MaxMusic {
				return errMusicTooBig
			}
			if _, err := tx.ExecContext(ctx, `INSERT INTO wrapped_music_parts (space_id, year, seq, data) VALUES ($1, $2, $3, $4)`, spaceID, year, seq, buf[:n]); err != nil {
				return err
			}
		}
		if errors.Is(rerr, io.EOF) || errors.Is(rerr, io.ErrUnexpectedEOF) {
			break
		}
		if rerr != nil {
			return rerr
		}
	}
	if _, err := tx.ExecContext(ctx, `UPDATE wrapped_music SET size = $3 WHERE space_id = $1 AND year = $2`, spaceID, year, size); err != nil {
		return err
	}
	return tx.Commit()
}

// SetMusicStart moves where in the song the recap starts it.
func (s *Store) SetMusicStart(ctx context.Context, spaceID int64, year, startMs int) error {
	res, err := s.db.ExecContext(ctx, `UPDATE wrapped_music SET start_ms = $3, updated_at = $4 WHERE space_id = $1 AND year = $2`, spaceID, year, startMs, db.Now())
	return oneRow(res, err)
}

func (s *Store) DeleteMusic(ctx context.Context, spaceID int64, year int) error {
	res, err := s.db.ExecContext(ctx, `DELETE FROM wrapped_music WHERE space_id = $1 AND year = $2`, spaceID, year)
	return oneRow(res, err)
}

func (s *Store) writeMusic(ctx context.Context, spaceID int64, year int, w io.Writer) error {
	rows, err := s.db.QueryContext(ctx, `SELECT data FROM wrapped_music_parts WHERE space_id = $1 AND year = $2 ORDER BY seq`, spaceID, year)
	if err != nil {
		return err
	}
	defer rows.Close()
	var part []byte
	for rows.Next() {
		if err := rows.Scan(&part); err != nil {
			return err
		}
		if _, err := w.Write(part); err != nil {
			return err
		}
	}
	return rows.Err()
}

var (
	errMusicTooBig = httpx.Errorf(http.StatusRequestEntityTooLarge, "a song must be at most %d MB", MaxMusic>>20)
	errNoMusic     = httpx.Errorf(http.StatusNotFound, "no song for that year")
	errBadYear     = httpx.Errorf(http.StatusNotFound, "no such year")
)

// sniffAudio returns what kind of sound file starts with head, or "" if
// it's not one the phones play.
func sniffAudio(head []byte) string {
	switch {
	case len(head) >= 3 && string(head[:3]) == "ID3", len(head) >= 2 && head[0] == 0xFF && head[1]&0xE0 == 0xE0 && head[1]&0x06 != 0:
		return "audio/mpeg" // MP3, with or without its tags first
	case len(head) >= 12 && string(head[4:8]) == "ftyp":
		return "audio/mp4" // M4A (AAC)
	case len(head) >= 4 && string(head[:4]) == "OggS":
		return "audio/ogg"
	case len(head) >= 12 && string(head[:4]) == "RIFF" && string(head[8:12]) == "WAVE":
		return "audio/wav"
	case len(head) >= 4 && string(head[:4]) == "fLaC":
		return "audio/flac"
	}
	return ""
}

func pathYear(r *http.Request) (int, error) {
	y, err := strconv.Atoi(r.PathValue("year"))
	if err != nil || y < 2000 || y > 3000 {
		return 0, errBadYear
	}
	return y, nil
}

// WrappedYears returns the calendar years that have at least one visit in the space, newest first.
func (s *Store) WrappedYears(ctx context.Context, spaceID int64) ([]int, error) {
	rows, err := s.db.QueryContext(ctx, `
		SELECT DISTINCT substr(v.visited_on, 1, 4) AS y
		FROM place_visits v JOIN places r ON r.id = v.place_id
		WHERE r.space_id = $1
		ORDER BY y DESC`, spaceID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	years := []int{}
	for rows.Next() {
		var ys string
		if err := rows.Scan(&ys); err != nil {
			return nil, err
		}
		if y, err := strconv.Atoi(ys); err == nil && y >= 2000 && y <= 3000 {
			years = append(years, y)
		}
	}
	return years, rows.Err()
}

// wrappedYears is GET /api/wrapped: the years the space has visits in, newest first.
func (h *Handler) wrappedYears(w http.ResponseWriter, r *http.Request) error {
	years, err := h.store.WrappedYears(r.Context(), space.SpaceFrom(r))
	if err != nil {
		return err
	}
	httpx.WriteJSON(w, http.StatusOK, map[string]any{"years": years})
	return nil
}

// wrapped is GET /api/wrapped/{year}.
func (h *Handler) wrapped(w http.ResponseWriter, r *http.Request) error {
	year, err := pathYear(r)
	if err != nil {
		return err
	}
	out, err := h.store.Wrapped(r.Context(), space.SpaceFrom(r), year)
	if err != nil {
		return err
	}
	if out.Music != nil {
		out.Music.Mine = out.Music.by == account.UserFrom(r).ID
	}
	httpx.WriteJSON(w, http.StatusOK, out)
	return nil
}

// startParam reads ?start= (seconds, e.g. 42 or 42.5, or m:ss).
func startParam(v string) (int, error) {
	if v == "" {
		return 0, nil
	}
	var secs float64
	if m, s, ok := strings.Cut(v, ":"); ok {
		mi, err1 := strconv.Atoi(m)
		se, err2 := strconv.ParseFloat(s, 64)
		if err1 != nil || err2 != nil || mi < 0 || se < 0 || se >= 60 {
			return 0, httpx.Errorf(http.StatusBadRequest, "start must be seconds, or minutes:seconds")
		}
		secs = float64(mi)*60 + se
	} else {
		f, err := strconv.ParseFloat(v, 64)
		if err != nil || f < 0 {
			return 0, httpx.Errorf(http.StatusBadRequest, "start must be seconds, or minutes:seconds")
		}
		secs = f
	}
	if secs > 3600 {
		return 0, httpx.Errorf(http.StatusBadRequest, "start must be within the first hour")
	}
	return int(math.Round(secs * 1000)), nil
}

// putMusic is PUT /api/wrapped/{year}/music?start=…: the song itself as
// the body. It answers with the year's music.
func (h *Handler) putMusic(w http.ResponseWriter, r *http.Request) error {
	year, err := pathYear(r)
	if err != nil {
		return err
	}
	start, err := startParam(r.URL.Query().Get("start"))
	if err != nil {
		return err
	}
	r.Body = http.MaxBytesReader(w, r.Body, MaxMusic+1)
	head := make([]byte, 512)
	n, err := io.ReadFull(r.Body, head)
	if err != nil && !errors.Is(err, io.ErrUnexpectedEOF) && !errors.Is(err, io.EOF) {
		return badMusic(err)
	}
	if n == 0 {
		return httpx.Errorf(http.StatusBadRequest, "no song was sent")
	}
	kind := sniffAudio(head[:n])
	if kind == "" {
		return httpx.Errorf(http.StatusUnsupportedMediaType, "send an MP3, M4A, OGG, WAV or FLAC file")
	}
	sp := space.SpaceFrom(r)
	if err := h.store.SetMusic(r.Context(), sp, account.UserFrom(r).ID, year, kind, start, io.MultiReader(bytes.NewReader(head[:n]), r.Body)); err != nil {
		return badMusic(err)
	}
	return h.respondMusic(w, r, sp, year)
}

func badMusic(err error) error {
	var tooBig *http.MaxBytesError
	var he *httpx.Error
	switch {
	case errors.As(err, &he):
		return err
	case errors.As(err, &tooBig):
		return errMusicTooBig
	case errors.Is(err, io.ErrUnexpectedEOF):
		return httpx.Errorf(http.StatusBadRequest, "the song didn't arrive whole; try again")
	}
	return err
}

func (h *Handler) respondMusic(w http.ResponseWriter, r *http.Request, sp int64, year int) error {
	m, err := h.store.music(r.Context(), sp, year)
	if errors.Is(err, db.ErrNotFound) {
		return errNoMusic
	} else if err != nil {
		return err
	}
	httpx.WriteJSON(w, http.StatusOK, map[string]any{
		"url": musicURL(year), "start_ms": m.startMs, "version": m.updated.Unix(), "size": m.size, "content_type": m.contentType,
	})
	return nil
}

// patchMusic is PATCH /api/wrapped/{year}/music, {"start_ms": n}.
func (h *Handler) patchMusic(w http.ResponseWriter, r *http.Request) error {
	year, err := pathYear(r)
	if err != nil {
		return err
	}
	var in struct {
		StartMs *int `json:"start_ms"`
	}
	if err := httpx.ReadJSON(w, r, httpx.MaxBody, &in); err != nil {
		return err
	}
	if in.StartMs == nil || *in.StartMs < 0 || *in.StartMs > 3600_000 {
		return httpx.Errorf(http.StatusBadRequest, "start_ms must be within the first hour")
	}
	sp := space.SpaceFrom(r)
	if err := h.store.SetMusicStart(r.Context(), sp, year, *in.StartMs); errors.Is(err, db.ErrNotFound) {
		return errNoMusic
	} else if err != nil {
		return err
	}
	return h.respondMusic(w, r, sp, year)
}

// getMusic is GET /api/wrapped/{year}/music: the song, as it was sent.
func (h *Handler) getMusic(w http.ResponseWriter, r *http.Request) error {
	year, err := pathYear(r)
	if err != nil {
		return err
	}
	sp := space.SpaceFrom(r)
	m, err := h.store.music(r.Context(), sp, year)
	if errors.Is(err, db.ErrNotFound) {
		return errNoMusic
	} else if err != nil {
		return err
	}
	etag := `"` + strconv.FormatInt(m.updated.UnixNano(), 36) + `"`
	hd := w.Header()
	hd.Set("Cache-Control", "private, no-cache")
	hd.Set("ETag", etag)
	if r.Header.Get("If-None-Match") == etag {
		w.WriteHeader(http.StatusNotModified)
		return nil
	}
	hd.Set("Content-Type", m.contentType)
	hd.Set("Content-Length", strconv.FormatInt(m.size, 10))
	ctx, cancel := context.WithTimeout(r.Context(), 5*time.Minute)
	defer cancel()
	if err := h.store.writeMusic(ctx, sp, year, w); err != nil && ctx.Err() == nil {
		slog.WarnContext(ctx, "serve music", "year", year, "err", err)
	}
	return nil
}

func (h *Handler) deleteMusic(w http.ResponseWriter, r *http.Request) error {
	year, err := pathYear(r)
	if err != nil {
		return err
	}
	if err := h.store.DeleteMusic(r.Context(), space.SpaceFrom(r), year); errors.Is(err, db.ErrNotFound) {
		return errNoMusic
	} else if err != nil {
		return err
	}
	w.WriteHeader(http.StatusNoContent)
	return nil
}
