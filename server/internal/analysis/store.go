package analysis

import (
	"compress/gzip"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"log"
	"os"
	"path/filepath"
	"sort"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/pradyotr/ancient/server/internal/opendota"
	"github.com/pradyotr/ancient/server/internal/replay"
)

// ErrNoReplay means the match has no saved timeline, so it can't be analysed yet.
var ErrNoReplay = errors.New("this match's replay hasn't been downloaded")

// Store computes, saves and aggregates reports. Reports are saved as data/analysis/{id}.json and
// computed on request only: there is nothing in the background.
type Store struct {
	dir     string
	replays *replay.Service
	od      *opendota.Client

	mu      sync.Mutex
	reports map[int64]cachedReport // by match id
	loaded  bool
}

type cachedReport struct {
	mod time.Time
	r   *Report
}

func NewStore(dataDir string, replays *replay.Service, od *opendota.Client) (*Store, error) {
	dir := filepath.Join(dataDir, "analysis")
	if err := os.MkdirAll(dir, 0o755); err != nil {
		return nil, err
	}
	return &Store{dir: dir, replays: replays, od: od, reports: map[int64]cachedReport{}}, nil
}

func (s *Store) path(matchID int64) string {
	return filepath.Join(s.dir, fmt.Sprintf("%d.json", matchID))
}

// Get returns the report for a match, computing it if it is missing or out of date: an older
// Version, or computed from older facts than are saved now.
func (s *Store) Get(ctx context.Context, matchID int64) (*Report, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if r := s.loadLocked(matchID); r != nil && r.Version >= Version && r.FactsVersion >= s.replays.FactsVersionOf(matchID) {
		return r, nil
	}
	if _, err := os.Stat(s.replays.TimelinePath(matchID)); err != nil {
		return nil, ErrNoReplay
	}
	tl, err := loadTimeline(s.replays.TimelinePath(matchID))
	if err != nil {
		return nil, fmt.Errorf("read timeline: %w", err)
	}
	var facts *replay.Facts
	if s.replays.FactsVersionOf(matchID) > 0 {
		facts = &replay.Facts{}
		if err := readGzipJSON(s.replays.FactsPath(matchID), facts); err != nil {
			log.Printf("analysis %d: facts: %v", matchID, err)
			facts = nil
		}
	}
	if tl.MatchID == 0 {
		tl.MatchID = matchID
	}
	r := Analyze(tl, facts, s.meta(ctx, matchID))
	if err := s.saveLocked(r); err != nil {
		return nil, err
	}
	return r, nil
}

// Cached returns a saved report without computing anything, or nil.
func (s *Store) Cached(matchID int64) *Report {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.loadLocked(matchID)
}

func (s *Store) loadLocked(matchID int64) *Report {
	st, err := os.Stat(s.path(matchID))
	if err != nil {
		return nil
	}
	if c, ok := s.reports[matchID]; ok && c.mod.Equal(st.ModTime()) {
		return c.r
	}
	b, err := os.ReadFile(s.path(matchID))
	if err != nil {
		return nil
	}
	var r Report
	if json.Unmarshal(b, &r) != nil {
		return nil
	}
	s.reports[matchID] = cachedReport{mod: st.ModTime(), r: &r}
	return &r
}

func (s *Store) saveLocked(r *Report) error {
	b, err := json.Marshal(r)
	if err != nil {
		return err
	}
	path := s.path(r.MatchID)
	if err := os.WriteFile(path+".tmp", b, 0o644); err != nil {
		return err
	}
	if err := os.Rename(path+".tmp", path); err != nil {
		return err
	}
	if st, err := os.Stat(path); err == nil {
		s.reports[r.MatchID] = cachedReport{mod: st.ModTime(), r: r}
	}
	return nil
}

// all loads every saved report.
func (s *Store) allLocked() []*Report {
	entries, _ := os.ReadDir(s.dir)
	var out []*Report
	for _, e := range entries {
		name := e.Name()
		if !strings.HasSuffix(name, ".json") {
			continue
		}
		id, err := strconv.ParseInt(strings.TrimSuffix(name, ".json"), 10, 64)
		if err != nil {
			continue
		}
		if r := s.loadLocked(id); r != nil {
			out = append(out, r)
		}
	}
	return out
}

// meta gets match details from OpenDota (cached). Failures only mean less information.
func (s *Store) meta(ctx context.Context, matchID int64) Meta {
	m := Meta{RankByHero: map[int]int{}, HeroNames: map[string]string{}}
	if s.od == nil {
		return m
	}
	ctx, cancel := context.WithTimeout(ctx, 20*time.Second)
	defer cancel()
	if b, err := s.od.Get(ctx, fmt.Sprintf("/matches/%d", matchID), nil, 365*24*time.Hour); err == nil {
		var match struct {
			StartTime  int64 `json:"start_time"`
			RadiantWin *bool `json:"radiant_win"`
			GameMode   int   `json:"game_mode"`
			Players    []struct {
				HeroID   int  `json:"hero_id"`
				RankTier *int `json:"rank_tier"`
			} `json:"players"`
		}
		if json.Unmarshal(b, &match) == nil {
			m.StartTime, m.RadiantWin, m.GameMode = match.StartTime, match.RadiantWin, match.GameMode
			for _, p := range match.Players {
				if p.RankTier != nil {
					m.RankByHero[p.HeroID] = *p.RankTier
				}
			}
		}
	} else {
		log.Printf("analysis %d: match details: %v", matchID, err)
	}
	if b, err := s.od.Get(ctx, "/constants/heroes", nil, 24*time.Hour); err == nil {
		var heroes map[string]struct {
			Name          string `json:"name"`
			LocalizedName string `json:"localized_name"`
		}
		if json.Unmarshal(b, &heroes) == nil {
			for _, h := range heroes {
				m.HeroNames[h.Name] = h.LocalizedName
			}
		}
	}
	return m
}

// ---------- progress ----------

// Progress is an account's analysed matches, oldest first, with benchmarks and recurring findings.
type Progress struct {
	AccountID int64           `json:"accountId"`
	Defs      []MetricDef     `json:"defs"`
	Matches   []ProgressMatch `json:"matches"`
	// Benchmarks is the average of each metric over the other players in the same matches who had
	// the same role (core or support) as the account. They are the same rank, so this is a
	// rank-matched reference line.
	Benchmarks map[string]float64 `json:"benchmarks"`
	Recurring  []Recurring        `json:"recurring"`
}

type ProgressMatch struct {
	MatchID   int64              `json:"matchId"`
	StartTime int64              `json:"startTime,omitempty"`
	Slot      int                `json:"slot"`
	HeroID    int                `json:"heroId"`
	Won       *bool              `json:"won,omitempty"`
	Lane      string             `json:"lane"`
	LaneRole  string             `json:"laneRole"`
	Position  int                `json:"position"`
	RankTier  int                `json:"rankTier,omitempty"`
	Partial   bool               `json:"partial"`
	Metrics   map[string]float64 `json:"metrics"`
	// Count of findings by severity.
	Severities map[string]int `json:"severities"`
}

// Recurring is a finding code that keeps coming back. Shares are of the matches in each period.
type Recurring struct {
	Code     string `json:"code"`
	Title    string `json:"title"`
	Tip      string `json:"tip"`
	Severity string `json:"severity"` // worst severity seen
	Matches  int    `json:"matches"`  // matches with this finding
	Count    int    `json:"count"`    // times it happened in total
	// Recent is the last 5 matches; earlier is everything before them.
	RecentShare  float64 `json:"recentShare"`
	EarlierShare float64 `json:"earlierShare"`
	EarlierN     int     `json:"earlierN"`
}

const recentMatches = 5

var severityRank = map[string]int{Great: 0, Good: 1, Inaccuracy: 2, Mistake: 3, Blunder: 4}

// Progress aggregates the saved reports that include an account.
func (s *Store) Progress(accountID int64) *Progress {
	s.mu.Lock()
	reports := s.allLocked()
	s.mu.Unlock()

	sort.Slice(reports, func(a, b int) bool {
		if reports[a].StartTime != reports[b].StartTime && reports[a].StartTime > 0 && reports[b].StartTime > 0 {
			return reports[a].StartTime < reports[b].StartTime
		}
		return reports[a].MatchID < reports[b].MatchID
	})

	out := &Progress{AccountID: accountID, Defs: Defs, Benchmarks: map[string]float64{}, Matches: []ProgressMatch{}, Recurring: []Recurring{}}
	sums, counts := map[string]float64{}, map[string]int{}
	codeMatches := map[string][]int{} // code -> indexes into out.Matches
	codeCount := map[string]int{}
	codeWorst := map[string]string{}

	for _, r := range reports {
		var me *PlayerReport
		for k := range r.Players {
			if r.Players[k].AccountID == accountID {
				me = &r.Players[k]
			}
		}
		if me == nil {
			continue
		}
		pm := ProgressMatch{MatchID: r.MatchID, StartTime: r.StartTime, Slot: me.Slot, HeroID: me.HeroID, Won: me.Won,
			Lane: me.Lane, LaneRole: me.LaneRole, Position: me.Position, RankTier: me.RankTier, Partial: r.Partial,
			Metrics: me.Metrics, Severities: map[string]int{}}
		idx := len(out.Matches)
		seen := map[string]bool{}
		for _, f := range me.Findings {
			pm.Severities[f.Severity]++
			if severityRank[f.Severity] < severityRank[Inaccuracy] {
				continue
			}
			codeCount[f.Code]++
			if severityRank[f.Severity] > severityRank[codeWorst[f.Code]] {
				codeWorst[f.Code] = f.Severity
			}
			if !seen[f.Code] {
				seen[f.Code] = true
				codeMatches[f.Code] = append(codeMatches[f.Code], idx)
			}
		}
		out.Matches = append(out.Matches, pm)

		for _, p := range r.Players {
			if p.Slot == me.Slot || isCore(p.Position) != isCore(me.Position) {
				continue
			}
			for k, v := range p.Metrics {
				sums[k] += v
				counts[k]++
			}
		}
	}
	for k, v := range sums {
		out.Benchmarks[k] = v / float64(counts[k])
	}

	total := len(out.Matches)
	recentFrom := total - recentMatches
	if recentFrom < 0 {
		recentFrom = 0
	}
	titles := map[string]FindingDef{}
	for _, d := range FindingDefs {
		titles[d.Code] = d
	}
	for code, idxs := range codeMatches {
		rec := Recurring{Code: code, Title: titles[code].Title, Tip: titles[code].Tip, Severity: codeWorst[code],
			Matches: len(idxs), Count: codeCount[code], EarlierN: recentFrom}
		if rec.Title == "" {
			rec.Title = code
		}
		recent, earlier := 0, 0
		for _, i := range idxs {
			if i >= recentFrom {
				recent++
			} else {
				earlier++
			}
		}
		if n := total - recentFrom; n > 0 {
			rec.RecentShare = float64(recent) / float64(n)
		}
		if recentFrom > 0 {
			rec.EarlierShare = float64(earlier) / float64(recentFrom)
		}
		out.Recurring = append(out.Recurring, rec)
	}
	sort.Slice(out.Recurring, func(a, b int) bool {
		ra, rb := out.Recurring[a], out.Recurring[b]
		if ra.Matches != rb.Matches {
			return ra.Matches > rb.Matches
		}
		if severityRank[ra.Severity] != severityRank[rb.Severity] {
			return severityRank[ra.Severity] > severityRank[rb.Severity]
		}
		return ra.Code < rb.Code
	})
	return out
}

// ---------- file helpers ----------

// skip ignores a JSON value without allocating it (the unit frames are most of a timeline).
type skip struct{}

func (*skip) UnmarshalJSON([]byte) error { return nil }

// loadTimeline reads a saved timeline without its unit frames, which analysis does not use.
func loadTimeline(path string) (*replay.Timeline, error) {
	var lite struct {
		replay.Timeline
		UnitFrames skip `json:"unitFrames"`
	}
	if err := readGzipJSON(path, &lite); err != nil {
		return nil, err
	}
	return &lite.Timeline, nil
}

func readGzipJSON(path string, v any) error {
	f, err := os.Open(path)
	if err != nil {
		return err
	}
	defer f.Close()
	zr, err := gzip.NewReader(f)
	if err != nil {
		return err
	}
	defer zr.Close()
	return json.NewDecoder(zr).Decode(v)
}
