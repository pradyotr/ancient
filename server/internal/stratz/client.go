// Package stratz is a small caching client for the STRATZ GraphQL API (https://api.stratz.com),
// used for rank-wide hero, item and talent trends. It needs an API token from stratz.com/api.
package stratz

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"strings"
	"sync"
	"time"

	"github.com/pradyotr/ancient/server/internal/cache"
)

const endpoint = "https://api.stratz.com/graphql"

// ErrNoToken is returned when the server has no STRATZ token configured.
var ErrNoToken = errors.New("stratz: no STRATZ_TOKEN configured")

type Client struct {
	token string
	http  *http.Client
	cache *cache.Disk

	// STRATZ allows about 20 requests a second and 250 a minute; requests go one at a time.
	mu sync.Mutex
}

func New(c *cache.Disk, token string) *Client {
	return &Client{token: strings.TrimSpace(token), http: &http.Client{Timeout: 60 * time.Second}, cache: c}
}

// Enabled reports whether a token is configured.
func (c *Client) Enabled() bool { return c != nil && c.token != "" }

// Query runs a GraphQL query and decodes its "data" into out. Results are cached by query text for
// ttl; if STRATZ fails and a stale entry exists, the stale entry is used.
func (c *Client) Query(ctx context.Context, query string, ttl time.Duration, out any) error {
	if !c.Enabled() {
		return ErrNoToken
	}
	key := "graphql:" + query
	if b, age, ok := c.cache.Get(key); ok && age < ttl {
		return json.Unmarshal(b, out)
	}
	c.mu.Lock()
	// Another request may have filled the cache while this one waited.
	if b, age, ok := c.cache.Get(key); ok && age < ttl {
		c.mu.Unlock()
		return json.Unmarshal(b, out)
	}
	data, err := c.do(ctx, query)
	c.mu.Unlock()
	if err != nil {
		if b, _, ok := c.cache.Get(key); ok {
			return json.Unmarshal(b, out)
		}
		return err
	}
	_ = c.cache.Put(key, data)
	return json.Unmarshal(data, out)
}

func (c *Client) do(ctx context.Context, query string) ([]byte, error) {
	body, _ := json.Marshal(map[string]string{"query": query})
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, endpoint, bytes.NewReader(body))
	if err != nil {
		return nil, err
	}
	req.Header.Set("Authorization", "Bearer "+c.token)
	req.Header.Set("Content-Type", "application/json")
	// STRATZ rejects requests without this user agent.
	req.Header.Set("User-Agent", "STRATZ_API")
	resp, err := c.http.Do(req)
	if err != nil {
		return nil, err
	}
	defer resp.Body.Close()
	b, err := io.ReadAll(io.LimitReader(resp.Body, 64<<20))
	if err != nil {
		return nil, err
	}
	if resp.StatusCode/100 != 2 {
		return nil, fmt.Errorf("stratz: HTTP %d: %.200s", resp.StatusCode, b)
	}
	var r struct {
		Data   json.RawMessage `json:"data"`
		Errors []struct {
			Message string `json:"message"`
		} `json:"errors"`
	}
	if err := json.Unmarshal(b, &r); err != nil {
		return nil, fmt.Errorf("stratz: %w", err)
	}
	if len(r.Errors) > 0 {
		return nil, fmt.Errorf("stratz: %s", r.Errors[0].Message)
	}
	if len(r.Data) == 0 || string(r.Data) == "null" {
		return nil, errors.New("stratz: empty response")
	}
	return r.Data, nil
}
