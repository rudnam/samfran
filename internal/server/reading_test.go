package server_test

import (
	"context"
	"slices"
	"sync"
	"testing"
	"time"

	"github.com/rudnam/samfran/internal/config"
)

// fakePlaceReader reads the names it knows and records what it was asked.
type fakePlaceReader struct {
	mu    sync.Mutex
	asked [][]string
}

func (f *fakePlaceReader) Readings(_ context.Context, texts []string) (map[string]string, error) {
	f.mu.Lock()
	f.asked = append(f.asked, slices.Clone(texts))
	f.mu.Unlock()
	known := map[string]string{"松屋": "まつや", "浜松市": "はままつし", "吉野家": "よしのや", "東京": "Tokyo"}
	out := map[string]string{}
	for _, t := range texts {
		if r, ok := known[t]; ok {
			out[t] = r
		}
	}
	return out, nil
}

func (f *fakePlaceReader) all() []string {
	f.mu.Lock()
	defer f.mu.Unlock()
	var out []string
	for _, a := range f.asked {
		out = append(out, a...)
	}
	return out
}

func TestPlaceReadings(t *testing.T) {
	reader := &fakePlaceReader{}
	ts := newTestServer(t, func(c *config.Config) { c.PlaceReader = reader })
	alice := newClient(t, ts)
	alice.signup("alice@example.com")

	type place struct {
		ID          int64  `json:"id"`
		Name        string `json:"name"`
		Reading     string `json:"reading"`
		AreaReading string `json:"area_reading"`
	}
	var matsuya, kana, tokyo place
	alice.do("POST", "/api/restaurants", map[string]string{"name": "松屋", "area": "浜松市"}, &matsuya)
	alice.do("POST", "/api/restaurants", map[string]string{"name": "すきや", "area": "Station East"}, &kana)
	alice.do("POST", "/api/restaurants", map[string]string{"name": "東京"}, &tokyo)

	// Read in the background: wait for it.
	byID := func() map[int64]place {
		var list []place
		alice.do("GET", "/api/restaurants", nil, &list)
		out := map[int64]place{}
		for _, p := range list {
			out[p.ID] = p
		}
		return out
	}
	deadline := time.Now().Add(5 * time.Second)
	for byID()[matsuya.ID].AreaReading == "" && time.Now().Before(deadline) {
		time.Sleep(50 * time.Millisecond)
	}
	got := byID()
	if p := got[matsuya.ID]; p.Reading != "まつや" || p.AreaReading != "はままつし" {
		t.Errorf("松屋: %+v", p)
	}
	// No kanji: nothing to read, and Claude isn't asked about it.
	if p := got[kana.ID]; p.Reading != "" || p.AreaReading != "" {
		t.Errorf("すきや: %+v", p)
	}
	// Not a reading (not hiragana): dropped.
	if p := got[tokyo.ID]; p.Reading != "" {
		t.Errorf("東京: %+v", p)
	}
	for _, a := range reader.all() {
		if a == "すきや" || a == "Station East" || a == "" {
			t.Errorf("asked to read %q", a)
		}
	}

	// Renamed: the old reading goes, and the new name is read.
	alice.do("PATCH", "/api/restaurants/"+itoa(matsuya.ID), map[string]string{"name": "吉野家", "area": "浜松市"}, nil)
	if p := byID()[matsuya.ID]; p.Reading == "まつや" {
		t.Errorf("renamed, still read as before: %+v", p)
	}
	deadline = time.Now().Add(5 * time.Second)
	for byID()[matsuya.ID].Reading != "よしのや" && time.Now().Before(deadline) {
		time.Sleep(50 * time.Millisecond)
	}
	if p := byID()[matsuya.ID]; p.Reading != "よしのや" || p.AreaReading != "はままつし" {
		t.Errorf("renamed: %+v", p)
	}
}
