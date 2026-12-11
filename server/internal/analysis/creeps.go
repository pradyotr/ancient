package analysis

import (
	"math"
	"sort"

	"github.com/pradyotr/ancient/server/internal/replay"
)

// Last hits, denies and camp stacks from version 2 facts.

const (
	// A creep counts as low when its health is at most this many of the hero's hits.
	lowHPHits = 2.0
	// Attempts by both teams within this many seconds make a contested creep.
	contestWindow = 5.0
	// An attack order belongs to the creep's next death if it dies within this many seconds.
	attemptMaxAge = 30.0
	// Stack attempts: aggro on a camp in the last stackWindow seconds before a minute mark.
	stackWindow = 12.0
	// Attacking the same camp within this many seconds after the minute is farming, not stacking.
	farmWindow = 8.0
)

// lastHitStats are one player's last-hit attempts, split by laning phase and whole game.
type lastHitStats struct {
	attempts, secured             int // whole game
	laneAttempts, laneSecured     int // creeps that died by 10:00
	contested, contestedWon       int
	missedT                       []float64 // times of missed attempts in lane (for findings)
	laneContested, laneContestWon int
}

// lastHits computes last-hit stats for every slot. Needs facts version 2.
func lastHits(f *replay.Facts, teams map[int]int) map[int]*lastHitStats {
	out := map[int]*lastHitStats{}
	for slot := range teams {
		out[slot] = &lastHitStats{}
	}
	// Deaths by entity, in time order, so an attempt can find the death of the creep it aimed at
	// (entity indexes are reused for later creeps).
	byCreep := map[int32][]int{}
	for i, d := range f.CreepDeaths {
		byCreep[d.Creep] = append(byCreep[d.Creep], i)
	}
	for _, list := range byCreep {
		sort.Slice(list, func(a, b int) bool { return f.CreepDeaths[list[a]].T < f.CreepDeaths[list[b]].T })
	}
	deathOf := func(creep int32, t float64) int {
		for _, i := range byCreep[creep] {
			if d := f.CreepDeaths[i]; d.T >= t-0.2 && d.T-t <= attemptMaxAge {
				return i
			}
		}
		return -1
	}

	type attempt struct {
		slot int
		t    float64
	}
	attempts := map[int][]attempt{} // death index -> attempts (first per slot)
	add := func(death, slot int, t float64) {
		for _, a := range attempts[death] {
			if a.slot == slot {
				return
			}
		}
		attempts[death] = append(attempts[death], attempt{slot, t})
	}
	for _, a := range f.CreepAttacks {
		if _, ok := teams[a.Slot]; !ok || a.Damage <= 0 {
			continue
		}
		if float64(a.HP) > lowHPHits*float64(a.Damage) {
			continue
		}
		// A creep can only be denied below half health.
		if a.Own && a.HP*2 >= a.MaxHP {
			continue
		}
		if d := deathOf(a.Creep, a.T); d >= 0 {
			add(d, a.Slot, a.T)
		}
	}
	// Whoever got the creep tried for it, with or without an order (auto-attacks, spells).
	credit := func(d replay.CreepDeath) int {
		if d.Killer >= 0 {
			return d.Killer
		}
		return d.Owner // a summon or illusion of the hero
	}
	for i, d := range f.CreepDeaths {
		if s := credit(d); s >= 0 {
			if _, ok := teams[s]; ok {
				add(i, s, d.T)
			}
		}
	}

	for death, list := range attempts {
		d := f.CreepDeaths[death]
		winner := credit(d)
		lane := d.T <= laneTime
		for _, a := range list {
			st := out[a.slot]
			won := winner == a.slot
			st.attempts++
			if won {
				st.secured++
			}
			if lane {
				st.laneAttempts++
				if won {
					st.laneSecured++
				} else {
					st.missedT = append(st.missedT, a.t)
				}
			}
			contested := false
			for _, b := range list {
				if teams[b.slot] != teams[a.slot] && math.Abs(b.t-a.t) <= contestWindow {
					contested = true
					break
				}
			}
			if contested {
				st.contested++
				if won {
					st.contestedWon++
				}
				if lane {
					st.laneContested++
					if won {
						st.laneContestWon++
					}
				}
			}
		}
	}
	return out
}

// stackStats are one player's stack attempts.
type stackStats struct {
	attempts, stacked int
	stacks            int // camps stacked (Valve's counter; one attempt can stack two camps)
	failedT           []float64
}

// stacks combines Valve's campsStacked counter (exact successes, which change at the minute mark)
// with stack attempts: aggroing a camp in the last stackWindow seconds of a minute without killing
// the creep before the minute. An attempt succeeds when the player's counter went up at that minute;
// a counter increase without a recorded attempt (body pulls) counts as a successful attempt.
func stacks(f *replay.Facts) map[int]*stackStats {
	out := map[int]*stackStats{}
	get := func(slot int) *stackStats {
		if out[slot] == nil {
			out[slot] = &stackStats{}
		}
		return out[slot]
	}
	success := map[int]map[int]bool{} // slot -> minute
	for slot, c := range f.Counters {
		prev := 0
		for _, ch := range c["campsStacked"] {
			t := float64(ch[0]) / 10
			if ch[1] > prev {
				if success[slot] == nil {
					success[slot] = map[int]bool{}
				}
				success[slot][int(math.Round(t/60))] = true
				get(slot).stacks += ch[1] - prev
			}
			prev = ch[1]
		}
	}
	// Aggro on a camp right after the minute means the player kept farming it.
	farmedAfter := func(slot, camp int, mark float64) bool {
		for _, b := range f.NeutralAggro {
			if b.Slot == slot && b.Camp == camp && b.T >= mark && b.T-mark <= farmWindow {
				return true
			}
		}
		return false
	}
	tried := map[int]map[int]bool{}
	for _, a := range f.NeutralAggro {
		minute := int(math.Ceil(a.T / 60))
		mark := float64(minute) * 60
		if mark-a.T > stackWindow || mark-a.T <= 0 || minute < 2 {
			continue
		}
		// The creep it aimed at was killed before the minute: that's farming, not stacking.
		if a.Spawn >= 0 && a.Spawn < len(f.NeutralSpawns) {
			if n := f.NeutralSpawns[a.Spawn]; n.End > 0 && n.End < mark {
				continue
			}
		}
		if !success[a.Slot][minute] && farmedAfter(a.Slot, a.Camp, mark) {
			continue
		}
		if tried[a.Slot] == nil {
			tried[a.Slot] = map[int]bool{}
		}
		tried[a.Slot][minute] = true
	}
	for slot, minutes := range tried {
		st := get(slot)
		for minute := range minutes {
			st.attempts++
			if success[slot][minute] {
				st.stacked++
			} else {
				st.failedT = append(st.failedT, float64(minute)*60)
			}
		}
	}
	for slot, minutes := range success {
		st := get(slot)
		for minute := range minutes {
			if !tried[slot][minute] {
				st.attempts++
				st.stacked++
			}
		}
	}
	return out
}
