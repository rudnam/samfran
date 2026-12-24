// Package watch is watching YouTube together: the two of you watch the same
// video in your own YouTube apps, and the Android app keeps them in step.
//
// The server keeps one session per space in memory (session.go): which video,
// whether it's playing, and where it was at a given moment, so each phone can
// work out where it should be now. A phone tells the server when its person
// plays, pauses or skips, and whether its YouTube has the video ready; the
// phones hear every change at once through a stream of server-sent events
// (GET /api/watch/events). Nothing waits on a phone that's slow: until
// everyone in the session is ready, the video stays paused for both.
//
// The queue, the videos you've lined up for later, is kept in the database
// (store.go), so it outlasts a session and a deploy. When a video ends, the
// next one in the queue starts on both phones.
//
// Starting a session invites the other person through internal/push. What one
// of you does (pauses, skips, queues a video), and why a phone isn't ready (an
// ad, loading), goes with the session, for the other's phone to say.
package watch

import (
	"context"
	"database/sql"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log/slog"
	"net/http"
	"net/url"
	"regexp"
	"strconv"
	"strings"
	"sync"
	"time"
	"unicode/utf8"

	"github.com/rudnam/samfran/internal/account"
	"github.com/rudnam/samfran/internal/db"
	"github.com/rudnam/samfran/internal/httpx"
	"github.com/rudnam/samfran/internal/space"
)

const (
	// InviteFor is how long an invitation waits for the other person: after
	// it, the one who started watches alone.
	InviteFor = 2 * time.Minute
	// maxQueue is how many videos a space can line up.
	maxQueue = 100
	// maxPosition is the furthest into a video a position can be (a day).
	maxPosition = 24 * 60 * 60 * 1000
	maxTitle    = 300
	// streamFor is how long one events stream stays open; the phone opens
	// another. heartbeat keeps proxies (Caddy, CloudFront) from closing it as idle.
	streamFor = 5 * time.Minute
	heartbeat = 15 * time.Second
)

var videoID = regexp.MustCompile(`^[A-Za-z0-9_-]{11}$`)

// Item is a video in the queue.
type Item struct {
	ID      int64  `json:"id"`
	VideoID string `json:"video_id"`
	Title   string `json:"title"`
	Channel string `json:"channel"`
	// AddedBy is the name of who queued it; "" if they've left.
	AddedBy   string    `json:"added_by"`
	CreatedAt time.Time `json:"created_at"`
}

// State is what GET /api/watch and each event carry.
type State struct {
	// Session is null while nobody is watching.
	Session *Session `json:"session"`
	Queue   []Item   `json:"queue"`
	// NowMS is the server's clock (Unix milliseconds), for the phone to
	// work out where a playing video is now.
	NowMS int64 `json:"now_ms"`
}

// Handler serves /api/watch.
type Handler struct {
	store  *Store
	spaces *space.Store
	hub    *hub
	client *http.Client
	// Notify, if set, reaches a person's phones (internal/push).
	Notify func(ctx context.Context, userID int64, data map[string]string)
	// OEmbedURL is where a video's title is looked up: YouTube's oEmbed
	// endpoint, which needs no key. Tests point it at a fake.
	OEmbedURL string
	// YouTubeAPIKey, when set, finds a video a phone's YouTube is playing
	// (find.go), for "Play for both"; YouTubeAPIURL is the Data API, which
	// tests point at a fake.
	YouTubeAPIKey string
	YouTubeAPIURL string
	now           func() time.Time
	// nextMu keeps two phones asking for the next video at once from both
	// taking one off the queue.
	nextMu sync.Mutex
}

func NewHandler(conn *sql.DB, spaces *space.Store) *Handler {
	h := &Handler{
		store:         NewStore(conn),
		spaces:        spaces,
		client:        &http.Client{Timeout: 5 * time.Second},
		OEmbedURL:     "https://www.youtube.com/oembed",
		YouTubeAPIURL: "https://www.googleapis.com/youtube/v3",
		now:           db.Now,
	}
	h.hub = newHub(h.now)
	return h
}

func (h *Handler) Register(mux *http.ServeMux, requireSpace func(http.Handler) http.Handler) {
	route := func(pattern string, f httpx.HandlerFunc) { mux.Handle(pattern, requireSpace(f)) }
	route("GET /api/watch", h.get)
	route("GET /api/watch/video/{id}", h.video)
	route("POST /api/watch/find", h.findVideo)
	mux.Handle("GET /api/watch/events", requireSpace(http.HandlerFunc(h.events)))
	route("POST /api/watch/start", h.start)
	route("POST /api/watch/join", h.join)
	route("POST /api/watch/decline", h.decline)
	route("POST /api/watch/leave", h.leave)
	route("POST /api/watch/control", h.control)
	route("POST /api/watch/ready", h.ready)
	route("POST /api/watch/next", h.next)
	route("POST /api/watch/queue", h.add)
	route("DELETE /api/watch/queue/{id}", h.remove)
	route("POST /api/watch/queue/{id}/up", h.up)
}

func me(r *http.Request) int64 { return account.UserFrom(r).ID }

// state is the space's session and queue as one person sees them.
func (h *Handler) state(ctx context.Context, spaceID, userID int64) (State, error) {
	queue, err := h.store.Queue(ctx, spaceID)
	if err != nil {
		return State{}, err
	}
	members, err := h.spaces.Members(ctx, spaceID, userID)
	if err != nil {
		return State{}, err
	}
	names := map[int64]string{}
	for _, m := range members {
		names[m.UserID] = space.DisplayName(m.Name, m.Email)
	}
	session, now := h.hub.viewNow(spaceID, userID, names)
	return State{Session: session, Queue: queue, NowMS: now.UnixMilli()}, nil
}

func (h *Handler) writeState(w http.ResponseWriter, r *http.Request) error {
	st, err := h.state(r.Context(), space.SpaceFrom(r), me(r))
	if err != nil {
		return err
	}
	httpx.WriteJSON(w, http.StatusOK, st)
	return nil
}

func (h *Handler) get(w http.ResponseWriter, r *http.Request) error { return h.writeState(w, r) }

// events streams the state as server-sent events: at once, then after every
// change, with a comment line every so often to keep the connection open.
func (h *Handler) events(w http.ResponseWriter, r *http.Request) {
	spaceID, userID := space.SpaceFrom(r), me(r)
	rc := http.NewResponseController(w)
	// Longer than cmd/server lets an ordinary answer take.
	_ = rc.SetWriteDeadline(h.now().Add(streamFor + time.Minute))
	changed, stop := h.hub.subscribe(spaceID)
	defer stop()
	w.Header().Set("Content-Type", "text/event-stream")
	w.Header().Set("Cache-Control", "no-store")
	// Caddy and nginx pass it through as it comes.
	w.Header().Set("X-Accel-Buffering", "no")
	w.WriteHeader(http.StatusOK)
	send := func() bool {
		st, err := h.state(r.Context(), spaceID, userID)
		if err != nil {
			if r.Context().Err() == nil {
				slog.ErrorContext(r.Context(), "watch events: state", "err", err)
			}
			return false
		}
		b, _ := json.Marshal(st)
		if _, err := fmt.Fprintf(w, "data: %s\n\n", b); err != nil {
			return false
		}
		return rc.Flush() == nil
	}
	if !send() {
		return
	}
	end := time.NewTimer(streamFor)
	defer end.Stop()
	tick := time.NewTicker(heartbeat)
	defer tick.Stop()
	for {
		select {
		case <-r.Context().Done():
			return
		case <-end.C:
			return
		case <-changed:
			if !send() {
				return
			}
		case <-tick.C:
			if _, err := fmt.Fprint(w, ": ping\n\n"); err != nil || rc.Flush() != nil {
				return
			}
		}
	}
}

// ---------- the session ----------

type startInput struct {
	// VideoID or QueueID (which plays it and takes it off the queue).
	VideoID    string `json:"video_id"`
	QueueID    int64  `json:"queue_id"`
	PositionMS int64  `json:"position_ms"`
}

// start plays a video for both of you: a new session, which invites the
// other person, or a new video in the session there is.
func (h *Handler) start(w http.ResponseWriter, r *http.Request) error {
	var in startInput
	if err := httpx.ReadJSON(w, r, httpx.MaxBody, &in); err != nil {
		return err
	}
	ctx, spaceID, userID := r.Context(), space.SpaceFrom(r), me(r)
	if in.PositionMS < 0 || in.PositionMS > maxPosition {
		return httpx.Errorf(http.StatusBadRequest, "position is out of range")
	}
	var v Video
	switch {
	case in.QueueID != 0:
		item, err := h.store.Take(ctx, spaceID, in.QueueID)
		if errors.Is(err, db.ErrNotFound) {
			return httpx.Errorf(http.StatusNotFound, "that video isn't in the queue any more")
		}
		if err != nil {
			return err
		}
		v = Video{ID: item.VideoID, Title: item.Title, Channel: item.Channel}
	case videoID.MatchString(in.VideoID):
		v = h.lookup(ctx, in.VideoID)
	default:
		return httpx.Errorf(http.StatusBadRequest, "that isn't a YouTube video")
	}
	partner, err := h.partner(ctx, spaceID, userID)
	if err != nil {
		return err
	}
	invite := h.hub.start(spaceID, userID, partner, v, in.PositionMS)
	if invite {
		h.invite(ctx, spaceID, userID, partner, v, in.PositionMS)
	}
	return h.writeState(w, r)
}

// partner is the space's other member, 0 while they haven't joined it.
func (h *Handler) partner(ctx context.Context, spaceID, userID int64) (int64, error) {
	members, err := h.spaces.Members(ctx, spaceID, userID)
	if err != nil {
		return 0, err
	}
	for _, m := range members {
		if m.UserID != userID {
			return m.UserID, nil
		}
	}
	return 0, nil
}

// name is what a member of the space is called.
func (h *Handler) name(ctx context.Context, spaceID, userID int64) (string, error) {
	members, err := h.spaces.Members(ctx, spaceID, userID)
	if err != nil {
		return "", err
	}
	for _, m := range members {
		if m.UserID == userID {
			return space.DisplayName(m.Name, m.Email), nil
		}
	}
	return "", nil
}

// invite asks the partner to join, and lets the one who started watch
// alone if they don't within InviteFor.
func (h *Handler) invite(ctx context.Context, spaceID, from, to int64, v Video, position int64) {
	if to == 0 {
		return
	}
	time.AfterFunc(InviteFor, func() { h.hub.expire(spaceID, to) })
	if h.Notify == nil {
		return
	}
	name, err := h.name(ctx, spaceID, from)
	if err != nil {
		slog.WarnContext(ctx, "watch: who invites", "err", err)
	}
	h.Notify(ctx, to, map[string]string{
		"type":        "watch_invite",
		"who":         name,
		"title":       v.Title,
		"video_id":    v.ID,
		"position_ms": strconv.FormatInt(position, 10),
	})
}

func (h *Handler) join(w http.ResponseWriter, r *http.Request) error {
	if !h.hub.join(space.SpaceFrom(r), me(r)) {
		return httpx.Errorf(http.StatusNotFound, "nobody is watching just now")
	}
	return h.writeState(w, r)
}

func (h *Handler) decline(w http.ResponseWriter, r *http.Request) error {
	h.hub.decline(space.SpaceFrom(r), me(r))
	return h.writeState(w, r)
}

func (h *Handler) leave(w http.ResponseWriter, r *http.Request) error {
	h.hub.leave(space.SpaceFrom(r), me(r))
	return h.writeState(w, r)
}

// control is the person playing, pausing or skipping in their YouTube.
func (h *Handler) control(w http.ResponseWriter, r *http.Request) error {
	var in struct {
		Seq        int64 `json:"seq"`
		Playing    bool  `json:"playing"`
		PositionMS int64 `json:"position_ms"`
	}
	if err := httpx.ReadJSON(w, r, httpx.MaxBody, &in); err != nil {
		return err
	}
	if in.PositionMS < 0 || in.PositionMS > maxPosition {
		return httpx.Errorf(http.StatusBadRequest, "position is out of range")
	}
	if err := h.hub.control(space.SpaceFrom(r), me(r), in.Seq, in.Playing, in.PositionMS); err != nil {
		return err
	}
	return h.writeState(w, r)
}

// ready is whether this phone's YouTube has the video loaded and can play.
func (h *Handler) ready(w http.ResponseWriter, r *http.Request) error {
	var in struct {
		Seq   int64  `json:"seq"`
		Ready bool   `json:"ready"`
		Why   string `json:"why"`
	}
	if err := httpx.ReadJSON(w, r, httpx.MaxBody, &in); err != nil {
		return err
	}
	switch {
	case in.Ready:
		in.Why = ""
	case in.Why == "":
		in.Why = WhyLoading
	case in.Why != WhyLoading && in.Why != WhyAd && in.Why != WhyElsewhere:
		return httpx.Errorf(http.StatusBadRequest, "why must be loading, ad or elsewhere")
	}
	if err := h.hub.ready(space.SpaceFrom(r), me(r), in.Seq, in.Ready, in.Why); err != nil {
		return err
	}
	return h.writeState(w, r)
}

// next moves the session on to the next video in the queue: the video seq
// ended, or someone skipped it. Both phones may ask when it ends; only the
// first moves it on.
func (h *Handler) next(w http.ResponseWriter, r *http.Request) error {
	var in struct {
		Seq     int64 `json:"seq"`
		Skipped bool  `json:"skipped"`
	}
	if err := httpx.ReadJSON(w, r, httpx.MaxBody, &in); err != nil {
		return err
	}
	ctx, spaceID := r.Context(), space.SpaceFrom(r)
	h.nextMu.Lock()
	defer h.nextMu.Unlock()
	if in.Seq == 0 || h.hub.seq(spaceID) != in.Seq {
		return h.writeState(w, r) // moved on already, or no session
	}
	taken, err := h.store.TakeFirst(ctx, spaceID)
	if errors.Is(err, db.ErrNotFound) {
		h.hub.finished(spaceID, in.Seq)
		return h.writeState(w, r)
	}
	if err != nil {
		return err
	}
	var skippedBy int64
	if in.Skipped {
		skippedBy = me(r)
	}
	if !h.hub.advance(spaceID, in.Seq, Video{ID: taken.VideoID, Title: taken.Title, Channel: taken.Channel}, skippedBy) {
		// The session ended or moved on meanwhile: the video goes back.
		if err := h.store.Restore(ctx, spaceID, taken); err != nil {
			return err
		}
		h.hub.changed(spaceID)
	}
	return h.writeState(w, r)
}

// video answers a video's title and channel, for the phone to name a video
// shared from YouTube before it's watched or queued. Both are "" when YouTube
// doesn't say (a private video).
func (h *Handler) video(w http.ResponseWriter, r *http.Request) error {
	id := r.PathValue("id")
	if !videoID.MatchString(id) {
		return httpx.Errorf(http.StatusBadRequest, "that isn't a YouTube video")
	}
	v := h.lookup(r.Context(), id)
	httpx.WriteJSON(w, http.StatusOK, map[string]string{"video_id": v.ID, "title": v.Title, "channel": v.Channel})
	return nil
}

// findVideo finds the video a phone's YouTube is playing, from its title,
// channel and length: {video_id, title, channel}, 404 when nothing matches
// closely enough, 503 without YOUTUBE_API_KEY.
func (h *Handler) findVideo(w http.ResponseWriter, r *http.Request) error {
	if h.YouTubeAPIKey == "" {
		return httpx.Errorf(http.StatusServiceUnavailable, "finding videos isn't set up")
	}
	var in struct {
		Title      string `json:"title"`
		Channel    string `json:"channel"`
		DurationMS int64  `json:"duration_ms"`
	}
	if err := httpx.ReadJSON(w, r, httpx.MaxBody, &in); err != nil {
		return err
	}
	in.Title, in.Channel = clip(in.Title), clip(in.Channel)
	if in.Title == "" {
		return httpx.Errorf(http.StatusBadRequest, "a title is needed")
	}
	v, ok, err := h.find(r.Context(), in.Title, in.Channel, in.DurationMS)
	if err != nil {
		return err
	}
	if !ok {
		return httpx.Errorf(http.StatusNotFound, "couldn't find that video")
	}
	httpx.WriteJSON(w, http.StatusOK, map[string]string{"video_id": v.ID, "title": v.Title, "channel": v.Channel})
	return nil
}

// ---------- the queue ----------

func (h *Handler) add(w http.ResponseWriter, r *http.Request) error {
	var in struct {
		VideoID string `json:"video_id"`
	}
	if err := httpx.ReadJSON(w, r, httpx.MaxBody, &in); err != nil {
		return err
	}
	if !videoID.MatchString(in.VideoID) {
		return httpx.Errorf(http.StatusBadRequest, "that isn't a YouTube video")
	}
	ctx, spaceID := r.Context(), space.SpaceFrom(r)
	n, err := h.store.Count(ctx, spaceID)
	if err != nil {
		return err
	}
	if n >= maxQueue {
		return httpx.Errorf(http.StatusConflict, "the queue is full")
	}
	// Before the write: it asks YouTube.
	v := h.lookup(ctx, in.VideoID)
	if err := h.store.Add(ctx, spaceID, me(r), v); err != nil {
		return err
	}
	if err := h.tellQueued(ctx, spaceID, me(r), v); err != nil {
		// It's queued all the same: the other person sees it when they look.
		slog.WarnContext(ctx, "watch: telling of a queued video", "err", err)
	}
	h.hub.changed(spaceID)
	st, err := h.state(ctx, spaceID, me(r))
	if err != nil {
		return err
	}
	httpx.WriteJSON(w, http.StatusCreated, st)
	return nil
}

// tellQueued tells the other person of a video from has queued: through the
// session when they're in it (their phone says so over YouTube), or else
// with a push.
func (h *Handler) tellQueued(ctx context.Context, spaceID, from int64, v Video) error {
	partner, err := h.partner(ctx, spaceID, from)
	if err != nil || partner == 0 {
		return err
	}
	if h.hub.queued(spaceID, from, partner, v) || h.Notify == nil {
		return nil
	}
	name, err := h.name(ctx, spaceID, from)
	if err != nil {
		return err
	}
	h.Notify(ctx, partner, map[string]string{
		"type":     "watch_queued",
		"who":      name,
		"title":    v.Title,
		"video_id": v.ID,
	})
	return nil
}

func pathID(r *http.Request) (int64, error) {
	id, err := strconv.ParseInt(r.PathValue("id"), 10, 64)
	if err != nil {
		return 0, httpx.Errorf(http.StatusNotFound, "not found")
	}
	return id, nil
}

func (h *Handler) remove(w http.ResponseWriter, r *http.Request) error {
	id, err := pathID(r)
	if err != nil {
		return err
	}
	spaceID := space.SpaceFrom(r)
	if _, err := h.store.Take(r.Context(), spaceID, id); errors.Is(err, db.ErrNotFound) {
		return httpx.Errorf(http.StatusNotFound, "not found")
	} else if err != nil {
		return err
	}
	h.hub.changed(spaceID)
	return h.writeState(w, r)
}

func (h *Handler) up(w http.ResponseWriter, r *http.Request) error {
	id, err := pathID(r)
	if err != nil {
		return err
	}
	spaceID := space.SpaceFrom(r)
	if err := h.store.Up(r.Context(), spaceID, id); errors.Is(err, db.ErrNotFound) {
		return httpx.Errorf(http.StatusNotFound, "not found")
	} else if err != nil {
		return err
	}
	h.hub.changed(spaceID)
	return h.writeState(w, r)
}

// ---------- YouTube ----------

// Video is a YouTube video: its id and, when YouTube said, its title and channel.
type Video struct {
	ID      string
	Title   string
	Channel string
}

// lookup asks YouTube's oEmbed for a video's title and channel. A video it
// can't tell about (private, or YouTube unreachable) keeps only its id: the
// apps call it a YouTube video.
func (h *Handler) lookup(ctx context.Context, id string) Video {
	v := Video{ID: id}
	q := url.Values{"format": {"json"}, "url": {"https://www.youtube.com/watch?v=" + id}}
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, h.OEmbedURL+"?"+q.Encode(), nil)
	if err != nil {
		return v
	}
	resp, err := h.client.Do(req)
	if err != nil {
		slog.WarnContext(ctx, "watch: oembed", "err", err)
		return v
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return v
	}
	var body struct {
		Title  string `json:"title"`
		Author string `json:"author_name"`
	}
	if json.NewDecoder(io.LimitReader(resp.Body, 64<<10)).Decode(&body) != nil {
		return v
	}
	v.Title = clip(body.Title)
	v.Channel = clip(body.Author)
	return v
}

func clip(s string) string {
	s = strings.TrimSpace(s)
	if !utf8.ValidString(s) {
		return ""
	}
	if utf8.RuneCountInString(s) > maxTitle {
		s = string([]rune(s)[:maxTitle])
	}
	return s
}
