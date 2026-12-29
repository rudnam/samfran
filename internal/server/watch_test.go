package server_test

import (
	"bufio"
	"encoding/json"
	"fmt"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"github.com/rudnam/samfran/internal/config"
)

type watchPersonJSON struct {
	Name    string
	Me      bool
	Joined  bool
	Invited bool
	Ready   bool
	Why     string
}

type watchSessionJSON struct {
	Seq        int64
	VideoID    string `json:"video_id"`
	Title      string
	Channel    string
	Playing    bool
	Paused     bool
	Finished   bool
	PositionMS int64  `json:"position_ms"`
	StartedBy  string `json:"started_by"`
	People     []watchPersonJSON
	Did        *watchDidJSON
}

type watchDidJSON struct {
	Who     string
	Me      bool
	What    string
	VideoID string `json:"video_id"`
}

type watchItemJSON struct {
	ID      int64
	VideoID string `json:"video_id"`
	Title   string
	AddedBy string `json:"added_by"`
}

type watchStateJSON struct {
	Session *watchSessionJSON
	Queue   []watchItemJSON
	NowMS   int64 `json:"now_ms"`
}

// fakeYouTube answers oEmbed with a title made from the video's id.
func fakeYouTube(t *testing.T) *httptest.Server {
	ts := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		// The Data API, for finding a video by its title (internal/watch/find.go).
		if strings.HasSuffix(r.URL.Path, "/search") || strings.HasSuffix(r.URL.Path, "/videos") {
			if r.URL.Query().Get("key") != "test-key" {
				http.Error(w, "no key", http.StatusForbidden)
				return
			}
			if strings.HasSuffix(r.URL.Path, "/search") {
				fmt.Fprint(w, `{"items":[{"id":{"videoId":"bbbbbbbbbbb"}},{"id":{"videoId":"aaaaaaaaaaa"}}]}`)
				return
			}
			fmt.Fprint(w, `{"items":[
				{"id":"bbbbbbbbbbb","snippet":{"title":"Night trains of Japan (reupload)","channelTitle":"Someone"},"contentDetails":{"duration":"PT10M"}},
				{"id":"aaaaaaaaaaa","snippet":{"title":"Night Trains of Japan","channelTitle":"Rail Notes"},"contentDetails":{"duration":"PT10M0S"}}]}`)
			return
		}
		u := r.URL.Query().Get("url")
		id := u[strings.LastIndex(u, "=")+1:]
		if id == "privateVid1" {
			http.Error(w, "Unauthorized", http.StatusUnauthorized)
			return
		}
		json.NewEncoder(w).Encode(map[string]string{"title": "Video " + id, "author_name": "Channel"})
	}))
	t.Cleanup(ts.Close)
	return ts
}

// watchPair is Fran and Sam in one space, with phones, and a fake YouTube.
func watchPair(t *testing.T) (*client, *client, *fakePush, *httptest.Server) {
	t.Helper()
	fake := &fakePush{}
	yt := fakeYouTube(t)
	ts, _ := newTestServerDB(t, closed, func(c *config.Config) {
		c.Push = fake
		c.YouTubeOEmbedURL = yt.URL
		c.YouTubeAPIKey = "test-key"
		c.YouTubeAPIURL = yt.URL + "/youtube/v3"
		c.SignupEmails = append(c.SignupEmails, "other@example.com")
	})
	sam, fran := newClient(t, ts), newClient(t, ts)
	fran.signup("fran@example.com")
	fran.do("PUT", "/api/space/me", map[string]string{"name": "Fran"}, nil)
	fran.do("POST", "/api/space/invites", map[string]string{"email": "sam@example.com"}, nil)
	sam.signup("sam@example.com")
	sam.do("PUT", "/api/space/me", map[string]string{"name": "Sam"}, nil)
	for c, token := range map[*client]string{sam: "sam-phone", fran: "fran-phone"} {
		if code := c.do("PUT", "/api/push/token", map[string]string{"token": token}, nil); code != 204 {
			t.Fatalf("push token: %d", code)
		}
	}
	return fran, sam, fake, ts
}

// ids is the queue's video ids, in order.
func ids(q []watchItemJSON) string {
	out := make([]string, len(q))
	for i, it := range q {
		out[i] = it.VideoID
	}
	return strings.Join(out, " ")
}

func TestWatchFind(t *testing.T) {
	t.Parallel()
	fran, _, _, _ := watchPair(t)
	find := func(title, channel string, ms int64) (int, map[string]string) {
		var v map[string]string
		code := fran.do("POST", "/api/watch/find", map[string]any{"title": title, "channel": channel, "duration_ms": ms}, &v)
		return code, v
	}
	// Its title (as people would write it) and length: not the re-upload of the same length.
	if code, v := find("night trains of japan", "Rail Notes", 600_400); code != 200 || v["video_id"] != "aaaaaaaaaaa" || v["channel"] != "Rail Notes" {
		t.Fatalf("find: %d %v", code, v)
	}
	// YouTube showed the title translated: its channel and length.
	if code, v := find("日本の夜行列車", "Rail Notes", 599_000); code != 200 || v["video_id"] != "aaaaaaaaaaa" {
		t.Fatalf("translated: %d %v", code, v)
	}
	// Another length: never a guess.
	if code, _ := find("Night trains of Japan", "Rail Notes", 300_000); code != 404 {
		t.Fatalf("other length: %d", code)
	}
	// Neither its title nor its channel.
	if code, _ := find("日本の夜行列車", "Elsewhere", 600_000); code != 404 {
		t.Fatalf("unnamed: %d", code)
	}
	if code, _ := find("", "Rail Notes", 600_000); code != 400 {
		t.Fatalf("no title: %d", code)
	}
}

func TestWatchVideo(t *testing.T) {
	t.Parallel()
	fran, _, _, _ := watchPair(t)
	var v map[string]string
	if code := fran.do("GET", "/api/watch/video/aaaaaaaaaaa", nil, &v); code != 200 || v["title"] != "Video aaaaaaaaaaa" || v["channel"] != "Channel" {
		t.Fatalf("video: %d %v", code, v)
	}
	if code := fran.do("GET", "/api/watch/video/privateVid1", nil, &v); code != 200 || v["title"] != "" {
		t.Fatalf("private video: %d %v", code, v)
	}
	if code := fran.do("GET", "/api/watch/video/short", nil, nil); code != 400 {
		t.Fatalf("bad id: %d", code)
	}
}

func TestWatchQueue(t *testing.T) {
	t.Parallel()
	fran, sam, _, ts := watchPair(t)
	var st watchStateJSON
	for _, id := range []string{"aaaaaaaaaaa", "bbbbbbbbbbb", "privateVid1"} {
		if code := fran.do("POST", "/api/watch/queue", map[string]string{"video_id": id}, &st); code != 201 {
			t.Fatalf("add %s: %d", id, code)
		}
	}
	if code := fran.do("POST", "/api/watch/queue", map[string]string{"video_id": "https://youtu.be/x"}, nil); code != 400 {
		t.Errorf("add a link: %d, want 400", code)
	}
	sam.do("GET", "/api/watch", nil, &st)
	if st.Session != nil || len(st.Queue) != 3 || st.NowMS == 0 {
		t.Fatalf("state %+v", st)
	}
	first, private := st.Queue[0], st.Queue[2]
	if first.Title != "Video aaaaaaaaaaa" || first.AddedBy != "Fran" || private.Title != "" {
		t.Errorf("queue %+v", st.Queue)
	}
	// The last moves up twice: first.
	sam.do("POST", "/api/watch/queue/"+itoa(private.ID)+"/up", nil, &st)
	sam.do("POST", "/api/watch/queue/"+itoa(private.ID)+"/up", nil, &st)
	sam.do("POST", "/api/watch/queue/"+itoa(private.ID)+"/up", nil, &st)
	if ids(st.Queue) != "privateVid1 aaaaaaaaaaa bbbbbbbbbbb" {
		t.Errorf("after moving up: %s", ids(st.Queue))
	}
	if code := sam.do("DELETE", "/api/watch/queue/"+itoa(first.ID), nil, &st); code != 200 || ids(st.Queue) != "privateVid1 bbbbbbbbbbb" {
		t.Errorf("remove: %d %s", code, ids(st.Queue))
	}

	// Another space neither sees nor changes it.
	stranger := newClient(t, ts)
	stranger.signup("other@example.com")
	stranger.do("GET", "/api/watch", nil, &st)
	if len(st.Queue) != 0 {
		t.Errorf("another space sees %s", ids(st.Queue))
	}
	if code := stranger.do("DELETE", "/api/watch/queue/"+itoa(private.ID), nil, nil); code != 404 {
		t.Errorf("another space removes: %d, want 404", code)
	}
}

// Queueing a video tells the other person: with a push, or, when they're
// watching, through the session.
func TestWatchQueuedTold(t *testing.T) {
	t.Parallel()
	fran, sam, push, _ := watchPair(t)
	fran.do("POST", "/api/watch/queue", map[string]string{"video_id": "aaaaaaaaaaa"}, nil)
	if got := push.waitFor(t, "sam-phone", "watch_queued"); got["who"] != "Fran" || got["title"] != "Video aaaaaaaaaaa" || got["video_id"] != "aaaaaaaaaaa" {
		t.Errorf("push %v", got)
	}
	var st watchStateJSON
	fran.do("POST", "/api/watch/start", map[string]any{"video_id": "bbbbbbbbbbb"}, &st)
	sam.do("POST", "/api/watch/join", nil, nil)
	fran.do("POST", "/api/watch/queue", map[string]string{"video_id": "ccccccccccc"}, nil)
	sam.do("GET", "/api/watch", nil, &st)
	if d := st.Session.Did; d == nil || d.What != "queued" || d.Who != "Fran" || d.Me || d.VideoID != "ccccccccccc" {
		t.Errorf("did %+v", d)
	}
	push.mu.Lock()
	for _, p := range push.sent {
		if p.data["type"] == "watch_queued" {
			t.Errorf("pushed as well: %+v", p)
		}
	}
	push.mu.Unlock()

	seq := st.Session.Seq
	sam.do("POST", "/api/watch/ready", map[string]any{"seq": seq, "ready": true}, nil)
	sam.do("POST", "/api/watch/ready", map[string]any{"seq": seq, "ready": false, "why": "ad"}, nil)
	fran.do("GET", "/api/watch", nil, &st)
	if why := st.Session.People[1].Why; why != "ad" {
		t.Errorf("why %q, want ad", why)
	}
	if code := sam.do("POST", "/api/watch/ready", map[string]any{"seq": seq, "ready": false, "why": "asleep"}, nil); code != 400 {
		t.Errorf("another reason: %d, want 400", code)
	}
	sam.do("POST", "/api/watch/next", map[string]any{"seq": seq, "skipped": true}, nil)
	fran.do("GET", "/api/watch", nil, &st)
	if d := st.Session.Did; d.What != "skipped" || d.Who != "Sam" {
		t.Errorf("did %+v", d)
	}
}

func TestWatchTogether(t *testing.T) {
	t.Parallel()
	fran, sam, push, _ := watchPair(t)
	var st watchStateJSON
	if code := fran.do("POST", "/api/watch/start", map[string]any{"video_id": "aaaaaaaaaaa", "position_ms": 190_000}, &st); code != 200 {
		t.Fatalf("start: %d", code)
	}
	s := st.Session
	if s == nil || s.Title != "Video aaaaaaaaaaa" || s.StartedBy != "Fran" || s.Playing || s.PositionMS != 190_000 {
		t.Fatalf("session %+v", s)
	}
	if len(s.People) != 2 || !s.People[0].Me || !s.People[0].Joined || !s.People[1].Invited || s.People[1].Name != "Sam" {
		t.Errorf("people %+v", s.People)
	}
	invite := push.waitFor(t, "sam-phone", "watch_invite")
	if invite["who"] != "Fran" || invite["video_id"] != "aaaaaaaaaaa" || invite["position_ms"] != "190000" {
		t.Errorf("invite %v", invite)
	}
	seq := s.Seq

	// Fran is ready; it waits for Sam to join and be ready.
	fran.do("POST", "/api/watch/ready", map[string]any{"seq": seq, "ready": true}, &st)
	if st.Session.Playing {
		t.Error("plays before Sam joins")
	}
	if code := sam.do("POST", "/api/watch/ready", map[string]any{"seq": seq, "ready": true}, nil); code != 409 {
		t.Errorf("ready before joining: %d, want 409", code)
	}
	sam.do("POST", "/api/watch/join", nil, &st)
	sam.do("POST", "/api/watch/ready", map[string]any{"seq": seq, "ready": true}, &st)
	if !st.Session.Playing || st.Session.Paused {
		t.Fatalf("not playing once both are ready: %+v", st.Session)
	}

	// Sam pauses at 3:30; Fran sees it.
	sam.do("POST", "/api/watch/control", map[string]any{"seq": seq, "playing": false, "position_ms": 210_000}, nil)
	fran.do("GET", "/api/watch", nil, &st)
	if st.Session.Playing || !st.Session.Paused || st.Session.PositionMS != 210_000 {
		t.Errorf("after pausing: %+v", st.Session)
	}
	// A report about another video is refused.
	if code := fran.do("POST", "/api/watch/control", map[string]any{"seq": seq + 100, "playing": true, "position_ms": 0}, nil); code != 409 {
		t.Errorf("old video: %d, want 409", code)
	}
	fran.do("POST", "/api/watch/control", map[string]any{"seq": seq, "playing": true, "position_ms": 210_000}, &st)
	// Sam's phone buffers: both wait, where it was.
	sam.do("POST", "/api/watch/ready", map[string]any{"seq": seq, "ready": false}, &st)
	if st.Session.Playing || st.Session.Paused {
		t.Errorf("buffering: %+v", st.Session)
	}
	sam.do("POST", "/api/watch/ready", map[string]any{"seq": seq, "ready": true}, &st)
	if !st.Session.Playing {
		t.Errorf("ready again: %+v", st.Session)
	}

	// It ends with two queued: the next plays, once, from the start, waiting for both.
	fran.do("POST", "/api/watch/queue", map[string]string{"video_id": "bbbbbbbbbbb"}, nil)
	sam.do("POST", "/api/watch/queue", map[string]string{"video_id": "ccccccccccc"}, nil)
	fran.do("POST", "/api/watch/next", map[string]any{"seq": seq}, &st)
	sam.do("POST", "/api/watch/next", map[string]any{"seq": seq}, nil)
	sam.do("GET", "/api/watch", nil, &st)
	s = st.Session
	if s.VideoID != "bbbbbbbbbbb" || s.Seq == seq || s.Playing || s.PositionMS != 0 || ids(st.Queue) != "ccccccccccc" {
		t.Errorf("next: %+v, queue %s", s, ids(st.Queue))
	}
	// Played from the queue: it leaves it.
	fran.do("POST", "/api/watch/start", map[string]any{"queue_id": st.Queue[0].ID}, &st)
	if st.Session.VideoID != "ccccccccccc" || len(st.Queue) != 0 {
		t.Errorf("play from queue: %+v %s", st.Session, ids(st.Queue))
	}
	// Ends with nothing queued: finished, not playing.
	fran.do("POST", "/api/watch/next", map[string]any{"seq": st.Session.Seq}, &st)
	if !st.Session.Finished || st.Session.Playing {
		t.Errorf("end of the queue: %+v", st.Session)
	}

	// The last to leave ends it.
	fran.do("POST", "/api/watch/leave", nil, &st)
	if st.Session == nil || len(st.Session.People) != 1 {
		t.Errorf("Fran left: %+v", st.Session)
	}
	sam.do("POST", "/api/watch/leave", nil, &st)
	if st.Session != nil {
		t.Errorf("both left: %+v", st.Session)
	}
	if code := sam.do("POST", "/api/watch/join", nil, nil); code != 404 {
		t.Errorf("join nothing: %d, want 404", code)
	}
}

func TestWatchDecline(t *testing.T) {
	t.Parallel()
	fran, sam, _, _ := watchPair(t)
	var st watchStateJSON
	fran.do("POST", "/api/watch/start", map[string]any{"video_id": "aaaaaaaaaaa"}, &st)
	fran.do("POST", "/api/watch/ready", map[string]any{"seq": st.Session.Seq, "ready": true}, nil)
	sam.do("POST", "/api/watch/decline", nil, nil)
	fran.do("GET", "/api/watch", nil, &st)
	if !st.Session.Playing || len(st.Session.People) != 1 {
		t.Errorf("Sam said not now, Fran watches alone: %+v", st.Session)
	}
}

func TestWatchEvents(t *testing.T) {
	t.Parallel()
	fran, sam, _, _ := watchPair(t)
	req, _ := http.NewRequest("GET", sam.base+"/api/watch/events", nil)
	resp, err := sam.http.Do(req)
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()
	if ct := resp.Header.Get("Content-Type"); ct != "text/event-stream" {
		t.Fatalf("content type %q", ct)
	}
	events := make(chan watchStateJSON, 10)
	go func() {
		sc := bufio.NewScanner(resp.Body)
		for sc.Scan() {
			if data, ok := strings.CutPrefix(sc.Text(), "data: "); ok {
				var st watchStateJSON
				json.Unmarshal([]byte(data), &st)
				events <- st
			}
		}
		close(events)
	}()
	next := func() watchStateJSON {
		select {
		case st := <-events:
			return st
		case <-time.After(5 * time.Second):
			t.Fatal("no event")
		}
		return watchStateJSON{}
	}
	if st := next(); st.Session != nil {
		t.Errorf("first event %+v", st)
	}
	fran.do("POST", "/api/watch/start", map[string]any{"video_id": "aaaaaaaaaaa"}, nil)
	st := next()
	if st.Session == nil || st.Session.VideoID != "aaaaaaaaaaa" || st.Session.People[1].Me != true {
		t.Errorf("after start: %+v", st.Session)
	}
}
