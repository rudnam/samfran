package server_test

// Integration tests: they run the real HTTP handler against a real
// SQLite database, a new file for each test (see internal/testdb).

import (
	"bytes"
	"database/sql"
	"encoding/json"
	"io"
	"log/slog"
	"net/http"
	"net/http/cookiejar"
	"net/http/httptest"
	"testing"
	"testing/fstest"
	"time"

	"github.com/rudnam/samfran/internal/config"
	"github.com/rudnam/samfran/internal/server"
	"github.com/rudnam/samfran/internal/testdb"
)

func init() {
	slog.SetDefault(slog.New(slog.NewTextHandler(io.Discard, nil)))
}

// newTestServer starts the app on an empty database. edit, if given, changes
// the config first.
func newTestServer(t *testing.T, edit ...func(*config.Config)) *httptest.Server {
	t.Helper()
	ts, _ := newTestServerDB(t, edit...)
	return ts
}

// newTestServerDB is newTestServer that also gives the test its database.
func newTestServerDB(t *testing.T, edit ...func(*config.Config)) (*httptest.Server, *sql.DB) {
	t.Helper()
	conn := testdb.Open(t)
	cfg := config.Config{AllowSignup: true, AuthRateLimit: 1000}
	for _, e := range edit {
		e(&cfg)
	}
	static := fstest.MapFS{
		"index.html":                          {Data: []byte("<!doctype html><title>App</title>")},
		"landing.html":                        {Data: []byte("<!doctype html><title>Landing</title>")},
		"privacy.html":                        {Data: []byte("<!doctype html><title>Privacy</title>")},
		"assets/app-1.js":                     {Data: []byte("console.log(1)")},
		"fonts/plus-jakarta-sans-latin.woff2": {Data: []byte("wOF2")},
		"manifest.webmanifest":                {Data: []byte(`{"name":"App"}`)},
		"map.html": {Data: []byte(`<!doctype html><script type="module" crossorigin src="/assets/map-1.js"></script>` +
			`<link rel="modulepreload" crossorigin href="/assets/icons-1.js">`)},
	}
	ts := httptest.NewServer(server.New(cfg, conn, static, "test"))
	t.Cleanup(ts.Close)
	return ts, conn
}

// newTimedTestServer is newTestServer with cmd/server's limits on how long a
// request may take to arrive and to answer (there 30 s), set to limit.
func newTimedTestServer(t *testing.T, limit time.Duration, edit ...func(*config.Config)) *httptest.Server {
	t.Helper()
	conn := testdb.Open(t)
	cfg := config.Config{AllowSignup: true, AuthRateLimit: 1000}
	for _, e := range edit {
		e(&cfg)
	}
	ts := httptest.NewUnstartedServer(server.New(cfg, conn, fstest.MapFS{"index.html": {Data: []byte("<!doctype html>")}}, "test"))
	ts.Config.ReadTimeout = limit
	ts.Config.WriteTimeout = limit
	ts.Start()
	t.Cleanup(ts.Close)
	return ts
}

// client is a browser-like API client with its own cookie jar.
type client struct {
	t       *testing.T
	base    string
	http     *http.Client
	headers  map[string]string
	lastBody string
}

func newClient(t *testing.T, ts *httptest.Server) *client {
	jar, _ := cookiejar.New(nil)
	return &client{t: t, base: ts.URL, http: &http.Client{Jar: jar}, headers: map[string]string{}}
}

// do sends a JSON request and decodes a JSON response into out (if non-nil).
func (c *client) do(method, path string, body any, out any) int {
	c.t.Helper()
	var r io.Reader
	if body != nil {
		b, _ := json.Marshal(body)
		r = bytes.NewReader(b)
	}
	req, _ := http.NewRequest(method, c.base+path, r)
	if body != nil {
		req.Header.Set("Content-Type", "application/json")
	}
	for k, v := range c.headers {
		req.Header.Set(k, v)
	}
	resp, err := c.http.Do(req)
	if err != nil {
		c.t.Fatal(err)
	}
	defer resp.Body.Close()
	raw, err := io.ReadAll(resp.Body)
	if err != nil {
		c.t.Fatalf("%s %s: status %d: read body: %v", method, path, resp.StatusCode, err)
	}
	c.lastBody = string(raw)
	if out != nil {
		if err := json.Unmarshal(raw, out); err != nil {
			c.t.Fatalf("%s %s: status %d: decode: %v\nbody: %s", method, path, resp.StatusCode, err, c.lastBody)
		}
	}
	return resp.StatusCode
}

const password = "a long password"

func (c *client) signup(email string) {
	c.t.Helper()
	if code := c.do("POST", "/api/signup", map[string]string{"email": email, "password": password}, nil); code != 201 {
		c.t.Fatalf("signup %s: status %d\nbody: %s", email, code, c.lastBody)
	}
}

func get(t *testing.T, url string) (*http.Response, string) {
	t.Helper()
	resp, err := http.Get(url)
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()
	body, _ := io.ReadAll(resp.Body)
	return resp, string(body)
}

// send posts a raw body of the given content type, with extra headers.
func (c *client) send(path, contentType string, body []byte, headers map[string]string, out any) int {
	c.t.Helper()
	req, _ := http.NewRequest("POST", c.base+path, bytes.NewReader(body))
	req.Header.Set("Content-Type", contentType)
	for k, v := range headers {
		req.Header.Set(k, v)
	}
	resp, err := c.http.Do(req)
	if err != nil {
		c.t.Fatal(err)
	}
	defer resp.Body.Close()
	raw, err := io.ReadAll(resp.Body)
	if err != nil {
		c.t.Fatalf("POST %s: status %d: read body: %v", path, resp.StatusCode, err)
	}
	c.lastBody = string(raw)
	if out != nil {
		if err := json.Unmarshal(raw, out); err != nil {
			c.t.Fatalf("POST %s: status %d: decode: %v\nbody: %s", path, resp.StatusCode, err, c.lastBody)
		}
	}
	return resp.StatusCode
}
