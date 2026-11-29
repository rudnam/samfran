package restaurant

import (
	"context"
	"net/http"
	"net/http/httptest"
	"testing"
)

func TestEnglish(t *testing.T) {
	google := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		var body struct {
			TextQuery    string
			LanguageCode string
		}
		decodeBody(r, &body)
		if r.URL.Path != "/places:searchText" || body.LanguageCode != "en" {
			http.NotFound(w, r)
			return
		}
		switch body.TextQuery {
		case "松屋 浜松市 中央区":
			w.Write([]byte(`{"places":[{"displayName":{"text":"Matsuya"},"location":{"latitude":34.70,"longitude":137.73},
				"addressComponents":[{"longText":"Hamamatsu","types":["locality"]},{"longText":"Chuo Ward","types":["sublocality_level_1"]}]}]}`))
		case "まるや":
			// No English: Google gives the Japanese.
			w.Write([]byte(`{"places":[{"displayName":{"text":"まるや"},"location":{"latitude":34.70,"longitude":137.73}}]}`))
		case "broken":
			http.Error(w, "{}", http.StatusInternalServerError)
		default:
			w.Write([]byte(`{}`))
		}
	}))
	defer google.Close()
	h := NewHandler(nil)
	h.UseGoogle("key", google.URL+"/")
	ctx := context.Background()

	name, area, err := h.google.english(ctx, Restaurant{Name: "松屋", Area: "浜松市 中央区"})
	if err != nil || name != "Matsuya" || area != "Hamamatsu Chuo Ward" {
		t.Errorf("松屋: %q %q %v", name, area, err)
	}
	// Known to be elsewhere: someone else's.
	far, lng := 35.68, 139.76
	if name, _, _ := h.google.english(ctx, Restaurant{Name: "松屋", Area: "浜松市 中央区", Lat: &far, Lng: &lng}); name != "" {
		t.Errorf("far away: %q", name)
	}
	if name, area, err := h.google.english(ctx, Restaurant{Name: "まるや"}); name != "" || area != "" || err != nil {
		t.Errorf("no English: %q %q %v", name, area, err)
	}
	if name, _, err := h.google.english(ctx, Restaurant{Name: "どこにもない"}); name != "" || err != nil {
		t.Errorf("not found: %q %v", name, err)
	}
	if _, _, err := h.google.english(ctx, Restaurant{Name: "broken"}); err == nil {
		t.Error("Google failing: no error")
	}
}
