// Package voicelines reads a hero's responses (voice lines) from the Dota 2 wiki.
package voicelines

import (
	"context"
	"encoding/json"
	"fmt"
	"html"
	"io"
	"net/http"
	"net/url"
	"regexp"
	"strings"
	"time"

	"github.com/pradyotr/ancient/server/internal/cache"
)

const wikiAPI = "https://dota2.fandom.com/api.php"

// Hero is the response list for one hero.
type Hero struct {
	Hero     string    `json:"hero"`
	Sections []Section `json:"sections"`
}

type Section struct {
	Title string `json:"title"`
	Lines []Line `json:"lines"`
}

type Line struct {
	Text string `json:"text"`
	URL  string `json:"url"`
}

type Client struct {
	http  *http.Client
	cache *cache.Disk
}

func New(c *cache.Disk) *Client {
	return &Client{http: &http.Client{Timeout: 30 * time.Second}, cache: c}
}

const ttl = 7 * 24 * time.Hour

// Get returns the voice lines for a hero by its English name, e.g. "Axe" or "Nature's Prophet".
func (c *Client) Get(ctx context.Context, heroName string) (*Hero, error) {
	key := "voicelines/" + heroName
	if b, age, ok := c.cache.Get(key); ok && age < ttl {
		var h Hero
		if json.Unmarshal(b, &h) == nil {
			return &h, nil
		}
	}
	page, err := c.fetch(ctx, strings.ReplaceAll(heroName, " ", "_")+"/Responses")
	if err != nil {
		if b, _, ok := c.cache.Get(key); ok {
			var h Hero
			if json.Unmarshal(b, &h) == nil {
				return &h, nil
			}
		}
		return nil, err
	}
	h := &Hero{Hero: heroName, Sections: ParseHTML(page)}
	if len(h.Sections) == 0 {
		return nil, fmt.Errorf("no voice lines found for %q", heroName)
	}
	if b, err := json.Marshal(h); err == nil {
		_ = c.cache.Put(key, b)
	}
	return h, nil
}

func (c *Client) fetch(ctx context.Context, page string) (string, error) {
	q := url.Values{}
	q.Set("action", "parse")
	q.Set("page", page)
	q.Set("prop", "text")
	q.Set("format", "json")
	q.Set("formatversion", "2")
	q.Set("redirects", "1")
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, wikiAPI+"?"+q.Encode(), nil)
	if err != nil {
		return "", err
	}
	req.Header.Set("User-Agent", "ancient-server/1.0 (personal Dota stats app)")
	resp, err := c.http.Do(req)
	if err != nil {
		return "", err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return "", fmt.Errorf("wiki: HTTP %d", resp.StatusCode)
	}
	var out struct {
		Parse struct {
			Text string `json:"text"`
		} `json:"parse"`
		Error *struct {
			Info string `json:"info"`
		} `json:"error"`
	}
	if err := json.NewDecoder(io.LimitReader(resp.Body, 32<<20)).Decode(&out); err != nil {
		return "", err
	}
	if out.Error != nil {
		return "", fmt.Errorf("wiki: %s", out.Error.Info)
	}
	return out.Parse.Text, nil
}

var (
	reHeading = regexp.MustCompile(`(?s)<h([23])[^>]*>.*?<span class="mw-headline" id="[^"]*">(.*?)</span>.*?</h[23]>`)
	reItem    = regexp.MustCompile(`(?s)<li>(.*?)</li>`)
	reSource  = regexp.MustCompile(`<source src="([^"]+)"`)
	reAudio   = regexp.MustCompile(`(?s)<audio.*?</audio>`)
	reButton  = regexp.MustCompile(`(?s)<a class="ext-audiobutton"[^>]*>.*?</a>`)
	reTag     = regexp.MustCompile(`(?s)<[^>]+>`)
	reSpace   = regexp.MustCompile(`\s+`)
)

// ParseHTML extracts sections of voice lines from a rendered Responses page.
func ParseHTML(page string) []Section {
	heads := reHeading.FindAllStringSubmatchIndex(page, -1)
	var out []Section
	for i, h := range heads {
		title := cleanText(page[h[4]:h[5]])
		end := len(page)
		if i+1 < len(heads) {
			end = heads[i+1][0]
		}
		body := page[h[1]:end]
		var lines []Line
		for _, m := range reItem.FindAllStringSubmatch(body, -1) {
			item := m[1]
			src := reSource.FindStringSubmatch(item)
			if src == nil {
				continue
			}
			text := reAudio.ReplaceAllString(item, "")
			text = reButton.ReplaceAllString(text, "")
			text = cleanText(text)
			if text == "" {
				continue
			}
			lines = append(lines, Line{Text: text, URL: html.UnescapeString(src[1])})
		}
		if len(lines) > 0 {
			out = append(out, Section{Title: title, Lines: lines})
		}
	}
	return out
}

func cleanText(s string) string {
	s = reTag.ReplaceAllString(s, " ")
	s = html.UnescapeString(s)
	s = strings.ReplaceAll(s, "▶️", "")
	s = strings.ReplaceAll(s, "▶", "")
	s = reSpace.ReplaceAllString(s, " ")
	return strings.TrimSpace(s)
}
