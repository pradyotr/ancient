// Package opendota is a caching client for the OpenDota API (https://docs.opendota.com).
package opendota

import (
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"sync"
	"time"

	"github.com/pradyotr/ancient/server/internal/cache"
)

const defaultBase = "https://api.opendota.com/api"

type Client struct {
	base   string
	apiKey string
	http   *http.Client
	cache  *cache.Disk

	mu       sync.Mutex
	inflight map[string]*call
}

type call struct {
	done chan struct{}
	body []byte
	err  error
}

// StatusError is returned when OpenDota answers with a non-2xx status.
type StatusError struct {
	Code int
	Body string
}

func (e *StatusError) Error() string { return fmt.Sprintf("opendota: HTTP %d: %s", e.Code, e.Body) }

func New(c *cache.Disk, apiKey string) *Client {
	return &Client{
		base:     defaultBase,
		apiKey:   apiKey,
		http:     &http.Client{Timeout: 30 * time.Second},
		cache:    c,
		inflight: map[string]*call{},
	}
}

// Get fetches path (e.g. "/players/123") with query, using the cache if the entry is younger than ttl.
// If OpenDota fails and a stale entry exists, the stale entry is returned.
// ttl <= 0 always fetches.
func (c *Client) Get(ctx context.Context, path string, query url.Values, ttl time.Duration) ([]byte, error) {
	key := path + "?" + query.Encode()
	cached, age, ok := c.cache.Get(key)
	if ok && ttl > 0 && age < ttl {
		return cached, nil
	}

	// Collapse concurrent requests for the same key into one upstream call.
	c.mu.Lock()
	if cl, ok := c.inflight[key]; ok {
		c.mu.Unlock()
		select {
		case <-cl.done:
			return cl.body, cl.err
		case <-ctx.Done():
			return nil, ctx.Err()
		}
	}
	cl := &call{done: make(chan struct{})}
	c.inflight[key] = cl
	c.mu.Unlock()

	cl.body, cl.err = c.do(ctx, http.MethodGet, path, query)
	if cl.err == nil {
		_ = c.cache.Put(key, cl.body)
	} else if ok {
		cl.body, cl.err = cached, nil
	}

	c.mu.Lock()
	delete(c.inflight, key)
	c.mu.Unlock()
	close(cl.done)
	return cl.body, cl.err
}

// Post sends a POST (used for parse requests). Not cached.
func (c *Client) Post(ctx context.Context, path string) ([]byte, error) {
	return c.do(ctx, http.MethodPost, path, nil)
}

// Put stores a value in the cache under the key Get would use, e.g. to pin a parsed match.
func (c *Client) Put(path string, query url.Values, body []byte) {
	_ = c.cache.Put(path+"?"+query.Encode(), body)
}

func (c *Client) do(ctx context.Context, method, path string, query url.Values) ([]byte, error) {
	q := url.Values{}
	for k, v := range query {
		q[k] = v
	}
	if c.apiKey != "" {
		q.Set("api_key", c.apiKey)
	}
	u := c.base + path
	if len(q) > 0 {
		u += "?" + q.Encode()
	}
	req, err := http.NewRequestWithContext(ctx, method, u, nil)
	if err != nil {
		return nil, err
	}
	req.Header.Set("User-Agent", "ancient-server/1.0")
	resp, err := c.http.Do(req)
	if err != nil {
		return nil, err
	}
	defer resp.Body.Close()
	body, err := io.ReadAll(io.LimitReader(resp.Body, 64<<20))
	if err != nil {
		return nil, err
	}
	if resp.StatusCode < 200 || resp.StatusCode > 299 {
		msg := string(body)
		if len(msg) > 200 {
			msg = msg[:200]
		}
		return nil, &StatusError{Code: resp.StatusCode, Body: msg}
	}
	return body, nil
}

// ReplayInfo is the part of /matches/{id} needed to download a replay.
type ReplayInfo struct {
	MatchID    int64   `json:"match_id"`
	Cluster    int     `json:"cluster"`
	ReplaySalt int64   `json:"replay_salt"`
	StartTime  int64   `json:"start_time"`
	Duration   int     `json:"duration"`
	Version    *int    `json:"version"`
	ReplayURL  *string `json:"replay_url"`
}

// Replay fetches the match's replay salt and cluster (always fresh).
func (c *Client) Replay(ctx context.Context, matchID int64) (*ReplayInfo, error) {
	b, err := c.Get(ctx, fmt.Sprintf("/matches/%d", matchID), nil, 0)
	if err != nil {
		return nil, err
	}
	var info ReplayInfo
	if err := json.Unmarshal(b, &info); err != nil {
		return nil, err
	}
	return &info, nil
}
