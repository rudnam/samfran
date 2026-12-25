package watch

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"regexp"
	"strconv"
	"strings"
	"unicode"
)

// Finding a video a phone's YouTube is playing, from what YouTube tells other
// apps about it (its title, channel and length, not its id), with the
// YouTube Data API's search: so one person can open a video in YouTube and
// play it for both. A result counts only when its length is within findSlack
// of the one asked about and its title or channel is the same, and no other
// result fits as well: never a guess.

const findSlack = 2000 // ms

// isoDuration reads YouTube's lengths: "PT1H2M3S".
var isoDuration = regexp.MustCompile(`^P(?:(\d+)D)?T?(?:(\d+)H)?(?:(\d+)M)?(?:(\d+)S)?$`)

func durationMS(s string) int64 {
	m := isoDuration.FindStringSubmatch(s)
	if m == nil {
		return -1
	}
	var total int64
	for i, unit := range []int64{86400, 3600, 60, 1} {
		if m[i+1] != "" {
			n, _ := strconv.ParseInt(m[i+1], 10, 64)
			total += n * unit
		}
	}
	return total * 1000
}

// same compares two names as people would: case, spaces and punctuation aside.
func same(a, b string) bool {
	norm := func(s string) string {
		return strings.Map(func(r rune) rune {
			if unicode.IsLetter(r) || unicode.IsNumber(r) {
				return unicode.ToLower(r)
			}
			return -1
		}, s)
	}
	na, nb := norm(a), norm(b)
	return na != "" && na == nb
}

// find searches YouTube for the video called title, by channel, durationMS
// long. ok is false when nothing matches closely enough.
func (h *Handler) find(ctx context.Context, title, channel string, duration int64) (v Video, ok bool, err error) {
	q := url.Values{
		"part": {"snippet"}, "type": {"video"}, "maxResults": {"10"},
		"q": {strings.TrimSpace(title + " " + channel)}, "key": {h.YouTubeAPIKey},
	}
	var search struct {
		Items []struct {
			ID struct {
				VideoID string `json:"videoId"`
			} `json:"id"`
		} `json:"items"`
	}
	if err := h.youtube(ctx, "search", q, &search); err != nil {
		return Video{}, false, err
	}
	var ids []string
	for _, it := range search.Items {
		if videoID.MatchString(it.ID.VideoID) {
			ids = append(ids, it.ID.VideoID)
		}
	}
	if len(ids) == 0 {
		return Video{}, false, nil
	}
	var videos struct {
		Items []struct {
			ID      string `json:"id"`
			Snippet struct {
				Title        string `json:"title"`
				ChannelTitle string `json:"channelTitle"`
				Localized    struct {
					Title string `json:"title"`
				} `json:"localized"`
			} `json:"snippet"`
			ContentDetails struct {
				Duration string `json:"duration"`
			} `json:"contentDetails"`
		} `json:"items"`
	}
	vq := url.Values{"part": {"snippet,contentDetails"}, "id": {strings.Join(ids, ",")}, "key": {h.YouTubeAPIKey}}
	if err := h.youtube(ctx, "videos", vq, &videos); err != nil {
		return Video{}, false, err
	}
	// How well each fits: its title and channel, then its title, then only its
	// channel (YouTube may show a title translated). The last two need the length.
	const both, titled, byChannel = 0, 1, 2
	var fits [3][]Video
	for _, it := range videos.Items {
		d := durationMS(it.ContentDetails.Duration)
		if d < 0 || (duration > 0 && abs(d-duration) > findSlack) {
			continue
		}
		named := same(it.Snippet.Title, title) || same(it.Snippet.Localized.Title, title)
		theirs := same(it.Snippet.ChannelTitle, channel)
		how := both
		switch {
		case named && theirs:
		case duration <= 0:
			continue
		case named:
			how = titled
		case theirs:
			how = byChannel
		default:
			continue
		}
		fits[how] = append(fits[how], Video{ID: it.ID, Title: clip(it.Snippet.Title), Channel: clip(it.Snippet.ChannelTitle)})
	}
	for how, vs := range fits {
		// The same title on the same channel twice is the same video put up again: the first will do.
		if len(vs) == 1 || (len(vs) > 1 && how == both) {
			return vs[0], true, nil
		}
		if len(vs) > 1 {
			return Video{}, false, nil
		}
	}
	return Video{}, false, nil
}

func (h *Handler) youtube(ctx context.Context, path string, q url.Values, out any) error {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, strings.TrimRight(h.YouTubeAPIURL, "/")+"/"+path+"?"+q.Encode(), nil)
	if err != nil {
		return err
	}
	resp, err := h.client.Do(req)
	if err != nil {
		// A *url.Error quotes the address, key and all: only what went wrong.
		var ue *url.Error
		if errors.As(err, &ue) {
			err = ue.Err
		}
		return fmt.Errorf("youtube %s: %w", path, err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		// Not the body: it can quote the request, key and all.
		return fmt.Errorf("youtube %s: %s", path, resp.Status)
	}
	return json.NewDecoder(io.LimitReader(resp.Body, 1<<20)).Decode(out)
}

func abs(n int64) int64 {
	if n < 0 {
		return -n
	}
	return n
}
