package analysis

import (
	"fmt"
	"math"
	"strings"
)

// Rank bands. Thresholds are stricter at higher ranks: a 1000 gold lane deficit is normal noise in
// Herald but a lost lane in Divine.
const (
	bandUnknown = 0
	bandLow     = 1 // Herald, Guardian, Crusader
	bandMid     = 2 // Archon, Legend
	bandHigh    = 3 // Ancient, Divine
	bandTop     = 4 // Immortal
)

// bandOf maps an OpenDota rank tier (11 = Herald 1 ... 80 = Immortal) to a band.
func bandOf(rankTier int) int {
	switch medal := rankTier / 10; {
	case rankTier <= 0:
		return bandUnknown
	case medal <= 3:
		return bandLow
	case medal <= 5:
		return bandMid
	case medal <= 7:
		return bandHigh
	default:
		return bandTop
	}
}

type thresholds struct {
	laneLost    float64 // lane net worth deficit at 10:00 that counts as a lost lane
	coreLH10    float64 // good last hits at 10:00 for a core
	unspentGold float64 // gold carried for too long
	lhAccuracy  float64 // usual last-hit accuracy in lane for a core
}

var bandThresholds = map[int]thresholds{
	bandLow:  {laneLost: 1500, coreLH10: 32, unspentGold: 1800, lhAccuracy: 0.62},
	bandMid:  {laneLost: 1200, coreLH10: 42, unspentGold: 2000, lhAccuracy: 0.72},
	bandHigh: {laneLost: 1000, coreLH10: 52, unspentGold: 2200, lhAccuracy: 0.78},
	bandTop:  {laneLost: 800, coreLH10: 60, unspentGold: 2500, lhAccuracy: 0.84},
}

// FindingDef is the general description of a finding code, for the recurring-mistakes list.
type FindingDef struct {
	Code  string `json:"code"`
	Title string `json:"title"`
	Tip   string `json:"tip"`
}

var FindingDefs = []FindingDef{
	{"lane.lost", "Lost the lane", "Trade only when your lane partner can follow up, pull or block to keep the lane near your tower, and ask for help early."},
	{"lane.won", "Won the lane", ""},
	{"lane.low_cs", "Low last hits in lane", "Focus on last hits first and harass second. Practise last hitting in a demo game with your hero."},
	{"lane.good_cs", "Strong last hitting", ""},
	{"lane.lh_accuracy_low", "Missed many last hits you went for", "Time your attack to the creep's health and your attack animation; don't start too early. Practise in a demo game against your lane's creep waves."},
	{"lane.lh_accuracy_good", "Accurate last hitting", ""},
	{"lane.contested_lost", "Lost most contested last hits", "When the enemy goes for the same creep, use your attack range and animation advantage, or deny instead."},
	{"lane.contested_won", "Won most contested last hits", ""},
	{"farm.stacks", "Stacked camps", ""},
	{"farm.stack_fail", "Stack attempts that failed", "Pull the camp at about :53-:55 (earlier for ranged heroes) and walk out of the camp area until the minute mark."},
	{"death.isolated_deep", "Died alone in enemy territory", "Don't go past the river alone without vision or a reason. Farm the safe side of the map."},
	{"death.isolated", "Died alone", "Check the minimap before farming far lanes; missing enemies are probably coming for you."},
	{"death.early", "Died in the laning phase", "Respect the enemy's kill threat: stay out of range when their spells are ready and keep regen."},
	{"death.unspent_gold", "Died with a lot of unspent gold", "Buy or buy back before risky moves, so gold isn't lost on death."},
	{"gold.unspent", "Carried gold too long", "Turn gold into items quickly. Use the courier and buy components when you can't afford the full item."},
	{"vision.no_obs", "Placed no observer wards", "As a support, keep observer wards on the map, especially before objectives."},
	{"vision.obs_dewarded_fast", "Observer killed soon after placing", "Avoid common ward spots the enemy checks; ward off the usual high ground or behind trees."},
	{"vision.dewarder", "Killed many enemy wards", ""},
	{"farm.behind_counterpart", "Farmed slower than your counterpart", "Keep lanes pushed and farm nearby camps between waves. Don't walk across the map without a reason."},
	{"farm.ahead_counterpart", "Out-farmed your counterpart", ""},
	{"fight.dead_time", "Spent a lot of time dead", "Every death loses farm time. Play safer when your team can't help."},
	{"fight.low_kp", "Missed most of your team's fights", "Join fights your team takes, especially around objectives."},
	{"fight.high_kp", "Took part in most kills", ""},
	{"fight.multikill", "Multi-kill", ""},
	{"fight.kill_steal", "Stole kills from allies", "When an ally has done most of the damage and is still alive, let them take the kill unless the enemy is about to escape. Kill gold matters most to the cores."},
}

// findings runs all detectors for player i. reports holds every player's lane, position and
// metrics (findings compare against lane opponents).
func (g *game) findings(i int, reports []PlayerReport, band int) []Finding {
	th, ok := bandThresholds[band]
	if !ok {
		th = bandThresholds[bandMid]
	}
	tl := g.tl
	p := tl.Players[i]
	me := reports[i]
	m := me.Metrics
	out := []Finding{}
	add := func(code, sev string, t *float64, title, detail string) {
		out = append(out, Finding{Code: code, Severity: sev, T: t, Title: title, Detail: detail})
	}
	at := func(t float64) *float64 { return &t }

	// ----- lane outcome -----
	if d, ok := m["lane_nw_delta"]; ok {
		switch {
		case d <= -2*th.laneLost:
			add("lane.lost", Blunder, at(laneTime), "Lost your lane badly",
				fmt.Sprintf("Your lane was %s net worth behind at 10:00.", gold(-d)))
		case d <= -th.laneLost:
			add("lane.lost", Mistake, at(laneTime), "Lost your lane",
				fmt.Sprintf("Your lane was %s net worth behind at 10:00.", gold(-d)))
		case d >= 2*th.laneLost:
			add("lane.won", Great, at(laneTime), "Dominated your lane",
				fmt.Sprintf("Your lane was %s net worth ahead at 10:00.", gold(d)))
		case d >= th.laneLost:
			add("lane.won", Good, at(laneTime), "Won your lane",
				fmt.Sprintf("Your lane was %s net worth ahead at 10:00.", gold(d)))
		}
	}
	if lh, ok := m["lh_10"]; ok && isCore(me.Position) && me.Lane != "jungle" {
		switch {
		case lh < 0.7*th.coreLH10:
			add("lane.low_cs", Mistake, at(laneTime), "Few last hits in lane",
				fmt.Sprintf("%.0f last hits at 10:00. Aim for about %.0f at your rank.", lh, th.coreLH10))
		case lh < 0.85*th.coreLH10:
			add("lane.low_cs", Inaccuracy, at(laneTime), "Last hits a bit low",
				fmt.Sprintf("%.0f last hits at 10:00. Aim for about %.0f at your rank.", lh, th.coreLH10))
		case lh >= 1.2*th.coreLH10:
			add("lane.good_cs", Good, at(laneTime), "Strong last hitting",
				fmt.Sprintf("%.0f last hits at 10:00, well above the %.0f usual at your rank.", lh, th.coreLH10))
		}
	}

	// ----- last hits and stacks (facts version 2) -----
	if g.lh != nil {
		if st := g.lh[p.Slot]; st != nil {
			if acc, ok := m["lh_accuracy"]; ok && isCore(me.Position) && st.laneAttempts >= 15 {
				detail := fmt.Sprintf("You got %d of the %d low-health creeps you went for in lane (%.0f%%). About %.0f%% is usual at your rank.",
					st.laneSecured, st.laneAttempts, acc*100, th.lhAccuracy*100)
				switch {
				case acc < th.lhAccuracy-0.15:
					add("lane.lh_accuracy_low", Mistake, nil, "Missed many last hits", detail)
				case acc < th.lhAccuracy-0.07:
					add("lane.lh_accuracy_low", Inaccuracy, nil, "Missed some last hits", detail)
				case acc >= th.lhAccuracy+0.1:
					add("lane.lh_accuracy_good", Good, nil, "Accurate last hitting", detail)
				}
			}
			if st.contested >= 8 {
				rate := float64(st.contestedWon) / float64(st.contested)
				detail := fmt.Sprintf("You got %d of %d creeps that an enemy hero went for at the same time.", st.contestedWon, st.contested)
				switch {
				case rate < 0.35:
					add("lane.contested_lost", Inaccuracy, nil, "Lost most contested last hits", detail)
				case rate >= 0.65:
					add("lane.contested_won", Good, nil, "Won most contested last hits", detail)
				}
			}
		}
		if st := g.st[p.Slot]; st != nil {
			if st.stacks >= 3 {
				add("farm.stacks", Good, nil, "Stacked camps", fmt.Sprintf("You stacked %d camps.", st.stacks))
			}
			if fails := len(st.failedT); fails >= 3 && float64(st.stacked)/float64(st.attempts) < 0.4 {
				first := st.failedT[0]
				for _, t := range st.failedT {
					first = math.Min(first, t)
				}
				add("farm.stack_fail", Inaccuracy, at(first-10), "Stack attempts failed",
					fmt.Sprintf("%d of your %d stack attempts didn't stack the camp. The first was at %s.", fails, st.attempts, clock(first-10)))
			}
		}
	}

	// ----- deaths -----
	isolated := map[int]bool{}
	for _, k := range g.isolatedDeaths(i) {
		isolated[k] = true
	}
	for k, e := range tl.Events {
		if e.Type != "kill" || e.Victim != p.Slot || e.T < 0 {
			continue
		}
		f := g.frame(e.T - 1)
		x, y := float64(p.X[f]), float64(p.Y[f])
		goldAtDeath := float64(p.Gold[f])
		// The river runs along x + y = 0. Radiant is below it.
		depth := (x + y) / math.Sqrt2
		if p.Team == 3 {
			depth = -depth
		}
		deep := depth > 1800
		killer := killerLabel(e.Name)
		if e.Killer >= 0 && e.Killer < len(tl.Players) {
			killer = g.heroName(e.Killer)
		}
		detail := fmt.Sprintf("Killed by %s at %s.", killer, clock(e.T))
		if goldAtDeath >= th.unspentGold {
			detail += fmt.Sprintf(" You had %s unspent gold.", gold(goldAtDeath))
		}
		switch {
		case isolated[k] && deep:
			add("death.isolated_deep", Blunder, at(e.T), "Died alone in enemy territory", detail)
		case isolated[k]:
			add("death.isolated", Mistake, at(e.T), "Died with no allies nearby", detail)
		case e.T < laneTime:
			add("death.early", Inaccuracy, at(e.T), "Died in the laning phase", detail)
		case goldAtDeath >= th.unspentGold:
			add("death.unspent_gold", Inaccuracy, at(e.T), "Died carrying a lot of gold", detail)
		}
	}

	// ----- unspent gold -----
	runStart := -1
	last := tl.Frames - 1
	for f := g.frame(laneTime); f <= last; f++ {
		high := p.Alive[f] == 1 && float64(p.Gold[f]) >= th.unspentGold
		if high && runStart < 0 {
			runStart = f
		}
		if (!high || f == last) && runStart >= 0 {
			secs := float64(f-runStart) * tl.Interval
			if secs >= 120 {
				t := g.frameTime(runStart)
				add("gold.unspent", Inaccuracy, at(t), "Carried gold for a long time",
					fmt.Sprintf("You had over %s gold for %s from %s.", gold(th.unspentGold), duration(secs), clock(t)))
			}
			runStart = -1
		}
	}

	// ----- vision -----
	if obs, ok := m["obs_placed"]; ok && obs == 0 && !isCore(me.Position) && tl.End >= 900 {
		add("vision.no_obs", Mistake, nil, "No observer wards",
			"You didn't place any observer wards. Vision is one of a support's main jobs.")
	}
	info := g.wards()
	for k, w := range tl.Wards {
		if w.Owner == p.Slot && w.Type == "observer" && info[k].dewarded && w.End-w.Start < 90 {
			add("vision.obs_dewarded_fast", Inaccuracy, at(w.Start), "Observer ward killed quickly",
				fmt.Sprintf("The ward placed at %s was killed after %s.", clock(w.Start), duration(w.End-w.Start)))
		}
	}
	if d := m["dewards"]; d >= 4 {
		add("vision.dewarder", Good, nil, "Great dewarding", fmt.Sprintf("You killed %.0f enemy wards.", d))
	}

	// ----- farm against the enemy in the same position -----
	if mine, ok := m["farm_nw_min"]; ok && isCore(me.Position) {
		for j, r := range reports {
			if r.Team == me.Team || r.Position != me.Position {
				continue
			}
			theirs, ok := r.Metrics["farm_nw_min"]
			if !ok || theirs <= 0 {
				break
			}
			who := g.heroName(j)
			switch ratio := mine / theirs; {
			case ratio < 0.75:
				add("farm.behind_counterpart", Mistake, nil, "Farmed slower than your counterpart",
					fmt.Sprintf("From 10:00 to 25:00 you gained %.0f net worth per minute; %s (position %d) gained %.0f.", mine, who, r.Position, theirs))
			case ratio > 1.25:
				add("farm.ahead_counterpart", Good, nil, "Out-farmed your counterpart",
					fmt.Sprintf("From 10:00 to 25:00 you gained %.0f net worth per minute; %s (position %d) gained %.0f.", mine, who, r.Position, theirs))
			}
			break
		}
	}

	// ----- fighting -----
	if d := m["dead_pct"]; d >= 0.2 {
		add("fight.dead_time", Mistake, nil, "Spent a lot of time dead",
			fmt.Sprintf("You were dead for %.0f%% of the game.", d*100))
	}
	if kp, ok := m["kill_part"]; ok {
		teamKills := 0
		for _, j := range append(g.allies(i), i) {
			teamKills += int(tl.Players[j].Kills[last])
		}
		switch {
		case kp >= 0.7 && teamKills >= 10:
			add("fight.high_kp", Good, nil, "Involved in most kills",
				fmt.Sprintf("You took part in %.0f%% of your team's kills.", kp*100))
		case kp < 0.35 && teamKills >= 15:
			add("fight.low_kp", Inaccuracy, nil, "Missed most fights",
				fmt.Sprintf("You took part in only %.0f%% of your team's %d kills.", kp*100, teamKills))
		}
	}
	var steals []killSteal
	for _, s := range g.killSteals() {
		// Only clear steals: the metric counts every kill where an ally did the most damage, but
		// in a finding a shared kill would be noise.
		if s.Thief == p.Slot && s.OwnerShare >= 0.5 && s.ThiefShare < 0.2 {
			steals = append(steals, s)
		}
	}
	if len(steals) >= 3 {
		s := steals[0]
		sev := Inaccuracy
		// A support taking kills from a core costs the team the most.
		if !isCore(me.Position) && isCore(reports[s.Owner].Position) && len(steals) >= 4 {
			sev = Mistake
		}
		add("fight.kill_steal", sev, at(s.T), fmt.Sprintf("Took %d kills from allies", len(steals)),
			fmt.Sprintf("First at %s: %s had dealt %.0f%% of the damage to %s and was alive, you dealt %.0f%%.",
				clock(s.T), g.heroName(s.Owner), s.OwnerShare*100, g.heroName(s.Victim), s.ThiefShare*100))
	}
	for _, e := range tl.Events {
		if e.Type == "multikill" && e.Killer == p.Slot && e.Count >= 3 {
			name := map[int]string{3: "Triple kill", 4: "Ultra kill"}[e.Count]
			if e.Count >= 5 {
				name = "Rampage"
			}
			add("fight.multikill", Great, at(e.T), name+"!", fmt.Sprintf("At %s.", clock(e.T)))
		}
	}
	return out
}

// ---------- text helpers ----------

// killerLabel describes a killer that is not a player's hero, from its unit name.
func killerLabel(unit string) string {
	switch {
	case strings.Contains(unit, "tower"):
		return "a tower"
	case strings.Contains(unit, "roshan"):
		return "Roshan"
	case strings.Contains(unit, "neutral"):
		return "neutral creeps"
	case strings.Contains(unit, "creep"), strings.Contains(unit, "siege"):
		return "creeps"
	case strings.Contains(unit, "fort"), strings.Contains(unit, "fountain"):
		return "the enemy base"
	}
	return "the enemy"
}

func gold(v float64) string {
	v = math.Abs(v)
	if v >= 1000 {
		return fmt.Sprintf("%.1fk", v/1000)
	}
	return fmt.Sprintf("%.0f", v)
}

func clock(t float64) string {
	sign := ""
	if t < 0 {
		sign, t = "-", -t
	}
	s := int(t)
	return fmt.Sprintf("%s%d:%02d", sign, s/60, s%60)
}

func duration(secs float64) string {
	s := int(secs)
	if s < 60 {
		return fmt.Sprintf("%ds", s)
	}
	return fmt.Sprintf("%dm %02ds", s/60, s%60)
}

// heroName is the display name of player i's hero, for finding text.
func (g *game) heroName(i int) string {
	name := g.tl.Players[i].HeroName
	if n, ok := g.heroNames[name]; ok && n != "" {
		return n
	}
	return heroLabel(name)
}

// heroLabel turns npc_dota_hero_shadow_shaman into "Shadow Shaman" when no display name is known.
func heroLabel(name string) string {
	const prefix = "npc_dota_hero_"
	if len(name) > len(prefix) && name[:len(prefix)] == prefix {
		name = name[len(prefix):]
	}
	out := []byte(name)
	up := true
	for k, c := range out {
		if c == '_' {
			out[k] = ' '
			up = true
			continue
		}
		if up && c >= 'a' && c <= 'z' {
			out[k] = c - 'a' + 'A'
		}
		up = false
	}
	return string(out)
}
