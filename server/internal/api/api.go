// Package api is the HTTP API the iOS app talks to.
package api

import (
	"context"
	"crypto/subtle"
	"encoding/json"
	"errors"
	"fmt"
	"log"
	"net/http"
	"net/url"
	"os"
	"strconv"
	"strings"
	"time"

	"github.com/pradyotr/ancient/server/internal/analysis"
	"github.com/pradyotr/ancient/server/internal/opendota"
	"github.com/pradyotr/ancient/server/internal/replay"
	"github.com/pradyotr/ancient/server/internal/trends"
	"github.com/pradyotr/ancient/server/internal/voicelines"
)

type Server struct {
	Token      string
	OpenDota   *opendota.Client
	Replays    *replay.Service
	Analysis   *analysis.Store
	Voicelines *voicelines.Client
	Trends     *trends.Service // nil or disabled without a STRATZ token
}

// Constants the app may request (OpenDota /constants/{name}).
var allowedConstants = map[string]bool{
	"heroes": true, "items": true, "abilities": true, "hero_abilities": true, "ability_ids": true,
	"game_mode": true, "lobby_type": true, "patch": true, "region": true, "item_ids": true,
	"hero_lore": true, "aghs_desc": true, "neutral_abilities": true, "player_colors": true,
}

// Fields requested for match lists, to keep responses small.
var matchListFields = []string{
	"match_id", "player_slot", "radiant_win", "duration", "game_mode", "lobby_type", "hero_id",
	"start_time", "version", "kills", "deaths", "assists", "average_rank", "leaver_status",
	"party_size", "hero_variant", "item_0", "item_1", "item_2", "item_3", "item_4", "item_5",
	"gold_per_min", "xp_per_min", "last_hits", "hero_damage", "tower_damage", "hero_healing", "level",
}

func (s *Server) Handler() http.Handler {
	mux := http.NewServeMux()
	mux.HandleFunc("GET /healthz", func(w http.ResponseWriter, r *http.Request) {
		w.Write([]byte("ok"))
	})

	api := http.NewServeMux()
	api.HandleFunc("GET /api/players/{id}", s.player)
	api.HandleFunc("GET /api/players/{id}/matches", s.playerMatches)
	api.HandleFunc("GET /api/players/{id}/heroes", s.proxy("/players/%s/heroes", time.Hour))
	api.HandleFunc("GET /api/players/{id}/peers", s.proxy("/players/%s/peers", time.Hour))
	api.HandleFunc("GET /api/players/{id}/totals", s.proxy("/players/%s/totals", time.Hour))
	api.HandleFunc("GET /api/players/{id}/counts", s.proxy("/players/%s/counts", time.Hour))
	api.HandleFunc("GET /api/players/{id}/ratings", s.proxy("/players/%s/ratings", time.Hour))
	api.HandleFunc("GET /api/search", s.search)
	api.HandleFunc("GET /api/matches/{id}", s.match)
	api.HandleFunc("POST /api/matches/{id}/parse", s.requestParse)
	api.HandleFunc("GET /api/constants/{name}", s.constants)
	api.HandleFunc("GET /api/voicelines/{hero}", s.voicelines)
	api.HandleFunc("GET /api/replays/{id}", s.replayStatus)
	api.HandleFunc("POST /api/replays/{id}", s.replayStart)
	api.HandleFunc("GET /api/replays/{id}/timeline", s.replayTimeline)
	api.HandleFunc("POST /api/analysis/{id}", s.analysisStart)
	api.HandleFunc("GET /api/analysis/{id}", s.analysisGet)
	api.HandleFunc("GET /api/players/{id}/progress", s.progress)
	api.HandleFunc("GET /api/trends/heroes", s.trendsHeroes)
	api.HandleFunc("GET /api/trends/heroes/{id}", s.trendsHero)
	mux.Handle("/api/", s.auth(api))

	return logRequests(mux)
}

func (s *Server) auth(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		got := strings.TrimPrefix(r.Header.Get("Authorization"), "Bearer ")
		if subtle.ConstantTimeCompare([]byte(got), []byte(s.Token)) != 1 {
			writeError(w, http.StatusUnauthorized, "wrong or missing token")
			return
		}
		next.ServeHTTP(w, r)
	})
}

func logRequests(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		start := time.Now()
		rw := &statusWriter{ResponseWriter: w, code: 200}
		next.ServeHTTP(rw, r)
		if r.URL.Path != "/healthz" {
			log.Printf("%s %s %d %s", r.Method, r.URL.Path, rw.code, time.Since(start).Round(time.Millisecond))
		}
	})
}

type statusWriter struct {
	http.ResponseWriter
	code int
}

func (w *statusWriter) WriteHeader(code int) {
	w.code = code
	w.ResponseWriter.WriteHeader(code)
}

// ---------- helpers ----------

func writeJSONBytes(w http.ResponseWriter, b []byte) {
	w.Header().Set("Content-Type", "application/json")
	w.Write(b)
}

func writeJSON(w http.ResponseWriter, code int, v any) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(code)
	json.NewEncoder(w).Encode(v)
}

func writeError(w http.ResponseWriter, code int, msg string) {
	writeJSON(w, code, map[string]string{"error": msg})
}

func upstreamError(w http.ResponseWriter, err error) {
	var se *opendota.StatusError
	if errors.As(err, &se) {
		code := http.StatusBadGateway
		if se.Code == http.StatusNotFound || se.Code == http.StatusTooManyRequests {
			code = se.Code
		}
		writeError(w, code, se.Error())
		return
	}
	writeError(w, http.StatusBadGateway, err.Error())
}

func idParam(r *http.Request) (int64, bool) {
	id, err := strconv.ParseInt(r.PathValue("id"), 10, 64)
	return id, err == nil && id > 0
}

func (s *Server) proxy(pathFmt string, ttl time.Duration) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		id, ok := idParam(r)
		if !ok {
			writeError(w, http.StatusBadRequest, "bad id")
			return
		}
		b, err := s.OpenDota.Get(r.Context(), fmt.Sprintf(pathFmt, strconv.FormatInt(id, 10)), r.URL.Query(), ttl)
		if err != nil {
			upstreamError(w, err)
			return
		}
		writeJSONBytes(w, b)
	}
}

// ---------- handlers ----------

// player combines the profile and win/loss into one response.
func (s *Server) player(w http.ResponseWriter, r *http.Request) {
	id, ok := idParam(r)
	if !ok {
		writeError(w, http.StatusBadRequest, "bad id")
		return
	}
	ctx := r.Context()
	profile, err := s.OpenDota.Get(ctx, fmt.Sprintf("/players/%d", id), nil, 10*time.Minute)
	if err != nil {
		upstreamError(w, err)
		return
	}
	wl, err := s.OpenDota.Get(ctx, fmt.Sprintf("/players/%d/wl", id), nil, 10*time.Minute)
	if err != nil {
		upstreamError(w, err)
		return
	}
	writeJSON(w, http.StatusOK, map[string]json.RawMessage{"player": profile, "wl": wl})
}

func (s *Server) playerMatches(w http.ResponseWriter, r *http.Request) {
	id, ok := idParam(r)
	if !ok {
		writeError(w, http.StatusBadRequest, "bad id")
		return
	}
	q := url.Values{}
	limit, _ := strconv.Atoi(r.URL.Query().Get("limit"))
	if limit <= 0 || limit > 100 {
		limit = 30
	}
	offset, _ := strconv.Atoi(r.URL.Query().Get("offset"))
	q.Set("limit", strconv.Itoa(limit))
	q.Set("offset", strconv.Itoa(offset))
	q.Set("significant", "0") // include turbo and other modes
	for _, k := range []string{"hero_id", "game_mode", "lobby_type", "win"} {
		if v := r.URL.Query().Get(k); v != "" {
			q.Set(k, v)
		}
	}
	for _, f := range matchListFields {
		q.Add("project", f)
	}
	ttl := 2 * time.Minute
	if offset > 0 {
		ttl = 30 * time.Minute
	}
	b, err := s.OpenDota.Get(r.Context(), fmt.Sprintf("/players/%d/matches", id), q, ttl)
	if err != nil {
		upstreamError(w, err)
		return
	}
	writeJSONBytes(w, b)
}

func (s *Server) search(w http.ResponseWriter, r *http.Request) {
	name := strings.TrimSpace(r.URL.Query().Get("q"))
	if len(name) < 2 {
		writeError(w, http.StatusBadRequest, "query too short")
		return
	}
	q := url.Values{}
	q.Set("q", name)
	b, err := s.OpenDota.Get(r.Context(), "/search", q, time.Hour)
	if err != nil {
		upstreamError(w, err)
		return
	}
	writeJSONBytes(w, b)
}

// match returns OpenDota's match details. Parsed matches never change, so they are cached for good.
func (s *Server) match(w http.ResponseWriter, r *http.Request) {
	id, ok := idParam(r)
	if !ok {
		writeError(w, http.StatusBadRequest, "bad id")
		return
	}
	path := fmt.Sprintf("/matches/%d", id)
	ttl := time.Minute
	if r.URL.Query().Get("fresh") == "1" {
		ttl = 0
	}
	if ttl > 0 {
		// A parsed match (it has a version) never changes, so a cached copy of one is always good.
		if b, err := s.OpenDota.Get(r.Context(), path, nil, 365*24*time.Hour); err == nil && isParsed(b) {
			writeJSONBytes(w, b)
			return
		}
	}
	b, err := s.OpenDota.Get(r.Context(), path, nil, ttl)
	if err != nil {
		upstreamError(w, err)
		return
	}
	writeJSONBytes(w, b)
}

func isParsed(match []byte) bool {
	var head struct {
		Version *int `json:"version"`
	}
	return json.Unmarshal(match, &head) == nil && head.Version != nil
}

func (s *Server) requestParse(w http.ResponseWriter, r *http.Request) {
	id, ok := idParam(r)
	if !ok {
		writeError(w, http.StatusBadRequest, "bad id")
		return
	}
	b, err := s.OpenDota.Post(r.Context(), fmt.Sprintf("/request/%d", id))
	if err != nil {
		upstreamError(w, err)
		return
	}
	writeJSONBytes(w, b)
}

func (s *Server) constants(w http.ResponseWriter, r *http.Request) {
	name := r.PathValue("name")
	if !allowedConstants[name] {
		writeError(w, http.StatusNotFound, "unknown constants")
		return
	}
	b, err := s.OpenDota.Get(r.Context(), "/constants/"+name, nil, 24*time.Hour)
	if err != nil {
		upstreamError(w, err)
		return
	}
	writeJSONBytes(w, b)
}

func (s *Server) voicelines(w http.ResponseWriter, r *http.Request) {
	hero := strings.TrimSpace(r.PathValue("hero"))
	if hero == "" || len(hero) > 64 {
		writeError(w, http.StatusBadRequest, "bad hero name")
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 45*time.Second)
	defer cancel()
	h, err := s.Voicelines.Get(ctx, hero)
	if err != nil {
		writeError(w, http.StatusBadGateway, err.Error())
		return
	}
	writeJSON(w, http.StatusOK, h)
}

func (s *Server) replayStatus(w http.ResponseWriter, r *http.Request) {
	id, ok := idParam(r)
	if !ok {
		writeError(w, http.StatusBadRequest, "bad id")
		return
	}
	writeJSON(w, http.StatusOK, s.Replays.Status(id))
}

func (s *Server) replayStart(w http.ResponseWriter, r *http.Request) {
	id, ok := idParam(r)
	if !ok {
		writeError(w, http.StatusBadRequest, "bad id")
		return
	}
	writeJSON(w, http.StatusAccepted, s.Replays.Start(id, false))
}

// replayTimeline serves the gzipped timeline as-is (application/gzip). The app keeps it gzipped on disk.
func (s *Server) replayTimeline(w http.ResponseWriter, r *http.Request) {
	id, ok := idParam(r)
	if !ok {
		writeError(w, http.StatusBadRequest, "bad id")
		return
	}
	f, err := os.Open(s.Replays.TimelinePath(id))
	if err != nil {
		writeError(w, http.StatusNotFound, "timeline not ready")
		return
	}
	defer f.Close()
	st, _ := f.Stat()
	w.Header().Set("Content-Type", "application/gzip")
	http.ServeContent(w, r, "timeline.json.gz", st.ModTime(), f)
}

// analysisStart makes sure a match can be analysed: it downloads the replay, or downloads it again
// when the saved timeline has no analysis facts. It returns the replay status; once that is ready
// (or failed with an older timeline still saved), the app gets GET /api/analysis/{id}.
func (s *Server) analysisStart(w http.ResponseWriter, r *http.Request) {
	id, ok := idParam(r)
	if !ok {
		writeError(w, http.StatusBadRequest, "bad id")
		return
	}
	st := s.Replays.Start(id, true)
	if st.State == replay.StateReady {
		if _, err := s.Analysis.Get(r.Context(), id); err != nil {
			writeError(w, http.StatusInternalServerError, err.Error())
			return
		}
	}
	writeJSON(w, http.StatusAccepted, st)
}

func (s *Server) analysisGet(w http.ResponseWriter, r *http.Request) {
	id, ok := idParam(r)
	if !ok {
		writeError(w, http.StatusBadRequest, "bad id")
		return
	}
	rep, err := s.Analysis.Get(r.Context(), id)
	if errors.Is(err, analysis.ErrNoReplay) {
		writeError(w, http.StatusNotFound, err.Error())
		return
	}
	if err != nil {
		writeError(w, http.StatusInternalServerError, err.Error())
		return
	}
	out := *rep // the stored report is shared; don't modify it
	out.Defs = analysis.Defs
	writeJSON(w, http.StatusOK, out)
}

func (s *Server) progress(w http.ResponseWriter, r *http.Request) {
	id, ok := idParam(r)
	if !ok {
		writeError(w, http.StatusBadRequest, "bad id")
		return
	}
	writeJSON(w, http.StatusOK, s.Analysis.Progress(id))
}

// ---------- trends (STRATZ) ----------

// trendsBracket reads ?bracket=, default LEGEND_ANCIENT. It writes the error itself.
func (s *Server) trendsBracket(w http.ResponseWriter, r *http.Request) (string, bool) {
	if !s.Trends.Enabled() {
		writeError(w, http.StatusServiceUnavailable, "trends need a STRATZ_TOKEN on the server")
		return "", false
	}
	b := r.URL.Query().Get("bracket")
	if b == "" {
		b = "LEGEND_ANCIENT"
	}
	if !trends.ValidBracket(b) {
		writeError(w, http.StatusBadRequest, "unknown bracket")
		return "", false
	}
	return b, true
}

func (s *Server) trendsHeroes(w http.ResponseWriter, r *http.Request) {
	b, ok := s.trendsBracket(w, r)
	if !ok {
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 90*time.Second)
	defer cancel()
	t, err := s.Trends.Heroes(ctx, b)
	if err != nil {
		log.Printf("trends heroes %s: %v", b, err)
		writeError(w, http.StatusBadGateway, err.Error())
		return
	}
	writeJSON(w, http.StatusOK, t)
}

func (s *Server) trendsHero(w http.ResponseWriter, r *http.Request) {
	id, ok := idParam(r)
	if !ok || id > 1000 {
		writeError(w, http.StatusBadRequest, "bad hero id")
		return
	}
	b, ok := s.trendsBracket(w, r)
	if !ok {
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 120*time.Second)
	defer cancel()
	d, err := s.Trends.Hero(ctx, int(id), b)
	if err != nil {
		log.Printf("trends hero %d %s: %v", id, b, err)
		writeError(w, http.StatusBadGateway, err.Error())
		return
	}
	writeJSON(w, http.StatusOK, d)
}
