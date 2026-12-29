package shift

import (
	"context"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync"
	"testing"
)

func sseEvent(t *testing.T, v any) string {
	t.Helper()
	b, err := json.Marshal(v)
	if err != nil {
		t.Fatal(err)
	}
	return "data: " + string(b) + "\n\n"
}

func TestGeminiReadHappyPath(t *testing.T) {
	t.Parallel()
	imgBytes := []byte("fake-jpeg-data")
	wantB64 := base64.StdEncoding.EncodeToString(imgBytes)

	type capturedReq struct {
		Path              string
		Alt               string
		APIKey            string
		SystemText        string
		MimeType          string
		ImageData         string
		Prompt            string
		ResponseMimeType  string
		HasJsonSchema     bool
		ThinkingLevel     string
	}

	var mu sync.Mutex
	var reqs []capturedReq

	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		body, err := io.ReadAll(r.Body)
		if err != nil {
			t.Fatal(err)
		}
		var payload struct {
			SystemInstruction struct {
				Parts []struct {
					Text string `json:"text"`
				} `json:"parts"`
			} `json:"systemInstruction"`
			Contents []struct {
				Parts []struct {
					Text       string `json:"text"`
					InlineData *struct {
						MimeType string `json:"mimeType"`
						Data     string `json:"data"`
					} `json:"inlineData"`
				} `json:"parts"`
			} `json:"contents"`
			GenerationConfig struct {
				ResponseMimeType   string         `json:"responseMimeType"`
				ResponseJsonSchema map[string]any `json:"responseJsonSchema"`
				ThinkingConfig     struct {
					ThinkingLevel string `json:"thinkingLevel"`
				} `json:"thinkingConfig"`
			} `json:"generationConfig"`
		}
		if err := json.Unmarshal(body, &payload); err != nil {
			t.Fatalf("unmarshal request: %v", err)
		}

		var cr capturedReq
		cr.Path = r.URL.Path
		cr.Alt = r.URL.Query().Get("alt")
		cr.APIKey = r.Header.Get("x-goog-api-key")
		if len(payload.SystemInstruction.Parts) > 0 {
			cr.SystemText = payload.SystemInstruction.Parts[0].Text
		}
		if len(payload.Contents) > 0 && len(payload.Contents[0].Parts) >= 2 {
			if id := payload.Contents[0].Parts[0].InlineData; id != nil {
				cr.MimeType = id.MimeType
				cr.ImageData = id.Data
			}
			cr.Prompt = payload.Contents[0].Parts[1].Text
		}
		cr.ResponseMimeType = payload.GenerationConfig.ResponseMimeType
		cr.HasJsonSchema = len(payload.GenerationConfig.ResponseJsonSchema) > 0
		cr.ThinkingLevel = payload.GenerationConfig.ThinkingConfig.ThinkingLevel

		mu.Lock()
		reqs = append(reqs, cr)
		mu.Unlock()

		w.Header().Set("Content-Type", "text/event-stream")

		// Distinguish the row call from the people call by thinking level.
		if cr.ThinkingLevel == "HIGH" {
			// Thought part should be ignored in output and progress.
			fmt.Fprint(w, sseEvent(t, map[string]any{
				"candidates": []any{map[string]any{
					"content": map[string]any{
						"parts": []any{map[string]any{
							"text":    `{"day":99,"thought":"should be ignored"}`,
							"thought": true,
						}},
					},
				}},
			}))
			fmt.Fprint(w, sseEvent(t, map[string]any{
				"candidates": []any{map[string]any{
					"content": map[string]any{
						"parts": []any{map[string]any{
							"text": `{"found":true,"name_as_read":"オトル サマンタ","year":2026,"month":11,"days":[{"day":1,"code":"13F","note":""},`,
						}},
					},
				}},
			}))
			fmt.Fprint(w, sseEvent(t, map[string]any{
				"candidates": []any{map[string]any{
					"finishReason": "STOP",
					"content": map[string]any{
						"parts": []any{map[string]any{
							"text": `{"day":2,"code":"普","note":""}],"notes":""}`,
						}},
					},
				}},
			}))
			return
		}

		// People call (MEDIUM thinking).
		fmt.Fprint(w, sseEvent(t, map[string]any{
			"candidates": []any{map[string]any{
				"finishReason": "STOP",
				"content": map[string]any{
					"parts": []any{map[string]any{
						"text": `{"days":[{"day":1,"others":[{"name":"タナカ","code":"13F"},{"name":"スズキ","code":"9D"}],"night_before":[{"name":"サトウ","code":"22F"}],"morning_after":[]}]}`,
					}},
				},
			}},
		}))
	}))
	defer srv.Close()

	g := NewGemini("test-key", "")
	g.baseURL = srv.URL

	var progMu sync.Mutex
	var progressUpdates []Progress
	sheet, err := g.Read(context.Background(), imgBytes, "image/jpeg", "オトル サマンタ", Month{
		Year:  2026,
		Month: 11,
		Names: []string{"タナカ"},
		Progress: func(p Progress) {
			progMu.Lock()
			progressUpdates = append(progressUpdates, p)
			progMu.Unlock()
		},
	})
	if err != nil {
		t.Fatalf("Read: %v", err)
	}

	if !sheet.Found || sheet.NameAsRead != "オトル サマンタ" || sheet.Year != 2026 || sheet.Month != 11 {
		t.Fatalf("unexpected sheet header: %+v", sheet)
	}
	if len(sheet.Days) != 2 {
		t.Fatalf("len(Days) = %d, want 2", len(sheet.Days))
	}
	day1 := sheet.Days[0]
	if len(day1.With) != 1 || day1.With[0] != "タナカ" {
		t.Errorf("day1.With = %v, want [タナカ]", day1.With)
	}
	if len(day1.Others) != 2 {
		t.Fatalf("len(day1.Others) = %d, want 2: %+v", len(day1.Others), day1.Others)
	}
	if day1.Others[0] != (Coworker{Name: "スズキ", Code: "9D", DayOffset: 0}) {
		t.Errorf("day1.Others[0] = %+v", day1.Others[0])
	}
	if day1.Others[1] != (Coworker{Name: "サトウ", Code: "22F", DayOffset: -1}) {
		t.Errorf("day1.Others[1] = %+v", day1.Others[1])
	}

	progMu.Lock()
	gotProgress := len(progressUpdates)
	progMu.Unlock()
	if gotProgress < 2 {
		t.Errorf("expected multiple progress updates, got %d", gotProgress)
	}

	mu.Lock()
	defer mu.Unlock()
	if len(reqs) != 2 {
		t.Fatalf("got %d requests, want 2", len(reqs))
	}
	levels := map[string]bool{}
	for _, r := range reqs {
		if r.Path != "/v1beta/models/gemini-4-neon:streamGenerateContent" {
			t.Errorf("path = %q", r.Path)
		}
		if r.Alt != "sse" {
			t.Errorf("alt = %q, want sse", r.Alt)
		}
		if r.APIKey != "test-key" {
			t.Errorf("x-goog-api-key = %q, want test-key", r.APIKey)
		}
		if r.MimeType != "image/jpeg" || r.ImageData != wantB64 {
			t.Errorf("inlineData mismatch: mime=%q data=%q", r.MimeType, r.ImageData)
		}
		if r.ResponseMimeType != "application/json" || !r.HasJsonSchema {
			t.Errorf("structured output config missing: mime=%q schema=%v", r.ResponseMimeType, r.HasJsonSchema)
		}
		levels[r.ThinkingLevel] = true
	}
	if !levels["HIGH"] || !levels["MEDIUM"] {
		t.Errorf("thinking levels = %v, want HIGH and MEDIUM", levels)
	}
}

func TestGeminiAskSafetyRefusal(t *testing.T) {
	t.Parallel()
	for _, tc := range []struct {
		name  string
		event map[string]any
	}{
		{
			name: "finishReason SAFETY",
			event: map[string]any{
				"candidates": []any{map[string]any{
					"finishReason": "SAFETY",
				}},
			},
		},
		{
			name: "promptFeedback blockReason SAFETY",
			event: map[string]any{
				"promptFeedback": map[string]any{
					"blockReason": "SAFETY",
				},
			},
		},
	} {
		t.Run(tc.name, func(t *testing.T) {
			srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
				w.Header().Set("Content-Type", "text/event-stream")
				fmt.Fprint(w, sseEvent(t, tc.event))
			}))
			defer srv.Close()

			g := NewGemini("test-key", "")
			g.baseURL = srv.URL

			_, err := g.ask(context.Background(), "sys", "prompt", []byte("img"), "image/jpeg", rowSchema, "HIGH", nil)
			if !errors.Is(err, ErrRefused) {
				t.Fatalf("err = %v, want ErrRefused", err)
			}
		})
	}
}

func TestGeminiAskMaxTokens(t *testing.T) {
	t.Parallel()
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "text/event-stream")
		fmt.Fprint(w, sseEvent(t, map[string]any{
			"candidates": []any{map[string]any{
				"finishReason": "MAX_TOKENS",
				"content": map[string]any{
					"parts": []any{map[string]any{"text": `{"found":true`}},
				},
			}},
		}))
	}))
	defer srv.Close()

	g := NewGemini("test-key", "")
	g.baseURL = srv.URL

	_, err := g.ask(context.Background(), "sys", "prompt", []byte("img"), "image/jpeg", rowSchema, "HIGH", nil)
	if err == nil || !strings.Contains(err.Error(), "max tokens") {
		t.Fatalf("err = %v, want max tokens error", err)
	}
}

func TestGeminiAskHTTPError(t *testing.T) {
	t.Parallel()
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusTooManyRequests)
		fmt.Fprint(w, `{"error":{"message":"rate limit"}}`)
	}))
	defer srv.Close()

	g := NewGemini("test-key", "")
	g.baseURL = srv.URL

	_, err := g.ask(context.Background(), "sys", "prompt", []byte("img"), "image/jpeg", rowSchema, "HIGH", nil)
	if err == nil || !strings.Contains(err.Error(), "429") {
		t.Fatalf("err = %v, want status 429 error", err)
	}
}
