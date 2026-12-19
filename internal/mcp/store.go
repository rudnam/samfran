package mcp

import (
	"context"
	"crypto/rand"
	"crypto/sha256"
	"database/sql"
	"encoding/base64"
	"encoding/json"
	"errors"
	"time"

	"github.com/rudnam/samfran/internal/db"
)

// tokenPrefix marks the app's MCP tokens, so a leaked one is recognisable.
const tokenPrefix = "smcp_"

// maxTokens per user: one per device or app is plenty.
const maxTokens = 20

// Store keeps MCP access tokens; only their SHA-256 hashes are stored.
type Store struct{ q *Queries }

func NewStore(conn *sql.DB) *Store { return &Store{q: New(conn)} }

type Token struct {
	ID         int64      `json:"id"`
	Name       string     `json:"name"`
	CreatedAt  time.Time  `json:"created_at"`
	LastUsedAt *time.Time `json:"last_used_at"`
	// SignedIn is true for a connection made by signing in from the client
	// (OAuth), false for a token made by hand in Settings.
	SignedIn bool `json:"signed_in"`
}

// newSecret returns prefix and 256 random bits.
func newSecret(prefix string) string {
	b := make([]byte, 32)
	rand.Read(b)
	return prefix + base64.RawURLEncoding.EncodeToString(b)
}

func hash(token string) []byte {
	h := sha256.Sum256([]byte(token))
	return h[:]
}

var errTooMany = errors.New("too many tokens")

// Create makes a token and returns it; it can't be read again later.
func (s *Store) Create(ctx context.Context, userID int64, name string) (Token, string, error) {
	n, err := s.q.CountTokens(ctx, userID)
	if err != nil {
		return Token{}, "", err
	}
	if n >= maxTokens {
		return Token{}, "", errTooMany
	}
	secret := newSecret(tokenPrefix)
	r, err := s.q.CreateToken(ctx, CreateTokenParams{TokenHash: hash(secret), UserID: userID, Name: name, Now: db.Now()})
	return Token{ID: r.ID, Name: name, CreatedAt: r.CreatedAt}, secret, err
}

func (s *Store) List(ctx context.Context, userID int64) ([]Token, error) {
	rows, err := s.q.ListTokens(ctx, userID)
	if err != nil {
		return nil, err
	}
	out := make([]Token, 0, len(rows))
	for _, r := range rows {
		t := Token{ID: r.ID, Name: r.Name, CreatedAt: r.CreatedAt, SignedIn: r.SignedIn}
		if r.LastUsedAt.Valid {
			t.LastUsedAt = &r.LastUsedAt.Time
		}
		out = append(out, t)
	}
	return out, nil
}

func (s *Store) Delete(ctx context.Context, userID, id int64) error {
	n, err := s.q.DeleteToken(ctx, DeleteTokenParams{UserID: userID, ID: id})
	if err == nil && n == 0 {
		return db.ErrNotFound
	}
	return err
}

// User finds whose token this is, and notes that it was used.
func (s *Store) User(ctx context.Context, token string) (int64, error) {
	userID, err := s.q.UseToken(ctx, UseTokenParams{TokenHash: hash(token), Now: sql.NullTime{Time: db.Now(), Valid: true}})
	if errors.Is(err, sql.ErrNoRows) {
		return 0, db.ErrNotFound
	}
	return userID, err
}

// ---------- Sign-in (OAuth) ----------

const (
	clientPrefix  = "smcpc_"
	codePrefix    = "smcpa_"
	refreshPrefix = "smcpr_"
	// accessTTL is how long a token from sign-in works before the client
	// renews it with its refresh token.
	accessTTL = time.Hour
	// codeTTL is how long the client has to exchange an approval for tokens.
	codeTTL = 5 * time.Minute
)

// Client is an MCP client that registered itself.
type Client struct {
	ID           string
	Name         string
	RedirectURIs []string
}

// RegisterClient records a new client and returns its ID.
func (s *Store) RegisterClient(ctx context.Context, name string, redirectURIs []string) (string, error) {
	id := newSecret(clientPrefix)[:len(clientPrefix)+22] // 128 bits: an ID, not a secret
	uris, err := json.Marshal(redirectURIs)
	if err != nil {
		return "", err
	}
	return id, s.q.RegisterClient(ctx, RegisterClientParams{ClientID: id, Name: name, RedirectUris: string(uris), Now: db.Now()})
}

// Client returns a registered client, or db.ErrNotFound.
func (s *Store) Client(ctx context.Context, id string) (Client, error) {
	r, err := s.q.GetClient(ctx, id)
	if errors.Is(err, sql.ErrNoRows) {
		return Client{}, db.ErrNotFound
	}
	if err != nil {
		return Client{}, err
	}
	c := Client{ID: id, Name: r.Name}
	return c, json.Unmarshal([]byte(r.RedirectUris), &c.RedirectURIs)
}

// CreateCode records the user's approval of a client and returns the code
// the client exchanges for tokens. challenge is the PKCE S256 challenge.
func (s *Store) CreateCode(ctx context.Context, userID int64, clientID, redirectURI, challenge string) (string, error) {
	n, err := s.q.CountTokens(ctx, userID)
	if err != nil {
		return "", err
	}
	if n >= maxTokens {
		return "", errTooMany
	}
	now := db.Now()
	if err := s.q.DeleteExpiredCodes(ctx, now); err != nil {
		return "", err
	}
	code := newSecret(codePrefix)
	return code, s.q.CreateCode(ctx, CreateCodeParams{CodeHash: hash(code), ClientID: clientID, UserID: userID,
		RedirectUri: redirectURI, CodeChallenge: challenge, ExpiresAt: now.Add(codeTTL)})
}

// grant is an approval taken back from the database: who approved which
// client, and what the client must prove.
type grant struct {
	clientID, redirectURI, challenge string
	userID                           int64
}

// TakeCode returns the approval behind code and deletes it, so it is used
// at most once. It returns db.ErrNotFound if the code is unknown or expired.
func (s *Store) TakeCode(ctx context.Context, code string) (grant, error) {
	r, err := s.q.TakeCode(ctx, TakeCodeParams{CodeHash: hash(code), Now: db.Now()})
	if errors.Is(err, sql.ErrNoRows) {
		return grant{}, db.ErrNotFound
	}
	return grant{clientID: r.ClientID, userID: r.UserID, redirectURI: r.RedirectUri, challenge: r.CodeChallenge}, err
}

// Tokens is what the token endpoint hands a client.
type Tokens struct {
	Access, Refresh string
}

// Connect makes the tokens for a client the user approved. The connection
// is listed in Settings under the client's name, like a token made by hand.
func (s *Store) Connect(ctx context.Context, userID int64, c Client) (Tokens, error) {
	t := Tokens{Access: newSecret(tokenPrefix), Refresh: newSecret(refreshPrefix)}
	now := db.Now()
	err := s.q.Connect(ctx, ConnectParams{TokenHash: hash(t.Access), UserID: userID, Name: c.Name,
		ClientID: sql.NullString{String: c.ID, Valid: true}, ExpiresAt: sql.NullTime{Time: now.Add(accessTTL), Valid: true},
		RefreshHash: hash(t.Refresh), Now: now})
	return t, err
}

// Refresh swaps a client's refresh token for new tokens; the old ones stop
// working. It returns db.ErrNotFound for an unknown refresh token, or one
// that belongs to another client.
func (s *Store) Refresh(ctx context.Context, clientID, refresh string) (Tokens, error) {
	t := Tokens{Access: newSecret(tokenPrefix), Refresh: newSecret(refreshPrefix)}
	n, err := s.q.Refresh(ctx, RefreshParams{TokenHash: hash(t.Access), RefreshHash: hash(t.Refresh),
		ExpiresAt: sql.NullTime{Time: db.Now().Add(accessTTL), Valid: true}, OldRefreshHash: hash(refresh),
		ClientID: sql.NullString{String: clientID, Valid: true}})
	if err != nil {
		return Tokens{}, err
	}
	if n == 0 {
		return Tokens{}, db.ErrNotFound
	}
	return t, nil
}
