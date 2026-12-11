// Package analysis turns a parsed replay (the viewer timeline plus replay.Facts) into per-player
// metrics and findings: what went well, what went wrong and when. Results are stored per match and
// aggregated per account to show progression.
//
// Metrics are computed for all 10 players. The other nine are the same rank as the user, so their
// values are a rank-matched benchmark that grows with every analysed match.
package analysis

import (
	"math"

	"github.com/pradyotr/ancient/server/internal/replay"
)

// Version is the analysis format and rule set. Bump it when a metric or finding changes; saved
// reports with an older version are computed again from the saved timeline and facts.
// Version 2 adds last-hit accuracy, contested last hits, stacks and runes from facts version 2.
// Version 3: a death in a teamfight where allies fell first is no longer "isolated", observer
// metrics are left out when the timeline has no observer owners, and kill steals are added.
const Version = 3

// Report is the analysis of one match.
type Report struct {
	Version    int     `json:"version"`
	MatchID    int64   `json:"matchId"`
	StartTime  int64   `json:"startTime,omitempty"` // unix seconds, from OpenDota; 0 if unknown
	Duration   float64 `json:"duration"`            // game clock at the end, seconds
	RadiantWin *bool   `json:"radiantWin,omitempty"`
	GameMode   int     `json:"gameMode,omitempty"`
	// Partial is true when the replay's facts were missing or older than replay.FactsVersion (an
	// older download). Metrics that need newer facts are then missing; downloading the replay again
	// fixes that while Valve still has it.
	Partial bool `json:"partial"`
	// FactsVersion is the version of the facts the report was computed from (0 if none). Some
	// metrics need a newer version than others; see MetricDef.NeedsFacts.
	FactsVersion int            `json:"factsVersion,omitempty"`
	Players      []PlayerReport `json:"players"`

	// Metric definitions, added by the API when it serves a report (not stored).
	Defs []MetricDef `json:"defs,omitempty"`
}

type PlayerReport struct {
	Slot      int    `json:"slot"`
	Team      int    `json:"team"`
	AccountID int64  `json:"accountId"`
	Name      string `json:"name"`
	HeroID    int    `json:"heroId"`
	HeroName  string `json:"heroName"`

	Lane     string `json:"lane"`     // top, mid, bot, jungle, roam
	LaneRole string `json:"laneRole"` // safe, mid, off, jungle, roam
	Position int    `json:"position"` // estimated 1-5
	RankTier int    `json:"rankTier,omitempty"`
	Won      *bool  `json:"won,omitempty"`

	Metrics  map[string]float64 `json:"metrics"`
	Findings []Finding          `json:"findings"`
}

// Severity of a finding, from best to worst.
const (
	Great      = "great"
	Good       = "good"
	Inaccuracy = "inaccuracy"
	Mistake    = "mistake"
	Blunder    = "blunder"
)

// Finding is one thing the player did well or badly. T is the game clock it happened at, so the
// app can open the replay there; it is missing for findings about the whole game.
type Finding struct {
	Code     string   `json:"code"`
	Severity string   `json:"severity"`
	T        *float64 `json:"t,omitempty"`
	Title    string   `json:"title"`
	Detail   string   `json:"detail"`
}

// Meta is match information from OpenDota. Any of it may be missing.
type Meta struct {
	StartTime  int64
	RadiantWin *bool
	GameMode   int
	// Rank tier (e.g. 54 = Legend 4) by hero id.
	RankByHero map[int]int
	// Display names by internal name (npc_dota_hero_nevermore -> Shadow Fiend).
	HeroNames map[string]string
}

// Analyze computes the report for a match. facts may be nil (the report is then partial).
func Analyze(tl *replay.Timeline, facts *replay.Facts, meta Meta) *Report {
	r := &Report{
		Version:    Version,
		MatchID:    tl.MatchID,
		StartTime:  meta.StartTime,
		Duration:   tl.End,
		RadiantWin: meta.RadiantWin,
		GameMode:   meta.GameMode,
		Partial:    facts == nil || facts.Version < replay.FactsVersion,
	}
	if facts != nil {
		r.FactsVersion = facts.Version
	}
	if r.RadiantWin == nil {
		r.RadiantWin = winnerFromBuildings(tl)
	}
	g := newGame(tl, facts)
	g.heroNames = meta.HeroNames
	lanes := g.assignLanes()
	positions := g.assignPositions(lanes)

	// Players without a rank (anonymous or uncalibrated) take the median of the others.
	ranks := make([]int, len(tl.Players))
	var known []int
	for i, p := range tl.Players {
		ranks[i] = meta.RankByHero[p.HeroID]
		if ranks[i] > 0 {
			known = append(known, ranks[i])
		}
	}
	median := medianInt(known)

	for i, p := range tl.Players {
		pr := PlayerReport{
			Slot: p.Slot, Team: p.Team, AccountID: p.AccountID, Name: p.Name, HeroID: p.HeroID, HeroName: p.HeroName,
			Lane: lanes[i], LaneRole: laneRole(lanes[i], p.Team), Position: positions[i], RankTier: ranks[i],
		}
		if r.RadiantWin != nil {
			won := *r.RadiantWin == (p.Team == 2)
			pr.Won = &won
		}
		pr.Metrics = g.metrics(i, lanes)
		r.Players = append(r.Players, pr)
	}
	for i := range r.Players {
		band := bandOf(r.Players[i].RankTier)
		if band == 0 {
			band = bandOf(median)
		}
		r.Players[i].Findings = g.findings(i, r.Players, band)
	}
	return r
}

// winnerFromBuildings returns the team whose Ancient survived, or nil if neither fell.
func winnerFromBuildings(tl *replay.Timeline) *bool {
	for _, b := range tl.Buildings {
		if b.Type == "fort" && b.Death > 0 {
			radiantWin := b.Team == 3
			return &radiantWin
		}
	}
	return nil
}

func medianInt(v []int) int {
	if len(v) == 0 {
		return 0
	}
	s := append([]int(nil), v...)
	for i := 1; i < len(s); i++ {
		for j := i; j > 0 && s[j] < s[j-1]; j-- {
			s[j], s[j-1] = s[j-1], s[j]
		}
	}
	return s[len(s)/2]
}

// ---------- game: timeline helpers shared by metrics and findings ----------

type game struct {
	tl        *replay.Timeline
	facts     *replay.Facts
	heroNames map[string]string

	// Computed once per game from facts version 2.
	lh map[int]*lastHitStats
	st map[int]*stackStats
	// Kill steals, computed once (nil until then, or without facts).
	steals []killSteal
}

func newGame(tl *replay.Timeline, facts *replay.Facts) *game {
	return &game{tl: tl, facts: facts}
}

// frame returns the index of the hero frame at clock t, clamped to the recorded range.
func (g *game) frame(t float64) int {
	i := int(math.Round((t - g.tl.Start) / g.tl.Interval))
	if i < 0 {
		return 0
	}
	if i >= g.tl.Frames {
		return g.tl.Frames - 1
	}
	return i
}

// reaches reports whether the game lasted until clock t.
func (g *game) reaches(t float64) bool { return g.tl.End >= t }

func (g *game) frameTime(i int) float64 { return g.tl.Start + float64(i)*g.tl.Interval }

func (g *game) enemies(i int) []int {
	var out []int
	for j, p := range g.tl.Players {
		if p.Team != g.tl.Players[i].Team {
			out = append(out, j)
		}
	}
	return out
}

func (g *game) allies(i int) []int {
	var out []int
	for j, p := range g.tl.Players {
		if j != i && p.Team == g.tl.Players[i].Team {
			out = append(out, j)
		}
	}
	return out
}

func dist(x1, y1, x2, y2 float64) float64 { return math.Hypot(x1-x2, y1-y2) }
