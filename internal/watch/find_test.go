package watch

import (
	"context"
	"fmt"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

// A channel's videos can be the same length: only the one asked about counts.
func TestFindNeverGuesses(t *testing.T) {
	t.Parallel()
	yt := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if strings.HasSuffix(r.URL.Path, "/search") {
			fmt.Fprint(w, `{"items":[{"id":{"videoId":"episode0001"}},{"id":{"videoId":"episode0002"}},{"id":{"videoId":"special0001"}}]}`)
			return
		}
		fmt.Fprint(w, `{"items":[
			{"id":"episode0001","snippet":{"title":"Episode 1","channelTitle":"Rail Notes"},"contentDetails":{"duration":"PT10M1S"}},
			{"id":"episode0002","snippet":{"title":"Episode 2","channelTitle":"Rail Notes"},"contentDetails":{"duration":"PT10M"}},
			{"id":"special0001","snippet":{"title":"Special","channelTitle":"Rail Notes"},"contentDetails":{"duration":"PT20M"}}]}`)
	}))
	defer yt.Close()
	h := &Handler{client: yt.Client(), YouTubeAPIURL: yt.URL, YouTubeAPIKey: "test-key"}
	for _, c := range []struct {
		name, title, channel string
		ms                   int64
		want                 string // "" for none
	}{
		{"by title, not the first of its length", "Episode 2", "Rail Notes", 600_000, "episode0002"},
		{"by title and channel, length unknown", "Episode 2", "Rail Notes", 0, "episode0002"},
		{"translated title, one of that length", "特別編", "Rail Notes", 1_200_000, "special0001"},
		{"translated title, two of that length", "第2話", "Rail Notes", 600_000, ""},
		{"only its channel, length unknown", "第2話", "Rail Notes", 0, ""},
		{"only its title, length unknown", "Episode 2", "Someone", 0, ""},
	} {
		v, ok, err := h.find(context.Background(), c.title, c.channel, c.ms)
		if err != nil || ok != (c.want != "") || v.ID != c.want {
			t.Errorf("%s: got %q %v %v, want %q", c.name, v.ID, ok, err, c.want)
		}
	}
}
