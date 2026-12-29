package server_test

import "testing"

type featuresJSON struct {
	Features struct{ Shifts, Ride, Locks bool }
	SetUp    bool `json:"set_up"`
}

func TestFeatures(t *testing.T) {
	t.Parallel()
	ts := newTestServer(t, closed)
	fran, sam := newClient(t, ts), newClient(t, ts)
	fran.signup("fran@example.com")

	// A new space hasn't picked yet: Ride on, Shifts and Locked apps off.
	var sp featuresJSON
	if fran.do("GET", "/api/space", nil, &sp); sp.SetUp || sp.Features.Shifts || !sp.Features.Ride || sp.Features.Locks {
		t.Fatalf("a new space: %+v", sp)
	}

	// Picking sets only what's given, and marks the space set up.
	if code := fran.do("PUT", "/api/space/features", map[string]bool{"locks": true}, &sp); code != 200 ||
		!sp.SetUp || sp.Features.Shifts || !sp.Features.Ride || !sp.Features.Locks {
		t.Fatalf("pick: %d %+v", code, sp)
	}

	// The partner shares them, and sees who changed what.
	fran.do("POST", "/api/space/invites", map[string]string{"email": "sam@example.com"}, nil)
	sam.signup("sam@example.com")
	if sam.do("GET", "/api/space", nil, &sp); !sp.SetUp || !sp.Features.Locks {
		t.Fatalf("sam's space: %+v", sp)
	}
	var log []struct {
		Kind    string
		Details map[string]any
	}
	sam.do("GET", "/api/activity", nil, &log)
	found := false
	for _, e := range log {
		if e.Kind == "features" && e.Details["locks"] == true && len(e.Details) == 1 {
			found = true
		}
	}
	if !found {
		t.Errorf("no features entry: %+v", log)
	}

	// Locked apps can't be turned off around a lock.
	if code := sam.do("POST", "/api/locks", map[string]string{"package": "com.instagram.android", "label": "Instagram"}, nil); code != 201 {
		t.Fatalf("lock: %d", code)
	}
	if code := fran.do("PUT", "/api/space/features", map[string]bool{"locks": false}, nil); code != 409 {
		t.Errorf("locks off with an app locked: %d, want 409", code)
	}
	if code := fran.do("PUT", "/api/space/features", map[string]bool{"shifts": true}, &sp); code != 200 || !sp.Features.Shifts || !sp.Features.Locks {
		t.Errorf("shifts on with an app locked: %d %+v", code, sp)
	}
}
