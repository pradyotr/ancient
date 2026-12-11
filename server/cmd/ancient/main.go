// Command ancient is the backend for the Ancient iOS app.
//
// Environment:
//
//	API_TOKEN         required; the app sends it as "Authorization: Bearer <token>"
//	PORT              default 8080
//	DATA_DIR          default ./data (cache, replay timelines, facts and analysis reports)
//	OPENDOTA_API_KEY  optional; raises OpenDota rate limits
//	REPLAY_WORKERS    default 2; replays parsed at the same time
//	STRATZ_TOKEN      optional; STRATZ API token (stratz.com/api) for rank trends
package main

import (
	"context"
	"log"
	"net/http"
	"os"
	"os/signal"
	"path/filepath"
	"strconv"
	"syscall"
	"time"

	"github.com/pradyotr/ancient/server/internal/analysis"
	"github.com/pradyotr/ancient/server/internal/api"
	"github.com/pradyotr/ancient/server/internal/cache"
	"github.com/pradyotr/ancient/server/internal/opendota"
	"github.com/pradyotr/ancient/server/internal/replay"
	"github.com/pradyotr/ancient/server/internal/stratz"
	"github.com/pradyotr/ancient/server/internal/trends"
	"github.com/pradyotr/ancient/server/internal/voicelines"
)

func main() {
	token := os.Getenv("API_TOKEN")
	if len(token) < 16 {
		log.Fatal("API_TOKEN must be set (at least 16 characters)")
	}
	port := env("PORT", "8080")
	dataDir := env("DATA_DIR", "data")
	workers, _ := strconv.Atoi(env("REPLAY_WORKERS", "2"))
	if workers < 1 {
		workers = 1
	}

	odCache, err := cache.NewDisk(filepath.Join(dataDir, "cache", "opendota"))
	if err != nil {
		log.Fatal(err)
	}
	wikiCache, err := cache.NewDisk(filepath.Join(dataDir, "cache", "wiki"))
	if err != nil {
		log.Fatal(err)
	}
	od := opendota.New(odCache, os.Getenv("OPENDOTA_API_KEY"))
	szCache, err := cache.NewDisk(filepath.Join(dataDir, "cache", "stratz"))
	if err != nil {
		log.Fatal(err)
	}
	trendSvc := &trends.Service{SZ: stratz.New(szCache, os.Getenv("STRATZ_TOKEN")), OD: od}
	if !trendSvc.Enabled() {
		log.Printf("STRATZ_TOKEN not set: rank trends are off")
	}
	replays, err := replay.NewService(dataDir, od, workers)
	if err != nil {
		log.Fatal(err)
	}
	reports, err := analysis.NewStore(dataDir, replays, od)
	if err != nil {
		log.Fatal(err)
	}

	srv := &http.Server{
		Addr: ":" + port,
		Handler: (&api.Server{
			Token:      token,
			OpenDota:   od,
			Replays:    replays,
			Analysis:   reports,
			Voicelines: voicelines.New(wikiCache),
			Trends:     trendSvc,
		}).Handler(),
		ReadHeaderTimeout: 10 * time.Second,
	}

	go func() {
		log.Printf("listening on :%s (data in %s)", port, dataDir)
		if err := srv.ListenAndServe(); err != nil && err != http.ErrServerClosed {
			log.Fatal(err)
		}
	}()

	stop := make(chan os.Signal, 1)
	signal.Notify(stop, syscall.SIGINT, syscall.SIGTERM)
	<-stop
	ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()
	srv.Shutdown(ctx)
}

func env(key, def string) string {
	if v := os.Getenv(key); v != "" {
		return v
	}
	return def
}
