package analysis

import (
	"encoding/json"
	"os"
	"sort"
	"strings"
	"testing"

	"github.com/pradyotr/ancient/server/internal/replay"
)

func TestZone(t *testing.T) {
	for _, c := range []struct {
		x, y float64
		want string
	}{
		{-6800, -6300, "base"}, {6900, 6300, "base"},
		{-6300, 1500, "top"}, {-3000, 6000, "top"},
		{5500, -6200, "bot"}, {6200, -1500, "bot"},
		{-500, -300, "mid"}, {2000, 2200, "mid"},
		{-3000, 1000, "jungle"}, {3000, -1000, "jungle"},
	} {
		if got := zone(c.x, c.y); got != c.want {
			t.Errorf("zone(%v,%v) = %s, want %s", c.x, c.y, got, c.want)
		}
	}
}

func TestBandOf(t *testing.T) {
	for tier, want := range map[int]int{0: bandUnknown, 11: bandLow, 35: bandLow, 41: bandMid, 55: bandMid, 61: bandHigh, 75: bandHigh, 80: bandTop} {
		if got := bandOf(tier); got != want {
			t.Errorf("bandOf(%d) = %d, want %d", tier, got, want)
		}
	}
}

// synthetic builds a 30-minute game: each player stands still at a position, with net worth
// growing at a fixed rate per second.
func synthetic(pos [10][2]int32, nwRate [10]int32) *replay.Timeline {
	tl := &replay.Timeline{Version: replay.TimelineVersion, MatchID: 42, Start: -90, Interval: 0.5}
	frames := int((1800 - tl.Start) / tl.Interval)
	tl.Frames = frames
	tl.End = tl.Start + float64(frames-1)*tl.Interval
	for s := 0; s < 10; s++ {
		p := replay.Player{Slot: s, Team: 2, HeroID: s + 1, HeroName: "npc_dota_hero_test" + string(rune('a'+s)), AccountID: int64(100 + s)}
		if s >= 5 {
			p.Team = 3
		}
		for f := 0; f < frames; f++ {
			t := tl.Start + float64(f)*tl.Interval
			nw := int32(600)
			if t > 0 {
				nw += int32(t) * nwRate[s]
			}
			p.X = append(p.X, pos[s][0])
			p.Y = append(p.Y, pos[s][1])
			p.HP = append(p.HP, 500)
			p.MaxHP = append(p.MaxHP, 500)
			p.Mana = append(p.Mana, 100)
			p.MaxMana = append(p.MaxMana, 100)
			p.Level = append(p.Level, 1)
			p.Alive = append(p.Alive, 1)
			p.NetWorth = append(p.NetWorth, nw)
			p.Gold = append(p.Gold, 300)
			p.XP = append(p.XP, nw)
			p.LastHits = append(p.LastHits, nw/100)
			p.Denies = append(p.Denies, 0)
			p.Kills = append(p.Kills, 0)
			p.Deaths = append(p.Deaths, 0)
			p.Assists = append(p.Assists, 0)
		}
		tl.Players = append(tl.Players, p)
	}
	return tl
}

func TestAnalyzeLanesAndPositions(t *testing.T) {
	// Radiant: 0 safe (bot), 1 mid, 2 off (top), 3 bot support, 4 top support.
	// Dire: 5 safe (top), 6 mid, 7 off (bot), 8 top support, 9 bot support.
	pos := [10][2]int32{{5000, -6300}, {0, 0}, {-6300, 2000}, {5200, -6300}, {-6300, 2200},
		{-2000, 6000}, {500, 500}, {6300, -2000}, {-2200, 6000}, {6300, -2200}}
	rate := [10]int32{10, 9, 8, 3, 2, 7, 9, 8, 2, 3}
	r := Analyze(synthetic(pos, rate), nil, Meta{RankByHero: map[int]int{1: 54}})

	wantLane := []string{"bot", "mid", "top", "bot", "top", "top", "mid", "bot", "top", "bot"}
	wantPos := []int{1, 2, 3, 4, 5, 1, 2, 3, 5, 4}
	for i, p := range r.Players {
		if p.Lane != wantLane[i] || p.Position != wantPos[i] {
			t.Errorf("slot %d: lane %s pos %d, want %s %d", i, p.Lane, p.Position, wantLane[i], wantPos[i])
		}
	}
	// Bottom lane at 10:00: Radiant 0+3 (rates 10+3) vs Dire 7+9 (8+3): 600 s * 2 = +1200.
	if d := r.Players[0].Metrics["lane_nw_delta"]; d != 1200 {
		t.Errorf("lane delta = %v, want 1200", d)
	}
	if w := r.Players[0].Metrics["lane_win"]; w != 1 {
		t.Errorf("lane win = %v", w)
	}
	if w := r.Players[7].Metrics["lane_win"]; w != 0 {
		t.Errorf("enemy lane win = %v", w)
	}
	// Farm 10:00-25:00 at 10 net worth per second = 600 per minute.
	if f := r.Players[0].Metrics["farm_nw_min"]; f != 600 {
		t.Errorf("farm = %v", f)
	}
	if !r.Partial {
		t.Error("report without facts should be partial")
	}
	if _, ok := r.Players[0].Metrics["apm"]; ok {
		t.Error("apm needs facts")
	}
	// Slot 0 has rank 54 (Legend): lane lost threshold 1200, so +1200 is a won lane.
	found := false
	for _, f := range r.Players[0].Findings {
		if f.Code == "lane.won" {
			found = true
		}
	}
	if !found {
		t.Errorf("expected lane.won, got %+v", r.Players[0].Findings)
	}
}

func TestProgress(t *testing.T) {
	dir := t.TempDir()
	s := &Store{dir: dir + "/analysis", reports: map[int64]cachedReport{}}
	os.MkdirAll(s.dir, 0o755)
	won := true
	for k := 0; k < 7; k++ {
		r := &Report{Version: Version, MatchID: int64(1000 + k), StartTime: int64(5000 - k)} // newer match ids are older here
		for slot := 0; slot < 10; slot++ {
			pr := PlayerReport{Slot: slot, AccountID: int64(100 + slot), Position: slot%5 + 1, Won: &won,
				Metrics: map[string]float64{"lh_10": float64(10 * slot)}}
			if slot == 0 && k < 3 {
				pr.Findings = []Finding{{Code: "death.isolated", Severity: Mistake}, {Code: "death.isolated", Severity: Blunder}}
			}
			r.Players = append(r.Players, pr)
		}
		s.mu.Lock()
		if err := s.saveLocked(r); err != nil {
			t.Fatal(err)
		}
		s.mu.Unlock()
	}
	p := s.Progress(100)
	if len(p.Matches) != 7 {
		t.Fatalf("got %d matches", len(p.Matches))
	}
	if p.Matches[0].MatchID != 1006 {
		t.Errorf("matches should be oldest first by start time, got %d first", p.Matches[0].MatchID)
	}
	// Peers with the same role (core): slots 1, 2, 5, 6, 7 -> lh 10, 20, 50, 60, 70.
	if b := p.Benchmarks["lh_10"]; b != 42 {
		t.Errorf("benchmark = %v, want 42", b)
	}
	if len(p.Recurring) != 1 {
		t.Fatalf("recurring = %+v", p.Recurring)
	}
	rec := p.Recurring[0]
	// Matches 1000-1002 are the newest (by start time), so all 3 are in the last 5.
	if rec.Matches != 3 || rec.Count != 6 || rec.Severity != Blunder || rec.RecentShare != 0.6 || rec.EarlierShare != 0 {
		t.Errorf("recurring = %+v", rec)
	}
}

// TestAnalyzeReplay parses a real replay (REPLAY_FILE) and prints the analysis. Compare lanes with
// OpenDota's when it has parsed the match (lane: 1 bottom, 2 mid, 3 top).
func TestAnalyzeReplay(t *testing.T) {
	path := os.Getenv("REPLAY_FILE")
	if path == "" {
		t.Skip("set REPLAY_FILE to a .dem or .dem.bz2 to run")
	}
	f, err := os.Open(path)
	if err != nil {
		t.Fatal(err)
	}
	defer f.Close()
	raw, err := replay.Decompress(f)
	if err != nil {
		t.Fatal(err)
	}
	tl, facts, err := replay.ParseWithFacts(raw, 1, nil)
	if err != nil {
		t.Fatal(err)
	}
	matched := 0
	for _, wk := range facts.WardKills {
		if wk.Ward >= 0 {
			matched++
		}
	}
	t.Logf("facts: hero damage %d, creep kills %d, ward kills %d (%d matched to wards of %d), purchases %d, runes %d, stacks %d",
		len(facts.HeroDamage), len(facts.CreepKills), len(facts.WardKills), matched, len(tl.Wards), len(facts.Purchases), len(facts.Runes), len(facts.Stacks))
	if len(facts.HeroDamage) == 0 || len(facts.CreepKills) == 0 || len(facts.Purchases) == 0 {
		t.Error("facts are missing damage, creep kills or purchases")
	}
	for s, mins := range facts.OrdersPerMinute {
		n := 0
		for _, c := range mins {
			n += c
		}
		if n == 0 {
			t.Errorf("slot %d: no orders", s)
		}
	}
	// Compare last hits from facts with the timeline's counter.
	for _, p := range tl.Players {
		direct := 0
		for _, c := range facts.CreepKills {
			if c.Slot == p.Slot && c.Direct && !c.Deny {
				direct++
			}
		}
		t.Logf("slot %d: last hits timeline %d, facts %d", p.Slot, p.LastHits[tl.Frames-1], direct)
	}

	r := Analyze(tl, facts, Meta{})
	for _, p := range r.Players {
		keys := make([]string, 0, len(p.Metrics))
		for k := range p.Metrics {
			keys = append(keys, k)
		}
		sort.Strings(keys)
		var sb strings.Builder
		for _, k := range keys {
			sb.WriteString(k)
			sb.WriteString("=")
			b, _ := json.Marshal(p.Metrics[k])
			sb.Write(b)
			sb.WriteString(" ")
		}
		t.Logf("slot %d %-28s lane %-6s %-6s pos %d\n    %s", p.Slot, p.HeroName, p.Lane, p.LaneRole, p.Position, sb.String())
		for _, f := range p.Findings {
			tt := -1.0
			if f.T != nil {
				tt = *f.T
			}
			t.Logf("    [%s] %s (%s) t=%.0f: %s", f.Severity, f.Title, f.Code, tt, f.Detail)
		}
	}
	if os.Getenv("ANALYSIS_OUT") != "" {
		b, _ := json.Marshal(r)
		os.WriteFile(os.Getenv("ANALYSIS_OUT"), b, 0o644)
	}
}

func TestLastHits(t *testing.T) {
	// Slot 0 (Radiant) and slot 5 (Dire). Creep 10 is a Dire creep, creep 11 a Radiant creep.
	f := &replay.Facts{Version: 2,
		CreepAttacks: []replay.CreepAttack{
			{T: 100, Slot: 0, Creep: 10, HP: 80, MaxHP: 550, Damage: 50},              // low: attempt, secured
			{T: 100.5, Slot: 5, Creep: 10, HP: 70, MaxHP: 550, Damage: 50, Own: true}, // deny attempt: contested
			{T: 200, Slot: 0, Creep: 11, HP: 90, MaxHP: 550, Damage: 50, Own: true},   // deny attempt, missed
			{T: 300, Slot: 0, Creep: 10, HP: 400, MaxHP: 550, Damage: 50},             // not low: ignored
			{T: 700, Slot: 0, Creep: 12, HP: 60, MaxHP: 550, Damage: 50},              // after lane, missed
		},
		CreepDeaths: []replay.CreepDeath{
			{T: 101, Creep: 10, Team: 3, Killer: 0, Owner: 0},
			{T: 201, Creep: 11, Team: 2, Killer: -1, Owner: -1},
			{T: 305, Creep: 10, Team: 3, Killer: 5, Owner: 5},  // index reused: a later creep, a deny by slot 5
			{T: 400, Creep: 13, Team: 3, Killer: -1, Owner: 0}, // a summon of slot 0 got it: counts for 0
			{T: 701, Creep: 12, Team: 3, Killer: 5, Owner: 5},
		},
	}
	st := lastHits(f, map[int]int{0: 2, 5: 3})
	a := st[0]
	if a.laneAttempts != 3 || a.laneSecured != 2 {
		t.Errorf("slot 0 lane: %d of %d, want 2 of 3", a.laneSecured, a.laneAttempts)
	}
	if a.attempts != 4 || a.secured != 2 {
		t.Errorf("slot 0 game: %d of %d, want 2 of 4", a.secured, a.attempts)
	}
	// Creeps 10 (won) and 12 (slot 5 took it a second after slot 0 went for it).
	if a.contested != 2 || a.contestedWon != 1 {
		t.Errorf("slot 0 contested: %d of %d", a.contestedWon, a.contested)
	}
	b := st[5]
	if b.contested != 2 || b.contestedWon != 1 {
		t.Errorf("slot 5 contested: %d of %d", b.contestedWon, b.contested)
	}
}

func TestStacks(t *testing.T) {
	f := &replay.Facts{Version: 2,
		NeutralSpawns: []replay.NeutralSpawn{{T: 60, Camp: 0}, {T: 60, Camp: 1, End: 175}},
		NeutralAggro: []replay.NeutralAggro{
			{T: 113, Slot: 3, Spawn: 0, Camp: 0}, // 2:00 stacked
			{T: 172, Slot: 3, Spawn: 1, Camp: 1}, // creep killed at 2:55: farming, not an attempt
			{T: 233, Slot: 3, Spawn: 0, Camp: 0}, // 4:00 failed
			{T: 250, Slot: 3, Spawn: 0, Camp: 0}, // too early for 5:00
		},
		Counters: make([]map[string][][2]int, 10),
	}
	f.Counters[3] = map[string][][2]int{"campsStacked": {{1200, 1}, {3600, 3}}} // 2:00, and 2 camps at 6:00 without an order
	s := stacks(f)[3]
	if s.attempts != 3 || s.stacked != 2 || s.stacks != 3 || len(s.failedT) != 1 || s.failedT[0] != 240 {
		t.Errorf("got %+v", s)
	}
}

// kill adds a kill event and marks the victim dead from that moment for 30 seconds.
func kill(tl *replay.Timeline, t float64, killer, victim int) {
	tl.Events = append(tl.Events, replay.Event{T: t, Type: "kill", Killer: killer, Victim: victim})
	p := &tl.Players[victim]
	for f := range p.Alive {
		if ft := tl.Start + float64(f)*tl.Interval; ft >= t && ft < t+30 {
			p.Alive[f] = 0
		}
	}
}

func TestIsolatedDeathsInTeamfight(t *testing.T) {
	var pos [10][2]int32
	for s := range pos {
		pos[s] = [2]int32{int32(-12000 + 3000*s), 6000} // spread far apart
	}
	var rate [10]int32
	tl := synthetic(pos, rate)
	// Player 1 stands next to player 0 but dies 10 s before them: same fight, not alone.
	tl.Players[1].X = append([]int32(nil), tl.Players[0].X...)
	tl.Players[1].Y = append([]int32(nil), tl.Players[0].Y...)
	for f := range tl.Players[1].X {
		tl.Players[1].X[f] += 500
	}
	kill(tl, 900, 5, 1)
	kill(tl, 910, 5, 0)
	// Player 2 dies alone, far from everyone.
	kill(tl, 1200, 6, 2)
	g := newGame(tl, nil)
	if got := g.isolatedDeaths(0); len(got) != 0 {
		t.Errorf("player 0 died after an ally in the same fight, got %d isolated deaths", len(got))
	}
	if got := g.isolatedDeaths(2); len(got) != 1 {
		t.Errorf("player 2 died alone, got %d isolated deaths", len(got))
	}
}

func TestKillSteals(t *testing.T) {
	var pos [10][2]int32
	var rate [10]int32
	tl := synthetic(pos, rate)
	facts := &replay.Facts{Version: replay.FactsVersion}
	dmg := func(t float64, a, v, d int) {
		facts.HeroDamage = append(facts.HeroDamage, replay.HeroDamage{T: t, Attacker: a, Target: v, Value: d})
	}
	// Kill at 600: player 0 did 900 damage, player 3 did 100 and got the last hit. Player 0 alive.
	dmg(590, 0, 5, 900)
	dmg(599, 3, 5, 100)
	kill(tl, 600, 3, 5)
	// Kill at 900: player 0 did most damage but had died first; not a steal.
	dmg(890, 0, 6, 900)
	dmg(899, 3, 6, 100)
	kill(tl, 895, 7, 0)
	kill(tl, 900, 3, 6)
	// Kill at 1200: damage old (more than 20 s before); not counted.
	dmg(1100, 0, 7, 900)
	dmg(1199, 3, 7, 100)
	kill(tl, 1200, 3, 7)

	g := newGame(tl, facts)
	steals := g.killSteals()
	if len(steals) != 1 || steals[0].Thief != 3 || steals[0].Owner != 0 || steals[0].T != 600 {
		t.Fatalf("steals = %+v, want one at 600 by 3 from 0", steals)
	}
	m := map[string]float64{}
	g.factMetrics(3, m)
	if m["kills_stolen"] != 1 {
		t.Errorf("kills_stolen = %v, want 1", m["kills_stolen"])
	}
	m = map[string]float64{}
	g.factMetrics(0, m)
	if m["kills_lost"] != 1 {
		t.Errorf("kills_lost = %v, want 1", m["kills_lost"])
	}
}
