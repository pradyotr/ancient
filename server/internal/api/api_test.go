package api

import (
	"net/http"
	"net/http/httptest"
	"testing"

	"github.com/pradyotr/ancient/server/internal/analysis"
	"github.com/pradyotr/ancient/server/internal/cache"
	"github.com/pradyotr/ancient/server/internal/opendota"
	"github.com/pradyotr/ancient/server/internal/replay"
)

func testServer(t *testing.T) http.Handler {
	dir := t.TempDir()
	c, err := cache.NewDisk(dir)
	if err != nil {
		t.Fatal(err)
	}
	od := opendota.New(c, "")
	rs, err := replay.NewService(dir, od, 1)
	if err != nil {
		t.Fatal(err)
	}
	as, err := analysis.NewStore(dir, rs, od)
	if err != nil {
		t.Fatal(err)
	}
	return (&Server{Token: "secret-token-123456", OpenDota: od, Replays: rs, Analysis: as}).Handler()
}

func TestAuth(t *testing.T) {
	h := testServer(t)
	cases := []struct {
		path, auth string
		want       int
	}{
		{"/healthz", "", 200},
		{"/api/replays/123", "", 401},
		{"/api/replays/123", "Bearer wrong", 401},
		{"/api/replays/123", "Bearer secret-token-123456", 200},
		{"/api/replays/abc", "Bearer secret-token-123456", 400},
		{"/api/constants/secrets", "Bearer secret-token-123456", 404},
		{"/api/replays/123/timeline", "Bearer secret-token-123456", 404},
		{"/api/analysis/123", "", 401},
		{"/api/analysis/123", "Bearer secret-token-123456", 404},
		{"/api/players/123/progress", "Bearer secret-token-123456", 200},
	}
	for _, c := range cases {
		req := httptest.NewRequest("GET", c.path, nil)
		if c.auth != "" {
			req.Header.Set("Authorization", c.auth)
		}
		rec := httptest.NewRecorder()
		h.ServeHTTP(rec, req)
		if rec.Code != c.want {
			t.Errorf("%s with %q: got %d, want %d (%s)", c.path, c.auth, rec.Code, c.want, rec.Body.String())
		}
	}
}
