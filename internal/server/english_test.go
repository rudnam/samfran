package server_test

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"testing"
	"time"

	"github.com/rudnam/samfran/internal/config"
)

func TestPlaceEnglishNames(t *testing.T) {
	google := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		var body struct {
			TextQuery    string
			LanguageCode string
		}
		_ = json.NewDecoder(r.Body).Decode(&body)
		english := map[string]string{"松屋 浜松市": "Matsuya", "吉野家 浜松市": "Yoshinoya"}
		if n, ok := english[body.TextQuery]; ok && body.LanguageCode == "en" {
			w.Write([]byte(`{"places":[{"displayName":{"text":"` + n + `"},"location":{"latitude":34.7,"longitude":137.73},
				"addressComponents":[{"longText":"Hamamatsu","types":["locality"]}]}]}`))
			return
		}
		w.Write([]byte(`{}`))
	}))
	defer google.Close()
	ts := newTestServer(t, func(c *config.Config) {
		c.LocatePlaces, c.GooglePlacesAPIKey, c.GooglePlacesURL = true, "key", google.URL+"/"
	})
	alice := newClient(t, ts)
	alice.signup("alice@example.com")

	type place struct {
		ID     int64  `json:"id"`
		NameEn string `json:"name_en"`
		AreaEn string `json:"area_en"`
	}
	var p place
	alice.do("POST", "/api/restaurants", map[string]string{"name": "松屋", "area": "浜松市"}, &p)
	get := func() place {
		var got place
		alice.do("GET", "/api/restaurants/"+itoa(p.ID), nil, &got)
		return got
	}
	// Looked up in the background: wait for it.
	waitFor := func(name string) place {
		deadline := time.Now().Add(5 * time.Second)
		for get().NameEn != name && time.Now().Before(deadline) {
			time.Sleep(50 * time.Millisecond)
		}
		return get()
	}
	if got := waitFor("Matsuya"); got.NameEn != "Matsuya" || got.AreaEn != "Hamamatsu" {
		t.Errorf("added: %+v", got)
	}
	// Renamed: the old English goes at once, and the new name's is looked up.
	alice.do("PATCH", "/api/restaurants/"+itoa(p.ID), map[string]string{"name": "吉野家"}, nil)
	if got := get(); got.NameEn == "Matsuya" {
		t.Errorf("renamed, still the old English: %+v", got)
	}
	if got := waitFor("Yoshinoya"); got.NameEn != "Yoshinoya" || got.AreaEn != "Hamamatsu" {
		t.Errorf("renamed: %+v", got)
	}
}
