package analysis

// killSteal is a hero kill where the killer got the last hit, but an ally who was still alive had
// dealt the victim the most damage in the stealWindow seconds before the death.
type killSteal struct {
	T      float64
	Thief  int // slot that got the last hit
	Owner  int // slot of the ally who dealt the most damage
	Victim int // slot of the enemy hero
	// Share of the damage the victim took from the killer's team in the window.
	OwnerShare, ThiefShare float64
}

// killSteals finds every kill steal in the match from the combat log hero damage (facts). Only
// damage from heroes counts (not summons). The owner must be alive at the kill, and must have dealt
// clearly more than the thief: at least a third of the team's damage and 1.5 times the thief's.
func (g *game) killSteals() []killSteal {
	if g.steals != nil || g.facts == nil {
		return g.steals
	}
	tl := g.tl
	g.steals = []killSteal{}
	for _, e := range tl.Events {
		if e.Type != "kill" || e.Killer < 0 || e.Killer >= len(tl.Players) || e.Victim < 0 || e.Victim >= len(tl.Players) {
			continue
		}
		team := tl.Players[e.Killer].Team
		if tl.Players[e.Victim].Team == team {
			continue // a deny
		}
		dmg := map[int]float64{}
		var total float64
		for _, d := range g.facts.HeroDamage {
			if d.Target != e.Victim || d.T > e.T || d.T < e.T-stealWindow {
				continue
			}
			if d.Attacker < 0 || d.Attacker >= len(tl.Players) || tl.Players[d.Attacker].Team != team {
				continue
			}
			dmg[d.Attacker] += float64(d.Value)
			total += float64(d.Value)
		}
		if total <= 0 {
			continue
		}
		owner, best := -1, 0.0
		for s, v := range dmg {
			if v > best || (v == best && s < owner) {
				owner, best = s, v
			}
		}
		if owner < 0 || owner == e.Killer {
			continue
		}
		mine := dmg[e.Killer]
		if best < total/3 || best < 1.5*mine {
			continue
		}
		f := g.frame(e.T)
		if tl.Players[owner].Alive[f] != 1 {
			continue // the ally had died: someone had to finish the kill
		}
		g.steals = append(g.steals, killSteal{
			T: e.T, Thief: e.Killer, Owner: owner, Victim: e.Victim,
			OwnerShare: best / total, ThiefShare: mine / total,
		})
	}
	return g.steals
}
