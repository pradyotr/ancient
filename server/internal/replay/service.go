package replay

import (
	"compress/gzip"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"github.com/pradyotr/ancient/server/internal/opendota"
)

// Job states.
const (
	StateNone        = "none"        // never requested
	StateQueued      = "queued"      // waiting for a free worker
	StateLocating    = "locating"    // asking OpenDota for the replay location
	StateDownloading = "downloading" // downloading and parsing (they run together as a stream)
	StateReady       = "ready"
	StateFailed      = "failed"
	StateExpired     = "expired" // Valve no longer has the replay
)

// Status is what the app polls while a replay is being prepared.
type Status struct {
	MatchID  int64   `json:"matchId"`
	State    string  `json:"state"`
	Progress float64 `json:"progress"` // 0..1 while downloading
	Message  string  `json:"message,omitempty"`
	Size     int64   `json:"size,omitempty"`    // timeline size in bytes when ready
	Version  int     `json:"version,omitempty"` // format version of the saved timeline
	// Facts is true when analysis facts (FactsVersion or newer) are saved for this match.
	Facts bool `json:"facts,omitempty"`
}

type job struct {
	status   atomic.Value // Status
	read     atomic.Int64
	total    atomic.Int64
	finished chan struct{}
}

func (j *job) set(s Status) { j.status.Store(s) }
func (j *job) get() Status {
	s := j.status.Load().(Status)
	if s.State == StateDownloading {
		if t := j.total.Load(); t > 0 {
			s.Progress = float64(j.read.Load()) / float64(t)
		}
	}
	return s
}

// Service downloads and parses replays on request. Nothing runs unless the app asks for a replay.
type Service struct {
	dir      string
	factsDir string
	od       *opendota.Client
	http     *http.Client
	sem      chan struct{}

	mu   sync.Mutex
	jobs map[int64]*job
}

func NewService(dataDir string, od *opendota.Client, workers int) (*Service, error) {
	dir := filepath.Join(dataDir, "timelines")
	factsDir := filepath.Join(dataDir, "facts")
	for _, d := range []string{dir, factsDir} {
		if err := os.MkdirAll(d, 0o755); err != nil {
			return nil, err
		}
	}
	return &Service{
		dir:      dir,
		factsDir: factsDir,
		od:       od,
		http:     &http.Client{Timeout: 15 * time.Minute},
		sem:      make(chan struct{}, workers),
		jobs:     map[int64]*job{},
	}, nil
}

// TimelinePath is where a finished timeline is stored (gzipped JSON).
func (s *Service) TimelinePath(matchID int64) string {
	return filepath.Join(s.dir, fmt.Sprintf("%d.json.gz", matchID))
}

// FactsPath is where a match's analysis facts are stored (gzipped JSON).
func (s *Service) FactsPath(matchID int64) string {
	return filepath.Join(s.factsDir, fmt.Sprintf("%d.json.gz", matchID))
}

// HasFacts reports whether facts of the current FactsVersion are saved for a match.
func (s *Service) HasFacts(matchID int64) bool {
	return s.FactsVersionOf(matchID) >= FactsVersion
}

// FactsVersionOf returns the version of a match's saved facts, 0 if there are none.
func (s *Service) FactsVersionOf(matchID int64) int {
	return readVersion(s.FactsPath(matchID))
}

// Status reports the state of a match's replay without starting anything.
func (s *Service) Status(matchID int64) Status {
	s.mu.Lock()
	j := s.jobs[matchID]
	s.mu.Unlock()
	if j != nil {
		st := j.get()
		if st.State != StateReady {
			return st
		}
	}
	if st, err := os.Stat(s.TimelinePath(matchID)); err == nil {
		return Status{MatchID: matchID, State: StateReady, Progress: 1, Size: st.Size(),
			Version: s.fileVersion(matchID), Facts: s.HasFacts(matchID)}
	}
	if j != nil {
		return j.get()
	}
	return Status{MatchID: matchID, State: StateNone}
}

// Start begins preparing a replay unless it is ready or already in progress.
// A failed or expired job is retried. A timeline saved in an older format is parsed again; the old
// file is kept (and still served) until the new one is written. With needFacts, a timeline saved
// without current analysis facts is also parsed again.
func (s *Service) Start(matchID int64, needFacts bool) Status {
	st := s.Status(matchID)
	if st.State == StateQueued || st.State == StateLocating || st.State == StateDownloading {
		return st
	}
	if st.State == StateReady && st.Version >= TimelineVersion && (st.Facts || !needFacts) {
		return st
	}
	j := &job{finished: make(chan struct{})}
	j.set(Status{MatchID: matchID, State: StateQueued})
	s.mu.Lock()
	s.jobs[matchID] = j
	s.mu.Unlock()
	go s.run(matchID, j)
	return j.get()
}

func (s *Service) run(matchID int64, j *job) {
	defer close(j.finished)
	s.sem <- struct{}{}
	defer func() { <-s.sem }()

	ctx, cancel := context.WithTimeout(context.Background(), 20*time.Minute)
	defer cancel()

	began := time.Now()
	err := s.prepare(ctx, matchID, j)
	if err != nil {
		var exp *expiredError
		if errors.As(err, &exp) {
			j.set(Status{MatchID: matchID, State: StateExpired, Message: err.Error()})
		} else {
			j.set(Status{MatchID: matchID, State: StateFailed, Message: err.Error()})
		}
		log.Printf("replay %d: %v", matchID, err)
		return
	}
	st, _ := os.Stat(s.TimelinePath(matchID))
	size := int64(0)
	if st != nil {
		size = st.Size()
	}
	j.set(Status{MatchID: matchID, State: StateReady, Progress: 1, Size: size, Version: TimelineVersion,
		Facts: s.HasFacts(matchID)})
	log.Printf("replay %d: ready in %s (%d bytes)", matchID, time.Since(began).Round(time.Millisecond), size)
}

type expiredError struct{ msg string }

func (e *expiredError) Error() string { return e.msg }

func (s *Service) prepare(ctx context.Context, matchID int64, j *job) error {
	j.set(Status{MatchID: matchID, State: StateLocating})
	info, err := s.locate(ctx, matchID)
	if err != nil {
		return err
	}

	// Valve keeps replays for about two weeks.
	if info.StartTime > 0 && time.Since(time.Unix(info.StartTime, 0)) > 30*24*time.Hour {
		return &expiredError{"this match is too old; Valve only keeps replays for about two weeks"}
	}

	url := fmt.Sprintf("http://replay%d.valve.net/570/%d_%d.dem.bz2", info.Cluster, matchID, info.ReplaySalt)
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, url, nil)
	if err != nil {
		return err
	}
	resp, err := s.http.Do(req)
	if err != nil {
		return fmt.Errorf("download replay: %w", err)
	}
	defer resp.Body.Close()
	if resp.StatusCode == http.StatusNotFound || resp.StatusCode == http.StatusForbidden {
		return &expiredError{"Valve no longer has this replay (they keep them for about two weeks)"}
	}
	if resp.StatusCode != http.StatusOK {
		return fmt.Errorf("download replay: HTTP %d", resp.StatusCode)
	}
	j.total.Store(resp.ContentLength)
	j.set(Status{MatchID: matchID, State: StateDownloading})

	// Download, decompress and parse as one stream; the .dem is never written to disk.
	raw, err := Decompress(&countingReader{r: resp.Body, n: &j.read})
	if err != nil {
		return err
	}
	defer raw.Close()
	tl, facts, err := ParseWithFacts(raw, matchID, s.spellRadii(ctx))
	if err != nil {
		return err
	}
	// Facts first: a timeline without facts is still usable, the reverse is not.
	if err := writeGzipJSON(s.FactsPath(matchID), facts); err != nil {
		return err
	}
	return writeGzipJSON(s.TimelinePath(matchID), tl)
}

// spellRadii loads spell areas from OpenDota's constants (cached for a day). Missing constants only
// mean that spells are drawn without their area.
func (s *Service) spellRadii(ctx context.Context) SpellRadii {
	abilities, err := s.od.Get(ctx, "/constants/abilities", nil, 24*time.Hour)
	if err != nil {
		log.Printf("spell radii: abilities: %v", err)
	}
	items, err := s.od.Get(ctx, "/constants/items", nil, 24*time.Hour)
	if err != nil {
		log.Printf("spell radii: items: %v", err)
	}
	return LoadSpellRadii(abilities, items)
}

// fileVersion reads the "version" field at the start of a saved timeline (it is the first field).
// Returns 0 if the file can't be read.
func (s *Service) fileVersion(matchID int64) int {
	return readVersion(s.TimelinePath(matchID))
}

// readVersion reads the "version" field at the start of a gzipped JSON file (it must be the first
// field). Returns 0 if the file can't be read.
func readVersion(path string) int {
	f, err := os.Open(path)
	if err != nil {
		return 0
	}
	defer f.Close()
	zr, err := gzip.NewReader(f)
	if err != nil {
		return 0
	}
	defer zr.Close()
	head := make([]byte, 32)
	n, _ := io.ReadFull(zr, head)
	var v int
	fmt.Sscanf(strings.TrimPrefix(string(head[:n]), `{"version":`), "%d", &v)
	return v
}

// locate gets the replay cluster and salt from OpenDota. If OpenDota doesn't have the salt yet,
// it asks OpenDota to fetch it (a parse request) and waits up to about a minute.
func (s *Service) locate(ctx context.Context, matchID int64) (*opendota.ReplayInfo, error) {
	info, err := s.od.Replay(ctx, matchID)
	if err != nil {
		var se *opendota.StatusError
		if errors.As(err, &se) && se.Code == http.StatusNotFound {
			return nil, fmt.Errorf("OpenDota doesn't know this match yet")
		}
		return nil, err
	}
	if info.ReplaySalt != 0 && info.Cluster != 0 {
		return info, nil
	}
	if _, err := s.od.Post(ctx, fmt.Sprintf("/request/%d", matchID)); err != nil {
		return nil, fmt.Errorf("ask OpenDota for the replay location: %w", err)
	}
	for i := 0; i < 6; i++ {
		select {
		case <-ctx.Done():
			return nil, ctx.Err()
		case <-time.After(10 * time.Second):
		}
		info, err = s.od.Replay(ctx, matchID)
		if err == nil && info.ReplaySalt != 0 && info.Cluster != 0 {
			return info, nil
		}
	}
	return nil, fmt.Errorf("OpenDota doesn't have the replay location yet; try again in a few minutes")
}

// writeGzipJSON writes v as gzipped JSON through a temporary file, so readers never see half a file.
func writeGzipJSON(path string, v any) error {
	tmp := path + ".tmp"
	f, err := os.Create(tmp)
	if err != nil {
		return err
	}
	zw, _ := gzip.NewWriterLevel(f, gzip.BestCompression)
	if err := json.NewEncoder(zw).Encode(v); err != nil {
		f.Close()
		os.Remove(tmp)
		return err
	}
	if err := zw.Close(); err != nil {
		f.Close()
		os.Remove(tmp)
		return err
	}
	if err := f.Close(); err != nil {
		os.Remove(tmp)
		return err
	}
	return os.Rename(tmp, path)
}

type countingReader struct {
	r io.Reader
	n *atomic.Int64
}

func (c *countingReader) Read(p []byte) (int, error) {
	n, err := c.r.Read(p)
	c.n.Add(int64(n))
	return n, err
}
