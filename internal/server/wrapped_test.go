package server_test

import (
	"bytes"
	"net/http"
	"testing"
)

type wrappedJSON struct {
	Year       int `json:"year"`
	Places     int `json:"places"`
	Visits     int `json:"visits"`
	Days       int `json:"days"`
	Cities     int `json:"cities"`
	Categories []struct {
		Category string `json:"category"`
		Count    int    `json:"count"`
	} `json:"categories"`
	Months [12]int `json:"months"`
	Stops  []struct {
		Name string `json:"name"`
		On   string `json:"on"`
	} `json:"stops"`
	FarthestKm int      `json:"farthest_km"`
	Farthest   []string `json:"farthest"`
	BiggestDay *struct {
		On    string `json:"on"`
		Stops []struct {
			Name string `json:"name"`
		} `json:"stops"`
	} `json:"biggest_day"`
	Photos     int `json:"photos"`
	MostPhotos *struct {
		Name  string `json:"name"`
		Count int    `json:"count"`
	} `json:"most_photos"`
	Collage []struct {
		URL string `json:"url"`
	} `json:"collage"`
	Loved []struct {
		Name string `json:"name"`
	} `json:"loved"`
	Words []struct {
		Text  string `json:"text"`
		By    string `json:"by"`
		Place string `json:"place"`
	} `json:"words"`
	First *struct {
		Name string `json:"name"`
	} `json:"first"`
	Last *struct {
		Name string `json:"name"`
	} `json:"last"`
	Want  int      `json:"want"`
	Next  []string `json:"next"`
	Music *struct {
		URL     string `json:"url"`
		StartMs int    `json:"start_ms"`
		Version int64  `json:"version"`
		Mine    bool   `json:"mine"`
	} `json:"music"`
}

func (c *client) put(path, contentType string, body []byte) int {
	c.t.Helper()
	req, _ := http.NewRequest("PUT", c.base+path, bytes.NewReader(body))
	req.Header.Set("Content-Type", contentType)
	resp, err := c.http.Do(req)
	if err != nil {
		c.t.Fatal(err)
	}
	resp.Body.Close()
	return resp.StatusCode
}

func TestWrapped(t *testing.T) {
	t.Parallel()
	ts := newTestServer(t)
	fran, sam, other := newClient(t, ts), newClient(t, ts), newClient(t, ts)
	fran.signup("fran@example.com")
	fran.do("POST", "/api/space/invites", map[string]string{"email": "sam@example.com"}, nil)
	sam.signup("sam@example.com")
	other.signup("other@example.com")

	add := func(c *client, name, area, category string, lat, lng float64, on, note string) placeJSON {
		t.Helper()
		var p placeJSON
		if code := c.do("POST", "/api/places", map[string]any{"name": name, "area": area, "category": category, "lat": lat, "lng": lng,
			"visit": map[string]string{"visited_on": on, "note": note}}, &p); code != 201 {
			t.Fatalf("add %s: %d", name, code)
		}
		return p
	}
	castle := add(fran, "Osaka Castle", "大阪市 中央区", "culture", 34.687, 135.526, "2026-11-21", "")
	add(sam, "Dotonbori", "大阪市 中央区", "culture", 34.669, 135.501, "2026-11-21", "the lights!")
	zoo := add(fran, "Nonhoi Park", "豊橋市", "fun", 34.720, 137.432, "2026-04-26", "")
	rink := add(fran, "Ice rink", "新宿区", "fun", 35.680, 139.715, "2026-08-15", "")
	add(fran, "Last year's cafe", "浜松市 中央区", "eat", 34.70, 137.73, "2025-12-30", "not this year")
	fran.do("POST", "/api/places/"+itoa(zoo.ID)+"/visits", map[string]string{"visited_on": "2026-10-01"}, nil)
	fran.do("POST", "/api/places", map[string]string{"name": "Nabana no Sato"}, nil) // want to go
	sam.do("POST", "/api/places/"+itoa(castle.ID)+"/visits/"+itoa(castle.Visits[0].ID)+"/comments", map[string]string{"body": "lets try the bus next time!"}, nil)
	for _, c := range []*client{fran, sam} {
		c.do("PUT", "/api/places/"+itoa(zoo.ID)+"/rating", map[string]int{"stars": 5}, nil)
	}
	fran.do("PUT", "/api/places/"+itoa(rink.ID)+"/rating", map[string]int{"stars": 5}, nil)
	sam.do("PUT", "/api/places/"+itoa(rink.ID)+"/rating", map[string]int{"stars": 3}, nil)
	fran.do("PUT", "/api/places/"+itoa(castle.ID)+"/rating", map[string]int{"stars": 5}, nil) // only one rated it

	// A photo of the zoo, which makes it the most photographed.
	body, ct := photoForm(field("thumb", jpegOf(2000)), field("photo", jpegOf(5000)))
	if code := fran.send("/api/places/"+itoa(zoo.ID)+"/visits/"+itoa(zoo.Visits[0].ID)+"/photos", ct, body, nil, nil); code != 201 {
		t.Fatalf("photo: %d", code)
	}

	var w wrappedJSON
	if code := sam.do("GET", "/api/wrapped/2026", nil, &w); code != 200 {
		t.Fatalf("wrapped: %d", code)
	}
	if w.Year != 2026 || w.Places != 4 || w.Visits != 5 || w.Days != 4 || w.Cities != 3 || w.Photos != 1 {
		t.Errorf("counts: %+v", w)
	}
	if len(w.Categories) != 2 || w.Categories[0].Category != "culture" && w.Categories[0].Category != "fun" || w.Categories[0].Count != 2 {
		t.Errorf("categories: %+v", w.Categories)
	}
	if w.Months[3] != 1 || w.Months[7] != 1 || w.Months[9] != 1 || w.Months[10] != 2 {
		t.Errorf("months: %v", w.Months)
	}
	if len(w.Stops) != 5 || w.Stops[0].Name != "Nonhoi Park" || w.Stops[4].On != "2026-11-21" {
		t.Errorf("stops: %+v", w.Stops)
	}
	if w.FarthestKm < 390 || w.FarthestKm > 410 || len(w.Farthest) != 2 {
		t.Errorf("farthest: %d %v", w.FarthestKm, w.Farthest)
	}
	if w.BiggestDay == nil || w.BiggestDay.On != "2026-11-21" || len(w.BiggestDay.Stops) != 2 {
		t.Errorf("biggest day: %+v", w.BiggestDay)
	}
	if w.MostPhotos == nil || w.MostPhotos.Name != "Nonhoi Park" || len(w.Collage) != 1 {
		t.Errorf("photos: %+v %+v", w.MostPhotos, w.Collage)
	}
	if len(w.Loved) != 1 || w.Loved[0].Name != "Nonhoi Park" {
		t.Errorf("loved: %+v", w.Loved)
	}
	if len(w.Words) != 2 || w.Words[0].Text != "the lights!" || w.Words[0].By != "sam" || w.Words[1].By != "sam" || w.Words[1].Place != "Osaka Castle" {
		t.Errorf("words: %+v", w.Words)
	}
	if w.First == nil || w.First.Name != "Nonhoi Park" || w.Last == nil || w.Last.Name == "" {
		t.Errorf("first and last: %+v %+v", w.First, w.Last)
	}
	if w.Want != 1 || len(w.Next) != 1 || w.Next[0] != "Nabana no Sato" || w.Music != nil {
		t.Errorf("want and music: %d %v %+v", w.Want, w.Next, w.Music)
	}

	// Another space sees nothing of it.
	var none wrappedJSON
	if code := other.do("GET", "/api/wrapped/2026", nil, &none); code != 200 || none.Places != 0 || len(none.Stops) != 0 || none.First != nil {
		t.Errorf("other space: %d %+v", code, none)
	}
	if code := fran.do("GET", "/api/wrapped/abc", nil, nil); code != 404 {
		t.Errorf("bad year: %d", code)
	}

	// GET /api/wrapped lists every year with visits, newest first, scoped to the space.
	var yearsRes struct {
		Years []int `json:"years"`
	}
	if code := sam.do("GET", "/api/wrapped", nil, &yearsRes); code != 200 || len(yearsRes.Years) != 2 || yearsRes.Years[0] != 2026 || yearsRes.Years[1] != 2025 {
		t.Errorf("wrapped years: %d %+v", code, yearsRes)
	}
	if code := other.do("GET", "/api/wrapped", nil, &yearsRes); code != 200 || len(yearsRes.Years) != 0 {
		t.Errorf("other space years: %d %+v", code, yearsRes)
	}
}

func TestWrappedMusic(t *testing.T) {
	t.Parallel()
	ts := newTestServer(t)
	fran, sam, other := newClient(t, ts), newClient(t, ts), newClient(t, ts)
	fran.signup("fran@example.com")
	fran.do("POST", "/api/space/invites", map[string]string{"email": "sam@example.com"}, nil)
	sam.signup("sam@example.com")
	other.signup("other@example.com")

	// An MP3 of several parts, kept byte for byte.
	song := jpegOf(3*1024*1024 + 777)
	copy(song, "ID3\x04\x00")
	if code := fran.put("/api/wrapped/2026/music", "image/jpeg", jpegOf(1000)); code != 415 {
		t.Errorf("a picture as the song: %d, want 415", code)
	}
	if code := fran.put("/api/wrapped/2026/music?start=nope", "audio/mpeg", song); code != 400 {
		t.Errorf("bad start: %d, want 400", code)
	}
	if code := fran.put("/api/wrapped/2026/music?start=1:05.5", "audio/mpeg", song); code != 200 {
		t.Fatalf("upload: %d", code)
	}
	var w wrappedJSON
	sam.do("GET", "/api/wrapped/2026", nil, &w)
	if w.Music == nil || w.Music.URL != "/api/wrapped/2026/music" || w.Music.StartMs != 65500 || w.Music.Version == 0 {
		t.Fatalf("music: %+v", w.Music)
	}
	// Only the one who uploaded it may look before New Year's Day (the app reads this).
	if w.Music.Mine {
		t.Error("sam's answer says the song is hers")
	}
	var mine wrappedJSON
	fran.do("GET", "/api/wrapped/2026", nil, &mine)
	if mine.Music == nil || !mine.Music.Mine {
		t.Errorf("fran's answer: %+v", mine.Music)
	}
	code, h, got := sam.getBytes(w.Music.URL)
	if code != 200 || !bytes.Equal(got, song) || h.Get("Content-Type") != "audio/mpeg" {
		t.Fatalf("download: %d %d bytes %v", code, len(got), h)
	}
	if code, _, _ := other.getBytes(w.Music.URL); code != 404 {
		t.Errorf("another space's song: %d, want 404", code)
	}

	var m struct {
		StartMs int `json:"start_ms"`
	}
	if code := sam.do("PATCH", "/api/wrapped/2026/music", map[string]int{"start_ms": 30000}, &m); code != 200 || m.StartMs != 30000 {
		t.Errorf("move start: %d %+v", code, m)
	}
	if code := other.do("PATCH", "/api/wrapped/2026/music", map[string]int{"start_ms": 1}, nil); code != 404 {
		t.Errorf("another space moves it: %d, want 404", code)
	}
	if code := fran.do("DELETE", "/api/wrapped/2026/music", nil, nil); code != 204 {
		t.Errorf("delete: %d", code)
	}
	if code, _, _ := sam.getBytes(w.Music.URL); code != 404 {
		t.Errorf("after delete: %d, want 404", code)
	}
}

// A note is its writer's in the recap, whoever logged the visit; changing it
// later doesn't make it someone else's.
func TestWrappedNoteWriter(t *testing.T) {
	t.Parallel()
	ts := newTestServer(t)
	fran, sam := newClient(t, ts), newClient(t, ts)
	fran.signup("fran@example.com")
	fran.do("POST", "/api/space/invites", map[string]string{"email": "sam@example.com"}, nil)
	sam.signup("sam@example.com")
	var p placeJSON
	if code := fran.do("POST", "/api/places", map[string]any{"name": "Nonhoi Park", "visit": map[string]string{"visited_on": "2026-04-26"}}, &p); code != 201 {
		t.Fatalf("add: %d", code)
	}
	visit := "/api/places/" + itoa(p.ID) + "/visits/" + itoa(p.Visits[0].ID)
	for _, step := range []struct {
		by         *client
		note, want string
	}{
		{sam, "the penguins!", "sam"},
		{fran, "the penguins!!", "sam"},
		{fran, "", ""},
		{fran, "so many bears", "fran"},
	} {
		if code := step.by.do("PATCH", visit, map[string]string{"note": step.note}, nil); code != 200 {
			t.Fatalf("note %q: %d", step.note, code)
		}
		var w wrappedJSON
		fran.do("GET", "/api/wrapped/2026", nil, &w)
		if step.note == "" {
			if len(w.Words) != 0 {
				t.Errorf("words after the note went: %+v", w.Words)
			}
			continue
		}
		if len(w.Words) != 1 || w.Words[0].Text != step.note || w.Words[0].By != step.want {
			t.Errorf("note %q: %+v, want by %s", step.note, w.Words, step.want)
		}
	}
}
