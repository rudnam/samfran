package watch

import (
	"net/http"
	"sort"
	"sync"
	"time"

	"github.com/rudnam/samfran/internal/httpx"
)

// staleAfter is how long a session nobody has touched is kept.
const staleAfter = 12 * time.Hour

// Session is what's playing for the two of you, as one of you sees it.
type Session struct {
	// Seq names the video of the session: it changes whenever the video
	// does, and a phone's report about another video is refused.
	Seq int64 `json:"seq"`
	// Rev changes with every change.
	Rev     int64  `json:"rev"`
	VideoID string `json:"video_id"`
	Title   string `json:"title"`
	Channel string `json:"channel"`
	// Playing: the video is moving, PositionMS was where it was at AtMS
	// (server time, Unix milliseconds). Otherwise it's still at PositionMS.
	Playing    bool  `json:"playing"`
	PositionMS int64 `json:"position_ms"`
	AtMS       int64 `json:"at_ms"`
	// Paused: someone paused it. Not playing and not paused means it's
	// waiting for someone (People) to be ready.
	Paused bool `json:"paused"`
	// Finished: the video ended with nothing queued after it.
	Finished  bool     `json:"finished"`
	StartedBy string   `json:"started_by"`
	People    []Person `json:"people"`
}

// Person is someone in the session, or invited to it.
type Person struct {
	Name string `json:"name"`
	Me   bool   `json:"me"`
	// Joined, or still Invited (InviteFor at most).
	Joined  bool `json:"joined"`
	Invited bool `json:"invited"`
	// Ready: their YouTube has the video loaded.
	Ready bool `json:"ready"`
}

type member struct {
	joined, invited, ready bool
	invitedAt              time.Time
	since                  time.Time // when they joined or were invited, for the order
	unreadyAt              time.Time // when they last weren't ready
	// skipped: not ready for StuckFor when someone played it, so not waited
	// for (their phone can't keep up) until they're ready again.
	skipped bool
}

// StuckFor is how long a phone that isn't ready is waited for before playing
// it (pressing play) goes ahead without it.
const StuckFor = 15 * time.Second

type session struct {
	seq, rev  int64
	video     Video
	paused    bool // someone paused it
	finished  bool
	moving    bool      // playing now: not paused, and everyone ready
	position  int64     // ms into the video at `at`
	at        time.Time // when it was at position
	startedBy int64
	members   map[int64]*member
	touched   time.Time
}

// current is where the video is at now.
func (s *session) current(now time.Time) int64 {
	if !s.moving {
		return s.position
	}
	return s.position + now.Sub(s.at).Milliseconds()
}

// settle works out whether the video moves now, keeping where it is.
func (s *session) settle(now time.Time) {
	everyone := true
	for _, m := range s.members {
		if m.invited || (m.joined && !m.ready && !m.skipped) {
			everyone = false
		}
	}
	moving := !s.paused && !s.finished && everyone
	if moving != s.moving {
		s.position = s.current(now)
		s.at = now
		s.moving = moving
	}
	s.rev++
	s.touched = now
}

// hub keeps each space's session, and who's listening for changes.
type hub struct {
	mu        sync.Mutex
	now       func() time.Time
	sessions  map[int64]*session
	listeners map[int64]map[chan struct{}]struct{}
	lastSeq   int64
}

func newHub(now func() time.Time) *hub {
	return &hub{now: now, sessions: map[int64]*session{}, listeners: map[int64]map[chan struct{}]struct{}{}}
}

// get is the space's session, nil if none (or it's gone stale). Hold mu.
func (h *hub) get(spaceID int64) *session {
	s := h.sessions[spaceID]
	if s != nil && h.now().Sub(s.touched) > staleAfter {
		delete(h.sessions, spaceID)
		return nil
	}
	return s
}

// notify tells everyone listening to the space that something changed. Hold mu.
func (h *hub) notify(spaceID int64) {
	for c := range h.listeners[spaceID] {
		select {
		case c <- struct{}{}:
		default: // already told, not yet sent
		}
	}
}

func (h *hub) changed(spaceID int64) {
	h.mu.Lock()
	defer h.mu.Unlock()
	h.notify(spaceID)
}

func (h *hub) subscribe(spaceID int64) (<-chan struct{}, func()) {
	h.mu.Lock()
	defer h.mu.Unlock()
	c := make(chan struct{}, 1)
	if h.listeners[spaceID] == nil {
		h.listeners[spaceID] = map[chan struct{}]struct{}{}
	}
	h.listeners[spaceID][c] = struct{}{}
	return c, func() {
		h.mu.Lock()
		defer h.mu.Unlock()
		delete(h.listeners[spaceID], c)
		if len(h.listeners[spaceID]) == 0 {
			delete(h.listeners, spaceID)
		}
	}
}

// play puts video v on at position, waiting for everyone in it to be ready. Hold mu.
func (h *hub) play(s *session, v Video, position int64, now time.Time) {
	h.lastSeq++
	s.seq = h.lastSeq
	s.video = v
	s.position, s.at, s.moving = position, now, false
	s.paused, s.finished = false, false
	for _, m := range s.members {
		m.ready, m.skipped, m.unreadyAt = false, false, now
	}
}

// start plays a video in the space's session, making one if there's none.
// It reports whether the partner should be invited: they aren't in it yet.
func (h *hub) start(spaceID, userID, partner int64, v Video, position int64) (invite bool) {
	h.mu.Lock()
	defer h.mu.Unlock()
	now := h.now()
	s := h.get(spaceID)
	if s == nil {
		s = &session{startedBy: userID, members: map[int64]*member{}}
		h.sessions[spaceID] = s
	}
	if m := s.members[userID]; m == nil || !m.joined {
		s.members[userID] = &member{joined: true, since: now, unreadyAt: now}
	}
	if partner != 0 {
		if m := s.members[partner]; m == nil || !m.joined {
			s.members[partner] = &member{invited: true, invitedAt: now, since: now}
			invite = true
		}
	}
	h.play(s, v, position, now)
	s.settle(now)
	h.notify(spaceID)
	return invite
}

// expire drops an invitation that has waited InviteFor.
func (h *hub) expire(spaceID, userID int64) {
	h.mu.Lock()
	defer h.mu.Unlock()
	now := h.now()
	s := h.get(spaceID)
	if s == nil {
		return
	}
	if m := s.members[userID]; m != nil && m.invited && now.Sub(m.invitedAt) >= InviteFor {
		delete(s.members, userID)
		s.settle(now)
		h.notify(spaceID)
	}
}

func (h *hub) join(spaceID, userID int64) bool {
	h.mu.Lock()
	defer h.mu.Unlock()
	now := h.now()
	s := h.get(spaceID)
	if s == nil {
		return false
	}
	m := s.members[userID]
	if m == nil {
		m = &member{since: now}
		s.members[userID] = m
	}
	m.joined, m.invited, m.ready = true, false, false
	m.skipped, m.unreadyAt = false, now
	s.settle(now)
	h.notify(spaceID)
	return true
}

func (h *hub) decline(spaceID, userID int64) {
	h.mu.Lock()
	defer h.mu.Unlock()
	s := h.get(spaceID)
	if s == nil {
		return
	}
	if m := s.members[userID]; m != nil && m.invited {
		delete(s.members, userID)
		s.settle(h.now())
		h.notify(spaceID)
	}
}

// leave takes someone out of the session; the last to leave ends it.
func (h *hub) leave(spaceID, userID int64) {
	h.mu.Lock()
	defer h.mu.Unlock()
	s := h.get(spaceID)
	if s == nil {
		return
	}
	delete(s.members, userID)
	joined := false
	for _, m := range s.members {
		joined = joined || m.joined
	}
	if joined {
		s.settle(h.now())
	} else {
		delete(h.sessions, spaceID)
	}
	h.notify(spaceID)
}

// member is the person's part in the session's video seq, or an error to answer with. Hold mu.
func (h *hub) member(spaceID, userID, seq int64) (*session, *member, error) {
	s := h.get(spaceID)
	if s == nil {
		return nil, nil, httpx.Errorf(http.StatusNotFound, "nobody is watching just now")
	}
	m := s.members[userID]
	if m == nil || !m.joined {
		return nil, nil, httpx.Errorf(http.StatusConflict, "join first")
	}
	if seq != s.seq {
		return nil, nil, httpx.Errorf(http.StatusConflict, "the video changed")
	}
	return s, m, nil
}

// control is someone playing, pausing or moving the video.
func (h *hub) control(spaceID, userID, seq int64, playing bool, position int64) error {
	h.mu.Lock()
	defer h.mu.Unlock()
	s, _, err := h.member(spaceID, userID, seq)
	if err != nil {
		return err
	}
	now := h.now()
	s.position, s.at = position, now
	s.paused, s.finished = !playing, false
	if playing {
		// A phone not ready for long can't keep up (it can't see its YouTube): play without it.
		for _, m := range s.members {
			if m.joined && !m.ready && now.Sub(m.unreadyAt) >= StuckFor {
				m.skipped = true
			}
		}
	}
	s.settle(now)
	h.notify(spaceID)
	return nil
}

func (h *hub) ready(spaceID, userID, seq int64, ready bool) error {
	h.mu.Lock()
	defer h.mu.Unlock()
	s, m, err := h.member(spaceID, userID, seq)
	if err != nil {
		return err
	}
	if m.ready == ready {
		return nil
	}
	now := h.now()
	m.ready = ready
	if ready {
		m.skipped = false
	} else {
		m.unreadyAt = now
	}
	s.settle(now)
	h.notify(spaceID)
	return nil
}

// seq is the session's video, 0 if there's no session.
func (h *hub) seq(spaceID int64) int64 {
	h.mu.Lock()
	defer h.mu.Unlock()
	if s := h.get(spaceID); s != nil {
		return s.seq
	}
	return 0
}

// advance plays v in place of video seq; false if the session moved on.
func (h *hub) advance(spaceID, seq int64, v Video) bool {
	h.mu.Lock()
	defer h.mu.Unlock()
	s := h.get(spaceID)
	if s == nil || s.seq != seq {
		return false
	}
	now := h.now()
	h.play(s, v, 0, now)
	s.settle(now)
	h.notify(spaceID)
	return true
}

// finished marks video seq as ended with nothing after it.
func (h *hub) finished(spaceID, seq int64) {
	h.mu.Lock()
	defer h.mu.Unlock()
	s := h.get(spaceID)
	if s == nil || s.seq != seq || s.finished {
		return
	}
	s.finished = true
	s.settle(h.now())
	h.notify(spaceID)
}

// view is the session as userID sees it; names are the members' names.
func (h *hub) view(spaceID, userID int64, names map[int64]string) *Session {
	h.mu.Lock()
	defer h.mu.Unlock()
	s := h.get(spaceID)
	if s == nil {
		return nil
	}
	out := &Session{
		Seq: s.seq, Rev: s.rev, VideoID: s.video.ID, Title: s.video.Title, Channel: s.video.Channel,
		Playing: s.moving, PositionMS: s.position, AtMS: s.at.UnixMilli(), Paused: s.paused, Finished: s.finished,
		StartedBy: names[s.startedBy], People: []Person{},
	}
	ids := make([]int64, 0, len(s.members))
	for id := range s.members {
		ids = append(ids, id)
	}
	sort.Slice(ids, func(i, j int) bool {
		a, b := s.members[ids[i]], s.members[ids[j]]
		return a.since.Before(b.since) || (a.since.Equal(b.since) && ids[i] < ids[j])
	})
	for _, id := range ids {
		m := s.members[id]
		out.People = append(out.People, Person{Name: names[id], Me: id == userID, Joined: m.joined, Invited: m.invited, Ready: m.ready})
	}
	return out
}
