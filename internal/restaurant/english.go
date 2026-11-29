package restaurant

// Each place's name and area in English, so the list's search finds 松屋 by
// typing "matsuya" or "まつや", and 浜松市 by "hamamatsu", as the form's place
// search (google.go) does. Names are saved in Japanese, as on the sign; the
// English ones come from Google Places (Text Search for the name and area,
// in English), in the background rounds that locate places (locate.go),
// after one is added or edited, or when the list is opened and some haven't
// been looked up. A result far from where the place is known to be is
// someone else's. The apps match what's typed, in kana or romaji, against
// both (web/src/features/restaurants/kana.ts, android … core/model/Kana.kt).
//
// Without a Google key nothing is looked up, and a name in kanji is found
// only as written. Google has no English for many small shops: those are
// found by kana only when their name is in kana.

import (
	"context"
	"net/http"
	"strings"
	"unicode"

	"github.com/rudnam/samfran/internal/geo"
)

const (
	// englishBatch is how many places one round looks up.
	englishBatch = 20
	// sameEnglishPlace is how far Google's answer can be from where the
	// place is known to be and still be it.
	sameEnglishPlace = 1000.0 // meters
)

// englishKey is what a place's English was looked up for.
func englishKey(name, area string) string { return name + "\n" + area }

// hasLatin reports whether s has a Latin letter, so it can be typed in romaji.
func hasLatin(s string) bool {
	for _, c := range s {
		if unicode.Is(unicode.Latin, c) {
			return true
		}
	}
	return false
}

// englishSpace looks up the English names of the space's places that
// haven't been looked up.
func (h *Handler) englishSpace(ctx context.Context, spaceID int64) error {
	list, err := h.store.Unenglished(ctx, spaceID, englishBatch)
	if err != nil {
		return err
	}
	for _, p := range list {
		name, area, err := h.google.english(ctx, p)
		if err != nil {
			return err // try again next round
		}
		if err := h.store.Englished(ctx, spaceID, p.ID, englishKey(p.Name, p.Area), name, area); err != nil {
			return err
		}
	}
	return nil
}

// english is Google's English name and area for p, each empty when Google
// has none (or only the Japanese) or the place isn't found.
func (g *googlePlaces) english(ctx context.Context, p Restaurant) (name, area string, err error) {
	body := map[string]any{"textQuery": strings.TrimSpace(p.Name + " " + p.Area), "languageCode": "en", "regionCode": "jp", "pageSize": 1}
	if p.Lat != nil && p.Lng != nil {
		body["locationBias"] = map[string]any{"circle": map[string]any{
			"center": map[string]float64{"latitude": *p.Lat, "longitude": *p.Lng}, "radius": 500.0,
		}}
	} else {
		body["locationRestriction"] = japan
	}
	var out struct {
		Places []googlePlaceDetail `json:"places"`
	}
	if err := g.do(ctx, http.MethodPost, "places:searchText", body, "places.displayName,places.addressComponents,places.location", &out); err != nil {
		return "", "", err
	}
	if len(out.Places) == 0 {
		return "", "", nil
	}
	found := parseGoogleDetail(out.Places[0], "en")
	if p.Lat != nil && p.Lng != nil && geo.Meters(*p.Lat, *p.Lng, found.Lat, found.Lng) > sameEnglishPlace {
		return "", "", nil
	}
	if found.Name != p.Name && hasLatin(found.Name) {
		name = found.Name
	}
	if found.Area != p.Area && hasLatin(found.Area) {
		area = found.Area
	}
	return name, area, nil
}

// Unenglished are up to limit of the space's places whose English hasn't
// been looked up for their name and area.
func (s *Store) Unenglished(ctx context.Context, spaceID int64, limit int) ([]Restaurant, error) {
	rows, err := s.db.QueryContext(ctx, `
		SELECT id, name, area, lat, lng FROM restaurants
		WHERE space_id = $1 AND english_of IS DISTINCT FROM name || E'\n' || area
		ORDER BY id DESC LIMIT $2`, spaceID, limit)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []Restaurant
	for rows.Next() {
		var r Restaurant
		if err := rows.Scan(&r.ID, &r.Name, &r.Area, &r.Lat, &r.Lng); err != nil {
			return nil, err
		}
		out = append(out, r)
	}
	return out, rows.Err()
}

// Englished saves a place's English name and area, looked up for of (its
// name and area then). One renamed since waits for the new name's turn.
func (s *Store) Englished(ctx context.Context, spaceID, id int64, of, name, area string) error {
	_, err := s.db.ExecContext(ctx, `
		UPDATE restaurants SET name_en = $4, area_en = $5, english_of = $3
		WHERE id = $1 AND space_id = $2 AND name || E'\n' || area = $3`, id, spaceID, of, name, area)
	return err
}
