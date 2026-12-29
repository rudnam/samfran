package watch

import (
	"testing"
	"time"
)

// A phone that can't get ready holds the session up only for StuckFor:
// pressing play after that plays it for the others.
func TestStuckPhoneIsNotWaitedForever(t *testing.T) {
	t.Parallel()
	now := time.Date(2026, 12, 21, 21, 0, 0, 0, time.UTC)
	h := newHub(func() time.Time { return now })
	const space, fran, sam = 1, 10, 20
	h.start(space, fran, sam, Video{ID: "abcdefghijk"}, 0)
	h.join(space, sam)
	s := h.get(space)
	seq := s.seq
	if err := h.ready(space, sam, seq, true, ""); err != nil {
		t.Fatal(err)
	}
	// Fran's phone never says it's ready. Sam plays: still waiting for it.
	now = now.Add(5 * time.Second)
	if err := h.control(space, sam, seq, true, 0); err != nil {
		t.Fatal(err)
	}
	if s.moving {
		t.Fatal("played without Fran before StuckFor")
	}
	// Long after: playing goes ahead without it.
	now = now.Add(StuckFor)
	if err := h.control(space, sam, seq, true, 0); err != nil {
		t.Fatal(err)
	}
	if !s.moving {
		t.Fatal("still waiting for a phone stuck for StuckFor")
	}
	// Once ready, it's waited for again: loading again stops the others.
	if err := h.ready(space, fran, seq, true, ""); err != nil {
		t.Fatal(err)
	}
	if err := h.ready(space, fran, seq, false, WhyLoading); err != nil {
		t.Fatal(err)
	}
	if s.moving {
		t.Fatal("not waiting for Fran's phone loading again")
	}
}

// What one of you does is kept for the other's phone to say: moves in a row
// as one, and nothing for phones a little out of step or pressing play.
func TestDid(t *testing.T) {
	t.Parallel()
	now := time.Date(2026, 12, 23, 21, 0, 0, 0, time.UTC)
	h := newHub(func() time.Time { return now })
	const space, fran, sam = 1, 10, 20
	names := map[int64]string{fran: "Fran", sam: "Sam"}
	did := func() Did {
		t.Helper()
		d := h.view(space, fran, names).Did
		if d == nil {
			t.Fatal("nothing done")
		}
		return *d
	}
	must := func(err error) {
		t.Helper()
		if err != nil {
			t.Fatal(err)
		}
	}
	h.start(space, fran, sam, Video{ID: "abcdefghijk"}, 0)
	if h.view(space, fran, names).Did != nil {
		t.Error("starting the session counts as something to say")
	}
	if h.queued(space, fran, sam, Video{ID: "bbbbbbbbbbb"}) {
		t.Error("Sam hasn't joined, so can't be told through the session")
	}
	h.join(space, sam)
	if d := did(); d.What != DidJoined || d.Who != "Sam" || d.Me {
		t.Errorf("joined: %+v", d)
	}
	seq := h.get(space).seq
	if p := h.view(space, fran, names).People[1]; p.Why != WhyLoading {
		t.Errorf("a phone that just joined: %+v", p)
	}
	must(h.ready(space, fran, seq, true, ""))
	must(h.ready(space, sam, seq, true, ""))

	// A minute in, Sam scrubs: 5:00, then 8:20.
	now = now.Add(time.Minute)
	must(h.control(space, sam, seq, true, 300_000))
	now = now.Add(time.Second)
	must(h.control(space, sam, seq, true, 500_000))
	if d := did(); d.What != DidMoved || d.FromMS != 60_000 || d.PositionMS != 500_000 {
		t.Errorf("scrubbing: %+v", d)
	}
	// Later, a new move starts from where the video was then.
	now = now.Add(10 * time.Second)
	must(h.control(space, sam, seq, true, 520_000))
	last := did()
	if last.FromMS != 510_000 {
		t.Errorf("a later move: %+v", last)
	}
	must(h.control(space, sam, seq, false, 520_500))
	if d := did(); d.What != DidPaused || d.ID <= last.ID {
		t.Errorf("paused: %+v", d)
	}
	last = did()
	must(h.control(space, sam, seq, true, 520_500))
	if d := did(); d.ID != last.ID {
		t.Errorf("playing again is said: %+v", d)
	}

	// An ad, and the reason goes once it's ready.
	must(h.ready(space, sam, seq, false, WhyAd))
	if p := h.view(space, fran, names).People[1]; p.Why != WhyAd {
		t.Errorf("an ad: %+v", p)
	}
	must(h.ready(space, sam, seq, true, ""))
	if p := h.view(space, fran, names).People[1]; p.Why != "" {
		t.Errorf("after the ad: %+v", p)
	}

	if !h.queued(space, sam, fran, Video{ID: "bbbbbbbbbbb", Title: "Tonkatsu"}) {
		t.Error("Fran is in the session")
	}
	if d := did(); d.What != DidQueued || d.Title != "Tonkatsu" || d.VideoID != "bbbbbbbbbbb" {
		t.Errorf("queued: %+v", d)
	}
	last = did()
	h.advance(space, seq, Video{ID: "bbbbbbbbbbb"}, 0)
	if d := did(); d.ID != last.ID {
		t.Errorf("a video ending is said: %+v", d)
	}
	h.advance(space, h.get(space).seq, Video{ID: "ccccccccccc"}, sam)
	if d := did(); d.What != DidSkipped {
		t.Errorf("skipped: %+v", d)
	}
	h.leave(space, sam)
	if d := did(); d.What != DidLeft || d.Who != "Sam" {
		t.Errorf("left: %+v", d)
	}
}

// A phone that's gone, once played without, doesn't hold up the videos after
// it either; once it's back, it's waited for again.
func TestGonePhoneDoesNotHoldUpTheNextVideo(t *testing.T) {
	t.Parallel()
	now := time.Date(2026, 12, 25, 21, 0, 0, 0, time.UTC)
	h := newHub(func() time.Time { return now })
	const space, fran, sam = 1, 10, 20
	must := func(err error) {
		t.Helper()
		if err != nil {
			t.Fatal(err)
		}
	}
	h.start(space, fran, sam, Video{ID: "aaaaaaaaaaa"}, 0)
	h.join(space, sam)
	s := h.get(space)
	must(h.ready(space, fran, s.seq, true, ""))
	now = now.Add(StuckFor)
	must(h.control(space, fran, s.seq, true, 0))
	h.advance(space, s.seq, Video{ID: "bbbbbbbbbbb"}, 0)
	if s.moving {
		t.Fatal("playing before Fran's phone has the video")
	}
	must(h.ready(space, fran, s.seq, true, ""))
	if !s.moving {
		t.Fatal("the next video waits for a phone that's gone")
	}
	must(h.ready(space, sam, s.seq, true, ""))
	h.advance(space, s.seq, Video{ID: "ccccccccccc"}, 0)
	must(h.ready(space, fran, s.seq, true, ""))
	if s.moving {
		t.Fatal("not waiting for Sam's phone, which is back")
	}
}
