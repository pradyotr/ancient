package analysis

import "math"

// MetricDef describes a metric so the apps can show it without knowing it in advance.
type MetricDef struct {
	Key   string `json:"key"`
	Name  string `json:"name"`
	Group string `json:"group"` // laning, farming, fighting, vision, mechanics
	// Unit says how to show a value: pct (0..1, shown as a percentage), gold, xp, count, sec, perMin.
	Unit string `json:"unit"`
	// Better is "high" or "low".
	Better      string `json:"better"`
	Description string `json:"description"`
	// NeedsFacts is true when the metric needs the replay facts (missing in partial reports).
	NeedsFacts bool `json:"needsFacts,omitempty"`
}

// Defs lists all metrics in display order.
var Defs = []MetricDef{
	{"lane_win", "Lane win rate", "laning", "pct", "high",
		"Share of games where your lane (you and your lane partners) had more net worth than the enemy heroes in that lane at 10:00. Within 250 gold counts as half a win.", false},
	{"lane_nw_delta", "Lane net worth delta", "laning", "gold", "high",
		"Net worth of your lane minus the enemy heroes in your lane at 10:00.", false},
	{"lane_xp_delta", "Lane XP delta", "laning", "xp", "high",
		"Experience of your lane minus the enemy heroes in your lane at 10:00.", false},
	{"lh_10", "Last hits at 10:00", "laning", "count", "high", "Last hits at 10:00.", false},
	{"dn_10", "Denies at 10:00", "laning", "count", "high", "Denies at 10:00.", false},
	{"nw_10", "Net worth at 10:00", "laning", "gold", "high", "Your net worth at 10:00.", false},
	{"deaths_10", "Deaths before 10:00", "laning", "count", "low", "Deaths in the laning phase.", false},
	{"lh_accuracy", "Last-hit accuracy", "laning", "pct", "high",
		"Lane creeps you last-hit or denied, out of the low-health creeps you went for (attack order at two of your hits or less, or denied below half health) in the first 10 minutes.", true},
	{"contested_lh", "Contested last hits", "laning", "pct", "high",
		"Of the creeps that you and an enemy hero both went for within 5 seconds, the share you got (whole game).", true},
	{"lane_dmg", "Lane harass dealt", "laning", "count", "high",
		"Damage you dealt to enemy heroes before 10:00.", true},
	{"lane_dmg_taken", "Lane harass taken", "laning", "count", "low",
		"Damage you took from enemy heroes before 10:00.", true},

	{"farm_nw_min", "Farming efficiency", "farming", "perMin", "high",
		"Net worth gained per minute from 10:00 to 25:00, the usual farming phase (to the end if the game was shorter).", false},
	{"farm_lh_min", "Last hits per minute (10–25)", "farming", "perMin", "high",
		"Last hits per minute from 10:00 to 25:00.", false},
	{"neutral_share", "Jungle farm share", "farming", "pct", "high",
		"Share of your creep kills that were neutrals.", true},
	{"lh_accuracy_game", "Last-hit accuracy (whole game)", "farming", "pct", "high",
		"Like last-hit accuracy, over the whole game.", true},
	{"unspent_gold", "Average unspent gold", "farming", "gold", "low",
		"Average gold you carried while alive after 10:00. High values mean items came late.", false},

	{"kill_part", "Kill participation", "fighting", "pct", "high",
		"Your kills and assists as a share of your team's kills.", false},
	{"deaths", "Deaths", "fighting", "count", "low", "Deaths in the game.", false},
	{"isolated_deaths", "Isolated deaths", "fighting", "count", "low",
		"Deaths with no living ally hero within 1800 units.", false},
	{"dead_pct", "Time dead", "fighting", "pct", "low", "Share of the game you spent dead.", false},
	{"hero_dmg_min", "Hero damage per minute", "fighting", "perMin", "high", "Damage dealt to enemy heroes per minute.", true},
	{"kills_stolen", "Kills stolen", "fighting", "count", "low",
		"Enemy heroes you last-hit while an ally who was still alive had dealt them the most damage in the last 20 seconds (at least a third of your team's damage and 1.5 times yours).", true},
	{"kills_lost", "Kills stolen from you", "fighting", "count", "low",
		"Enemy heroes you had dealt the most damage to, but an ally got the last hit while you were alive.", true},
	{"dmg_taken_min", "Damage taken per minute", "fighting", "perMin", "low", "Damage taken from enemy heroes per minute.", true},

	{"obs_placed", "Observers placed", "vision", "count", "high", "Observer wards you placed.", false},
	{"sen_placed", "Sentries placed", "vision", "count", "high", "Sentry wards you placed.", false},
	{"obs_life", "Average observer life", "vision", "sec", "high",
		"How long your observer wards lived on average. Wards still up when the game ended are left out.", false},
	{"obs_survival", "Observer survival", "vision", "pct", "high",
		"Share of your observer wards that the enemy did not kill.", false},
	{"dewards", "Wards killed", "vision", "count", "high", "Enemy observer and sentry wards you killed.", true},
	{"deward_rate", "Deward rate", "vision", "pct", "high",
		"Enemy observers you killed out of the enemy observers that saw you (you walked into their vision).", true},

	{"apm", "Actions per minute", "mechanics", "perMin", "high", "Orders you gave per minute.", true},
	{"stacks", "Camps stacked", "mechanics", "count", "high", "Neutral camps you stacked.", true},
	{"stack_accuracy", "Stack success", "mechanics", "pct", "high",
		"Stacks out of your stack attempts (pulling a camp in the last 12 seconds of a minute without killing it).", true},
	{"runes", "Runes taken", "mechanics", "count", "high", "Runes you picked up.", true},
}

// Distances and durations used by the metrics, in world units and seconds.
const (
	obsVision     = 1600.0
	isolatedRange = 1800.0
	isolatedLook  = 5.0    // seconds before a death in which a nearby ally counts
	fightWindow   = 25.0   // an ally death this many seconds earlier can be the same fight
	fightRange    = 2500.0 // and this close to the victim at that moment
	stealWindow   = 20.0   // hero damage this many seconds before a kill counts for kill steals
	laneTime      = 600.0
	farmFrom      = 600.0
	farmTo        = 1500.0
)

// metrics computes all metrics for player i. A metric that can't be computed is left out.
func (g *game) metrics(i int, lanes []string) map[string]float64 {
	tl := g.tl
	p := tl.Players[i]
	m := map[string]float64{}
	last := tl.Frames - 1

	// ----- laning -----
	if g.reaches(laneTime) {
		f := g.frame(laneTime)
		m["lh_10"] = float64(p.LastHits[f])
		m["dn_10"] = float64(p.Denies[f])
		m["nw_10"] = float64(p.NetWorth[f])
		if allies, enemies := g.laneGroups(i, lanes); len(enemies) > 0 {
			var nw, xp float64
			for _, j := range allies {
				nw += float64(tl.Players[j].NetWorth[f])
				xp += float64(tl.Players[j].XP[f])
			}
			for _, j := range enemies {
				nw -= float64(tl.Players[j].NetWorth[f])
				xp -= float64(tl.Players[j].XP[f])
			}
			m["lane_nw_delta"] = nw
			m["lane_xp_delta"] = xp
			switch {
			case nw > 250:
				m["lane_win"] = 1
			case nw < -250:
				m["lane_win"] = 0
			default:
				m["lane_win"] = 0.5
			}
		}
	}
	deaths10 := 0
	for _, e := range tl.Events {
		if e.Type == "kill" && e.Victim == p.Slot && e.T < laneTime {
			deaths10++
		}
	}
	if g.reaches(laneTime) {
		m["deaths_10"] = float64(deaths10)
	}

	// ----- farming -----
	if g.reaches(farmFrom + 300) {
		to := math.Min(farmTo, tl.End)
		f0, f1 := g.frame(farmFrom), g.frame(to)
		mins := (to - farmFrom) / 60
		m["farm_nw_min"] = float64(p.NetWorth[f1]-p.NetWorth[f0]) / mins
		m["farm_lh_min"] = float64(p.LastHits[f1]-p.LastHits[f0]) / mins
	}
	if g.reaches(farmFrom + 60) {
		var sum float64
		n := 0
		for f := g.frame(farmFrom); f <= last; f++ {
			if p.Alive[f] == 1 {
				sum += float64(p.Gold[f])
				n++
			}
		}
		if n > 0 {
			m["unspent_gold"] = sum / float64(n)
		}
	}

	// ----- fighting -----
	teamKills := 0
	for _, j := range append(g.allies(i), i) {
		teamKills += int(tl.Players[j].Kills[last])
	}
	if teamKills > 0 {
		m["kill_part"] = math.Min(1, float64(p.Kills[last]+p.Assists[last])/float64(teamKills))
	}
	m["deaths"] = float64(p.Deaths[last])
	m["isolated_deaths"] = float64(len(g.isolatedDeaths(i)))
	dead, total := 0, 0
	for f := g.frame(0); f <= last; f++ {
		total++
		if p.Alive[f] == 0 {
			dead++
		}
	}
	if total > 0 {
		m["dead_pct"] = float64(dead) / float64(total)
	}

	// ----- vision -----
	g.wardMetrics(i, m)

	// ----- from facts -----
	if g.facts != nil {
		g.factMetrics(i, m)
	}
	return m
}

// isolatedDeaths returns the kill events where player i died with no ally hero nearby.
//
// A death is not isolated when it is part of a fight the team took together: an ally hero was
// alive near the victim at any moment in the last isolatedLook seconds, or an ally hero died near
// the victim's position in the last fightWindow seconds. Without that, the last hero standing in a
// lost teamfight would count as dying alone.
func (g *game) isolatedDeaths(i int) []int {
	var out []int
	tl := g.tl
	p := tl.Players[i]
	for k, e := range tl.Events {
		if e.Type != "kill" || e.Victim != p.Slot || e.T < 0 {
			continue
		}
		alone := true
		// Allies close by shortly before the death.
		for f := g.frame(e.T - isolatedLook); f <= g.frame(e.T-1) && alone; f++ {
			vx, vy := float64(p.X[f]), float64(p.Y[f])
			for _, j := range g.allies(i) {
				a := tl.Players[j]
				if a.Alive[f] == 1 && dist(vx, vy, float64(a.X[f]), float64(a.Y[f])) <= isolatedRange {
					alone = false
					break
				}
			}
		}
		// Allies who already fell in the same fight.
		for _, a := range tl.Events {
			if !alone {
				break
			}
			if a.Type != "kill" || a.Victim == p.Slot || a.T > e.T || a.T < e.T-fightWindow ||
				a.Victim < 0 || a.Victim >= len(tl.Players) || tl.Players[a.Victim].Team != p.Team {
				continue
			}
			ally := tl.Players[a.Victim]
			fa := g.frame(a.T - 1)
			// Where the victim was when the ally died, and where they died.
			if dist(float64(p.X[fa]), float64(p.Y[fa]), float64(ally.X[fa]), float64(ally.Y[fa])) <= fightRange {
				alone = false
			}
		}
		if alone {
			out = append(out, k)
		}
	}
	return out
}

// wardInfo holds facts about the observer wards in a match, shared by metrics and findings.
type wardInfo struct {
	killedBy  int  // slot, -1 if not killed or unknown
	dewarded  bool // killed by the enemy (from facts, or estimated from the ward's life)
	atGameEnd bool // still standing when the game ended
}

func (g *game) wards() []wardInfo {
	tl := g.tl
	maxLife := map[string]float64{}
	for _, w := range tl.Wards {
		if w.End < tl.End-1 {
			maxLife[w.Type] = math.Max(maxLife[w.Type], w.End-w.Start)
		}
	}
	if maxLife["observer"] == 0 {
		maxLife["observer"] = 360
	}
	if maxLife["sentry"] == 0 {
		maxLife["sentry"] = 420
	}
	out := make([]wardInfo, len(tl.Wards))
	for k, w := range tl.Wards {
		out[k] = wardInfo{killedBy: -1, atGameEnd: w.End >= tl.End-1}
		if g.facts == nil && !out[k].atGameEnd && w.End-w.Start < maxLife[w.Type]-5 {
			out[k].dewarded = true
		}
	}
	if g.facts != nil {
		for _, wk := range g.facts.WardKills {
			if wk.Ward >= 0 && wk.Ward < len(out) {
				out[wk.Ward].killedBy = wk.Killer
				// A team killing its own ward (denying it) is not a deward.
				if wk.Killer >= 0 && wk.Killer < len(tl.Players) && tl.Players[wk.Killer].Team != wk.Team {
					out[wk.Ward].dewarded = true
				}
			}
		}
	}
	return out
}

func (g *game) wardMetrics(i int, m map[string]float64) {
	tl := g.tl
	p := tl.Players[i]
	info := g.wards()
	var obs, sen, lifeN, survived int
	var life float64
	for k, w := range tl.Wards {
		if w.Owner != p.Slot {
			continue
		}
		if w.Type == "sentry" {
			sen++
			continue
		}
		obs++
		if !info[k].atGameEnd {
			life += w.End - w.Start
			lifeN++
		}
		if !info[k].dewarded {
			survived++
		}
	}
	// Timelines before version 4 have no owner for observers (they belong to the player
	// controller, not the hero). Then this player's observer count is unknown, not zero.
	unknownObs := false
	for _, w := range tl.Wards {
		if w.Team == p.Team && w.Type == "observer" && w.Owner < 0 {
			unknownObs = true
			break
		}
	}
	m["sen_placed"] = float64(sen)
	if !unknownObs {
		m["obs_placed"] = float64(obs)
		if lifeN > 0 {
			m["obs_life"] = life / float64(lifeN)
		}
		if obs > 0 {
			m["obs_survival"] = float64(survived) / float64(obs)
		}
	}

	if g.facts == nil {
		return
	}
	dewards, chances, taken := 0, 0, 0
	for k, w := range tl.Wards {
		if w.Team == p.Team {
			continue
		}
		if info[k].killedBy == p.Slot {
			dewards++
		}
		if w.Type != "observer" {
			continue
		}
		seen := false
		for f := g.frame(w.Start); f <= g.frame(w.End); f += 2 {
			if p.Alive[f] == 1 && dist(float64(p.X[f]), float64(p.Y[f]), float64(w.X), float64(w.Y)) <= obsVision {
				seen = true
				break
			}
		}
		if seen {
			chances++
			if info[k].killedBy == p.Slot {
				taken++
			}
		}
	}
	m["dewards"] = float64(dewards)
	if chances > 0 {
		m["deward_rate"] = float64(taken) / float64(chances)
	}
}

func (g *game) factMetrics(i int, m map[string]float64) {
	f := g.facts
	slot := g.tl.Players[i].Slot
	mins := g.tl.End / 60
	if mins <= 0 {
		return
	}
	var laneDmg, laneTaken, dmg, taken float64
	for _, d := range f.HeroDamage {
		if d.Attacker == slot {
			dmg += float64(d.Value)
			if d.T < laneTime {
				laneDmg += float64(d.Value)
			}
		}
		if d.Target == slot {
			taken += float64(d.Value)
			if d.T < laneTime {
				laneTaken += float64(d.Value)
			}
		}
	}
	if g.reaches(laneTime) {
		m["lane_dmg"] = laneDmg
		m["lane_dmg_taken"] = laneTaken
	}
	m["hero_dmg_min"] = dmg / mins
	m["dmg_taken_min"] = taken / mins

	stolen, lost := 0, 0
	for _, s := range g.killSteals() {
		if s.Thief == slot {
			stolen++
		}
		if s.Owner == slot {
			lost++
		}
	}
	m["kills_stolen"] = float64(stolen)
	m["kills_lost"] = float64(lost)

	kills, neutrals := 0, 0
	for _, c := range f.CreepKills {
		if c.Slot == slot && !c.Deny {
			kills++
			if c.Neutral {
				neutrals++
			}
		}
	}
	if kills > 0 {
		m["neutral_share"] = float64(neutrals) / float64(kills)
	}

	if slot < len(f.OrdersPerMinute) {
		orders := 0
		for _, n := range f.OrdersPerMinute[slot] {
			orders += n
		}
		m["apm"] = float64(orders) / mins
	}
	stacks, runes := 0, 0
	for _, s := range f.Stacks {
		if s.Slot == slot {
			stacks++
		}
	}
	for _, r := range f.Runes {
		if r.Slot == slot {
			runes++
		}
	}
	// Version 1 facts rely on combat log stack and rune events, which most replays lack; then the
	// count is unknown, not zero.
	if f.Version >= 2 {
		m["runes"] = float64(runes)
		g.creepMetrics(i, m)
		return
	}
	if len(f.Stacks) > 0 {
		m["stacks"] = float64(stacks)
	}
	if len(f.Runes) > 0 {
		m["runes"] = float64(runes)
	}
}

// creepMetrics adds last-hit and stack metrics (facts version 2).
func (g *game) creepMetrics(i int, m map[string]float64) {
	slot := g.tl.Players[i].Slot
	if g.lh == nil {
		teams := map[int]int{}
		for _, p := range g.tl.Players {
			teams[p.Slot] = p.Team
		}
		g.lh = lastHits(g.facts, teams)
		g.st = stacks(g.facts)
	}
	if st := g.lh[slot]; st != nil {
		if st.laneAttempts >= 5 && g.reaches(laneTime) {
			m["lh_accuracy"] = float64(st.laneSecured) / float64(st.laneAttempts)
		}
		if st.attempts >= 10 {
			m["lh_accuracy_game"] = float64(st.secured) / float64(st.attempts)
		}
		if st.contested >= 3 {
			m["contested_lh"] = float64(st.contestedWon) / float64(st.contested)
		}
	}
	m["stacks"] = 0
	if st := g.st[slot]; st != nil {
		m["stacks"] = float64(st.stacks)
		if st.attempts > 0 {
			m["stack_accuracy"] = float64(st.stacked) / float64(st.attempts)
		}
	}
	// Valve's rune counter is exact; the facts' rune list is only an estimate from rune entities.
	if i < len(g.facts.Counters) {
		if runes := g.facts.Counters[i]["runePickups"]; len(runes) > 0 {
			m["runes"] = float64(runes[len(runes)-1][1])
		} else {
			m["runes"] = 0
		}
	}
}
