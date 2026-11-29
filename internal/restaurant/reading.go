package restaurant

// How each place's name and area are read, so the list's search finds 松屋
// by typing "まつや" or "matsuya", and 浜松市 by "hamamatsu", as the form's
// place search (google.go) does. A name
// with kanji has no one reading that a program can work out, so Claude is
// asked, in the background, a batch at a time, after a place is added or
// renamed or when the list is opened and some haven't been read (the same
// rounds as locate.go). Names with no kanji (すき家's kana part, "Starbucks",
// ラーメン) need no reading: the apps match kana and romaji against the name
// itself. The apps do the matching (web/src/features/restaurants/kana.ts,
// android … core/model/Kana.kt); the server only keeps the reading.
//
// What goes to Claude: the places' names and areas, nothing else.

import (
	"context"
	"encoding/json"
	"fmt"
	"slices"
	"strings"
	"unicode"

	"github.com/anthropics/anthropic-sdk-go/v2"
	"github.com/anthropics/anthropic-sdk-go/v2/option"
)

// readBatch is how many places one round reads (a name and an area each).
const readBatch = 30

// Reader gives the hiragana reading of each name it can read; a name it
// can't is left out.
type Reader interface {
	Readings(ctx context.Context, names []string) (map[string]string, error)
}

// needsReading reports whether a name or area has kanji, so it can't be matched by
// kana or romaji without a reading.
func needsReading(name string) bool {
	for _, c := range name {
		if unicode.Is(unicode.Han, c) {
			return true
		}
	}
	return false
}

// isReading reports whether s looks like a reading: hiragana, ー and spaces.
func isReading(s string) bool {
	if strings.TrimSpace(s) == "" {
		return false
	}
	for _, c := range s {
		if !unicode.Is(unicode.Hiragana, c) && c != 'ー' && c != ' ' && c != '　' {
			return false
		}
	}
	return true
}

// readSpace reads the names and areas of the space's places that haven't
// been read.
func (h *Handler) readSpace(ctx context.Context, spaceID int64) error {
	list, err := h.store.Unread(ctx, spaceID, readBatch)
	if err != nil || len(list) == 0 {
		return err
	}
	var texts []string
	for _, p := range list {
		for _, t := range []string{p.Name, p.Area} {
			if needsReading(t) && !slices.Contains(texts, t) {
				texts = append(texts, t)
			}
		}
	}
	readings := map[string]string{}
	if len(texts) > 0 {
		if readings, err = h.reader.Readings(ctx, texts); err != nil {
			return err // try again next round
		}
	}
	// No kanji, or Claude couldn't: empty, not asked again until it changes.
	of := func(t string) string {
		if r := readings[t]; isReading(r) {
			return r
		}
		return ""
	}
	for _, p := range list {
		if err := h.store.Read(ctx, spaceID, p.ID, p.Name, of(p.Name), p.Area, of(p.Area)); err != nil {
			return err
		}
	}
	return nil
}

// Unread are up to limit of the space's places whose name or area hasn't
// been read.
func (s *Store) Unread(ctx context.Context, spaceID int64, limit int) ([]Restaurant, error) {
	rows, err := s.db.QueryContext(ctx, `
		SELECT id, name, area FROM restaurants
		WHERE space_id = $1 AND (reading_of IS DISTINCT FROM name OR area_reading_of IS DISTINCT FROM area)
		ORDER BY id DESC LIMIT $2`, spaceID, limit)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []Restaurant
	for rows.Next() {
		var r Restaurant
		if err := rows.Scan(&r.ID, &r.Name, &r.Area); err != nil {
			return nil, err
		}
		out = append(out, r)
	}
	return out, rows.Err()
}

// Read saves how a place's name and area are read. One changed since it
// was read waits for the new text's turn.
func (s *Store) Read(ctx context.Context, spaceID, id int64, name, reading, area, areaReading string) error {
	_, err := s.db.ExecContext(ctx, `
		UPDATE restaurants SET
			reading = CASE WHEN name = $3 THEN $4 ELSE reading END,
			reading_of = CASE WHEN name = $3 THEN $3 ELSE reading_of END,
			area_reading = CASE WHEN area = $5 THEN $6 ELSE area_reading END,
			area_reading_of = CASE WHEN area = $5 THEN $5 ELSE area_reading_of END
		WHERE id = $1 AND space_id = $2`, id, spaceID, name, reading, area, areaReading)
	return err
}

// ClaudeReader reads names with the Claude API.
type ClaudeReader struct {
	client anthropic.Client
	model  string
}

// NewClaudeReader reads with this API key (ANTHROPIC_API_KEY); model empty
// is a small, fast one, which knows place names' readings well enough.
func NewClaudeReader(apiKey, model string) *ClaudeReader {
	if model == "" {
		model = "claude-haiku-5-5"
	}
	return &ClaudeReader{client: anthropic.NewClient(option.WithAPIKey(apiKey)), model: model}
}

const readingPrompt = `You give the readings of the names of places in Japan (restaurants, shops, shrines, parks, stations…) and of areas (cities, wards, towns, districts): for each one, how a Japanese person would say it, written in hiragana only. Read numbers and Latin letters as they're said in Japanese (CoCo壱番屋 → ここいちばんや, 3丁目 → さんちょうめ). Use ー only where the usual katakana spelling has it (ラーメン → らーめん). Leave out punctuation and symbols. If you don't know a name, give its most likely reading. Answer for every name, with the name exactly as given.`

var readingSchema = map[string]any{
	"type": "object",
	"properties": map[string]any{
		"readings": map[string]any{
			"type": "array",
			"items": map[string]any{
				"type": "object",
				"properties": map[string]any{
					"name":    map[string]any{"type": "string"},
					"reading": map[string]any{"type": "string", "description": "In hiragana"},
				},
				"required":             []string{"name", "reading"},
				"additionalProperties": false,
			},
		},
	},
	"required":             []string{"readings"},
	"additionalProperties": false,
}

func (c *ClaudeReader) Readings(ctx context.Context, names []string) (map[string]string, error) {
	list, err := json.Marshal(names)
	if err != nil {
		return nil, err
	}
	resp, err := c.client.Beta.Messages.New(ctx, anthropic.BetaMessageNewParams{
		Model:     c.model,
		MaxTokens: 8000,
		System:    []anthropic.BetaTextBlockParam{{Text: readingPrompt}},
		OutputConfig: anthropic.BetaOutputConfigParam{
			Format: anthropic.BetaJSONOutputFormatParam{Schema: readingSchema},
		},
		Messages: []anthropic.BetaMessageParam{
			anthropic.NewBetaUserMessage(anthropic.NewBetaTextBlock("Names (a JSON list):\n" + string(list))),
		},
	})
	if err != nil {
		return nil, fmt.Errorf("read place names: %w", err)
	}
	var text strings.Builder
	for _, block := range resp.Content {
		if t, ok := block.AsAny().(anthropic.BetaTextBlock); ok {
			text.WriteString(t.Text)
		}
	}
	var out struct {
		Readings []struct {
			Name    string `json:"name"`
			Reading string `json:"reading"`
		} `json:"readings"`
	}
	if err := json.Unmarshal([]byte(text.String()), &out); err != nil {
		return nil, fmt.Errorf("read place names: decode (stop %s): %w", resp.StopReason, err)
	}
	found := map[string]string{}
	for _, r := range out.Readings {
		found[r.Name] = strings.TrimSpace(r.Reading)
	}
	return found, nil
}
