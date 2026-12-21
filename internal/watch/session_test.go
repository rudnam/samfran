package watch

import (
	"testing"
	"time"
)

// A phone that can't get ready holds the session up only for StuckFor:
// pressing play after that plays it for the others.
func TestStuckPhoneIsNotWaitedForever(t *testing.T) {
	now := time.Date(2026, 12, 21, 21, 0, 0, 0, time.UTC)
	h := newHub(func() time.Time { return now })
	const space, fran, sam = 1, 10, 20
	h.start(space, fran, sam, Video{ID: "abcdefghijk"}, 0)
	h.join(space, sam)
	s := h.get(space)
	seq := s.seq
	if err := h.ready(space, sam, seq, true); err != nil {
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
	if err := h.ready(space, fran, seq, true); err != nil {
		t.Fatal(err)
	}
	if err := h.ready(space, fran, seq, false); err != nil {
		t.Fatal(err)
	}
	if s.moving {
		t.Fatal("not waiting for Fran's phone loading again")
	}
}
