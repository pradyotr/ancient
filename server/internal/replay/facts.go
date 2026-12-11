package replay

import (
	"math"
	"strings"

	"github.com/dotabuff/manta/dota"
)

// Facts are raw records from a replay that the viewer does not need but match analysis does
// (internal/analysis). They are written next to the timeline as data/facts/{id}.json.gz.
//
// Valve deletes replays after about two weeks, so facts are the only way to compute new metrics for
// older matches later. Record what happened, not what it means: interpretation belongs in analysis.
type Facts struct {
	Version int   `json:"version"`
	MatchID int64 `json:"matchId"`

	// Damage between real heroes (no illusions), from the combat log.
	HeroDamage []HeroDamage `json:"heroDamage"`
	// Lane creeps and neutrals killed by a player (directly or by one of their units).
	CreepKills []CreepKill `json:"creepKills"`
	// Observer and sentry wards killed by a player.
	WardKills []WardKill `json:"wardKills"`
	Purchases []Purchase `json:"purchases"`
	// Rune pickups. Version 2 detects them from rune entities; the combat log rarely has them.
	Runes []RuneUse `json:"runes"`
	// Camp stacks from the combat log. Usually empty: replays seldom have these events, so version 2
	// records neutral spawns (NeutralSpawns) to detect stacks instead.
	Stacks []Stack `json:"stacks"`
	// Orders given by each player (index = slot), counted per game minute from the horn.
	OrdersPerMinute [][]int `json:"ordersPerMinute"`

	// ----- Added in version 2 (facts2.go) -----

	// Attack orders by heroes on lane creeps that were low on health (see CreepAttack).
	CreepAttacks []CreepAttack `json:"creepAttacks"`
	// Every lane creep death with its killer.
	CreepDeaths []CreepDeath `json:"creepDeaths"`
	// Neutral camps (spawner positions) and every neutral creep spawned at them.
	Camps         []Camp         `json:"camps"`
	NeutralSpawns []NeutralSpawn `json:"neutralSpawns"`
	// Orders by heroes that target a neutral creep (attack or spell): stack and pull attempts.
	NeutralAggro []NeutralAggro `json:"neutralAggro"`
	// Lane creeps hitting neutrals (a pull reached the lane), at most one per team per second.
	CampHits []CampHit `json:"campHits"`
	// Player orders. Move orders are thinned to one per 0.3 s per player.
	Orders []Order `json:"orders"`
	// Debuffs put on heroes by enemy heroes' spells and items (from the combat log).
	Debuffs []Debuff `json:"debuffs"`
	// Linear projectiles from heroes (Hook, Arrow, Shockwave ...): for dodge analysis.
	Projectiles []Projectile `json:"projectiles"`
	// Times a hero disjointed tracking projectiles (blink, Manta ...).
	Disjoints []Disjoint `json:"disjoints"`
	// Valve's per-player counters (CDOTA_DataRadiant/Dire), index = slot: counter name -> changes
	// as [clock*10, value] (see CounterFields). These are the game's own numbers, e.g. campsStacked
	// is what the post-game screen and OpenDota show.
	Counters []map[string][][2]int `json:"counters"`
}

// FactsVersion is the facts format. Bump it when the extraction changes; missing or older facts
// make analysis mark its result as partial and the app may ask for the replay again.
const FactsVersion = 2

type HeroDamage struct {
	T         float64 `json:"t"`
	Attacker  int     `json:"a"` // player slot
	Target    int     `json:"v"` // player slot
	Value     int     `json:"d"`
	Inflictor string  `json:"i,omitempty"` // ability or item, "" for a right-click
}

type CreepKill struct {
	T       float64 `json:"t"`
	Slot    int     `json:"s"`
	Neutral bool    `json:"n,omitempty"`
	Deny    bool    `json:"d,omitempty"`
	// Direct is true when the hero itself got the kill (a last hit), false for a summon or illusion.
	Direct bool `json:"h,omitempty"`
}

type WardKill struct {
	T      float64 `json:"t"`
	Type   string  `json:"type"` // observer, sentry
	Team   int     `json:"team"` // team that owned the ward
	Killer int     `json:"killer"`
	// Ward is the index in Timeline.Wards, -1 if it could not be matched.
	Ward int `json:"ward"`
}

type Purchase struct {
	T    float64 `json:"t"`
	Slot int     `json:"s"`
	Item string  `json:"item"`
}

type RuneUse struct {
	T    float64 `json:"t"`
	Slot int     `json:"s"`
	Rune int     `json:"rune"`
}

type Stack struct {
	T    float64 `json:"t"`
	Slot int     `json:"s"`
}

// slotOfName returns the player slot of a combat log unit name (a hero), or -1.
func (x *extractor) slotOfName(name string) int {
	if s, ok := x.slotByHero[name]; ok {
		return s
	}
	return -1
}

// factsCombatLog records facts from one combat log entry. t is the game clock of the entry.
func (x *extractor) factsCombatLog(m *dota.CMsgDOTACombatLogEntry, t float64) {
	f := x.facts
	switch m.GetType() {
	case dota.DOTA_COMBATLOG_TYPES_DOTA_COMBATLOG_DAMAGE:
		if !m.GetIsAttackerHero() || !m.GetIsTargetHero() || m.GetIsAttackerIllusion() || m.GetIsTargetIllusion() {
			return
		}
		a := x.slotOfName(x.combatName(m.GetAttackerName()))
		v := x.slotOfName(x.combatName(m.GetTargetName()))
		if a < 0 || v < 0 || a == v || m.GetValue() == 0 {
			return
		}
		inf := x.combatName(m.GetInflictorName())
		if inf == "dota_unknown" {
			inf = ""
		}
		f.HeroDamage = append(f.HeroDamage, HeroDamage{T: t, Attacker: a, Target: v, Value: int(m.GetValue()), Inflictor: inf})

	case dota.DOTA_COMBATLOG_TYPES_DOTA_COMBATLOG_DEATH:
		target := x.combatName(m.GetTargetName())
		// The damage source is the hero behind a summon or illusion.
		owner := x.slotOfName(x.combatName(m.GetDamageSourceName()))
		attacker := x.combatName(m.GetAttackerName())
		if owner < 0 {
			owner = x.slotOfName(attacker)
		}
		if owner < 0 {
			return
		}
		switch {
		case strings.HasPrefix(target, "npc_dota_creep_"):
			f.CreepKills = append(f.CreepKills, CreepKill{T: t, Slot: owner,
				Deny:   m.GetAttackerTeam() == m.GetTargetTeam(),
				Direct: x.slotOfName(attacker) == owner && !m.GetIsAttackerIllusion()})
		case strings.HasPrefix(target, "npc_dota_neutral_"):
			f.CreepKills = append(f.CreepKills, CreepKill{T: t, Slot: owner, Neutral: true,
				Direct: x.slotOfName(attacker) == owner && !m.GetIsAttackerIllusion()})
		case target == "npc_dota_observer_wards" || target == "npc_dota_sentry_wards":
			typ := "observer"
			if target == "npc_dota_sentry_wards" {
				typ = "sentry"
			}
			f.WardKills = append(f.WardKills, WardKill{T: t, Type: typ, Team: int(m.GetTargetTeam()), Killer: owner, Ward: -1})
		}

	case dota.DOTA_COMBATLOG_TYPES_DOTA_COMBATLOG_PURCHASE:
		s := x.slotOfName(x.combatName(m.GetTargetName()))
		item := x.combatName(m.GetValue())
		if s >= 0 && item != "" {
			f.Purchases = append(f.Purchases, Purchase{T: t, Slot: s, Item: item})
		}

	case dota.DOTA_COMBATLOG_TYPES_DOTA_COMBATLOG_PICKUP_RUNE:
		if s := x.slotOfName(x.combatName(m.GetTargetName())); s >= 0 {
			f.Runes = append(f.Runes, RuneUse{T: t, Slot: s, Rune: int(m.GetValue())})
		}

	case dota.DOTA_COMBATLOG_TYPES_DOTA_COMBATLOG_NEUTRAL_CAMP_STACK:
		s := x.slotOfName(x.combatName(m.GetDamageSourceName()))
		if s < 0 {
			s = x.slotOfName(x.combatName(m.GetAttackerName()))
		}
		if s >= 0 {
			f.Stacks = append(f.Stacks, Stack{T: t, Slot: s})
		}
	}
}

// factsOrder counts an order for its player. Orders are sent by the player's controller entity,
// whose index is the player id + 1.
func (x *extractor) factsOrder(m *dota.CDOTAUserMsg_SpectatorPlayerUnitOrders) {
	if x.clock < 0 {
		return
	}
	entindex, units := m.GetEntindex(), m.GetUnits()
	slot := -1
	if len(units) > 0 {
		if s, ok := x.slotByEntity[units[0]]; ok {
			slot = s
		}
	}
	if slot < 0 {
		if s, ok := x.slotByPID[int(entindex)-1]; ok {
			slot = s
		}
	}
	if slot < 0 || slot >= len(x.facts.OrdersPerMinute) {
		return
	}
	min := int(x.clock / 60)
	counts := x.facts.OrdersPerMinute[slot]
	for len(counts) <= min {
		counts = append(counts, 0)
	}
	counts[min]++
	x.facts.OrdersPerMinute[slot] = counts
	x.facts2Order(m, slot)
}

// finishFacts links ward kills to the timeline's wards: same type and team, and the ward entity
// disappeared at about the same time.
func (x *extractor) finishFacts() {
	used := map[int]bool{}
	for k := range x.facts.WardKills {
		wk := &x.facts.WardKills[k]
		best, bestDiff := -1, 2.0
		for i, w := range x.tl.Wards {
			if used[i] || w.Type != wk.Type || w.Team != wk.Team {
				continue
			}
			if d := math.Abs(w.End - wk.T); d < bestDiff {
				best, bestDiff = i, d
			}
		}
		if best >= 0 {
			used[best] = true
			wk.Ward = best
		}
	}
}
