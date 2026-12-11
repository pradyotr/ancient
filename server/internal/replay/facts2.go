package replay

import (
	"math"
	"strings"

	"github.com/dotabuff/manta"
	"github.com/dotabuff/manta/dota"
)

// Facts added in version 2: last hits, neutral camps, runes, orders, debuffs and projectiles.

// CreepAttack is an attack order by a hero on a lane creep whose health was at most
// creepAttackMaxHits times the hero's average attack damage. Analysis decides what counts as a
// last-hit attempt.
type CreepAttack struct {
	T     float64 `json:"t"`
	Slot  int     `json:"s"`
	Creep int32   `json:"c"` // entity index, the same as in CreepDeath
	HP    int     `json:"hp"`
	MaxHP int     `json:"max"`
	// Damage is the hero's average attack damage at the time (before the creep's armor).
	Damage int `json:"dmg"`
	// Own is true for a creep of the hero's own team (a deny attempt).
	Own bool `json:"own,omitempty"`
}

// CreepDeath is a lane creep dying. Killer is the slot of the hero that got the last hit or deny
// (-1 for creeps, towers, summons ...); Owner is the hero behind the killing unit, if any.
type CreepDeath struct {
	T      float64 `json:"t"`
	Creep  int32   `json:"c"`
	Team   int     `json:"team"`
	Killer int     `json:"k"`
	Owner  int     `json:"o"`
	X      int32   `json:"x"`
	Y      int32   `json:"y"`
}

// Camp is a neutral camp, at its spawner's position.
type Camp struct {
	X int32 `json:"x"`
	Y int32 `json:"y"`
}

// NeutralSpawn is one neutral creep: the camp it spawned at (index in Camps, -1 if none is near),
// when it spawned, and when it died or disappeared (0 if it lived to the end).
type NeutralSpawn struct {
	T    float64 `json:"t"`
	Camp int     `json:"camp"`
	End  float64 `json:"end"`
}

// NeutralAggro is an order by a hero that targets a neutral creep.
type NeutralAggro struct {
	T     float64 `json:"t"`
	Slot  int     `json:"s"`
	Spawn int     `json:"n"` // index in NeutralSpawns
	Camp  int     `json:"camp"`
	Spell bool    `json:"spell,omitempty"` // a spell or item, not an attack
}

// CampHit is lane creeps of a team damaging neutrals.
type CampHit struct {
	T    float64 `json:"t"`
	Team int     `json:"team"`
}

// Order is one player order. Type is Dota's unit order number (1 move, 2 move to unit, 3 attack
// move, 4 attack unit, 5 cast at a point, 6 cast on a unit, 8 cast without target, 10 hold, ...).
type Order struct {
	T       float64 `json:"t"`
	Slot    int     `json:"s"`
	Type    int     `json:"o"`
	X       int32   `json:"x,omitempty"`
	Y       int32   `json:"y,omitempty"`
	Target  int     `json:"v"` // target hero's slot, -1 if none
	Ability string  `json:"a,omitempty"`
}

// Debuff is a modifier an enemy hero put on a hero.
type Debuff struct {
	T       float64 `json:"t"`
	Source  int     `json:"a"`
	Target  int     `json:"v"`
	Ability string  `json:"ab"`
	Stun    float64 `json:"stun,omitempty"`
}

// Projectile is a linear projectile from a hero: from X/Y moving at VX/VY units per second, up to
// Distance units. End is when it was destroyed (hit something or ran out), 0 if unknown.
type Projectile struct {
	T        float64 `json:"t"`
	Slot     int     `json:"s"`
	X        int32   `json:"x"`
	Y        int32   `json:"y"`
	VX       int32   `json:"vx"`
	VY       int32   `json:"vy"`
	Distance int32   `json:"d"`
	End      float64 `json:"end,omitempty"`
}

type Disjoint struct {
	T    float64 `json:"t"`
	Slot int     `json:"s"`
}

const (
	creepAttackMaxHits = 3.0
	moveOrderGap       = 0.3 // seconds between recorded move orders of one player
	runePickupRange    = 400.0
	campRange          = 900.0
	campHitGap         = 1.0
)

// facts2 is the extraction state for version 2 facts.
type facts2 struct {
	laneCreeps    map[int32]bool  // alive lane and siege creeps
	pendingDeaths []pendingDeath  // combat log creep deaths not yet matched to an entity
	neutrals      map[int32]int   // neutral entity -> index in NeutralSpawns
	runes         map[int32]int   // rune entity -> rune type
	lastMove      map[int]float64 // slot -> clock of the last recorded move order
	lastCampHit   map[int]float64 // team -> clock
	projectiles   map[int32]int   // projectile handle -> index in Projectiles
}

type pendingDeath struct {
	tick          uint32
	t             float64
	team          int
	ranged, siege bool
	killer, owner int
}

func newFacts2() *facts2 {
	return &facts2{
		laneCreeps: map[int32]bool{}, neutrals: map[int32]int{}, runes: map[int32]int{},
		lastMove: map[int]float64{}, lastCampHit: map[int]float64{}, projectiles: map[int32]int{},
	}
}

// ---------- entities ----------

func (x *extractor) factsEntity(e *manta.Entity, op manta.EntityOp, cls string) {
	f2 := x.f2
	idx := e.GetIndex()
	created := op.Flag(manta.EntityOpCreated)
	deleted := op.Flag(manta.EntityOpDeleted)

	switch cls {
	case "CDOTA_NeutralSpawner":
		if created {
			px, py := position(e)
			x.facts.Camps = append(x.facts.Camps, Camp{X: int32(px), Y: int32(py)})
		}

	case "CDOTA_BaseNPC_Creep_Lane", "CDOTA_BaseNPC_Creep_Siege":
		if created {
			f2.laneCreeps[idx] = true
			return
		}
		if f2.laneCreeps[idx] && (deleted || num(e, "m_lifeState") != 0) {
			delete(f2.laneCreeps, idx)
			if x.started {
				x.creepDied(e, cls == "CDOTA_BaseNPC_Creep_Siege")
			}
		}

	case "CDOTA_BaseNPC_Creep_Neutral":
		if created && x.started {
			px, py := position(e)
			camp, best := -1, campRange
			for i, c := range x.facts.Camps {
				if d := math.Hypot(px-float64(c.X), py-float64(c.Y)); d < best {
					camp, best = i, d
				}
			}
			f2.neutrals[idx] = len(x.facts.NeutralSpawns)
			x.facts.NeutralSpawns = append(x.facts.NeutralSpawns, NeutralSpawn{T: r1(x.clock), Camp: camp})
			return
		}
		if i, ok := f2.neutrals[idx]; ok && (deleted || num(e, "m_lifeState") != 0) {
			if x.facts.NeutralSpawns[i].End == 0 {
				x.facts.NeutralSpawns[i].End = r1(x.clock)
			}
			if deleted {
				delete(f2.neutrals, idx)
			}
		}

	case "CDOTA_Item_Rune":
		if created {
			f2.runes[idx] = int(num(e, "m_iRuneType"))
			return
		}
		if deleted && x.started {
			rune, ok := f2.runes[idx]
			delete(f2.runes, idx)
			if !ok {
				return
			}
			rx, ry := position(e)
			slot, best := -1, runePickupRange
			for s := range x.tl.Players {
				hero := x.heroEntity(s)
				if hero == nil || num(hero, "m_lifeState") != 0 {
					continue
				}
				hx, hy := position(hero)
				if d := math.Hypot(hx-rx, hy-ry); d < best {
					slot, best = s, d
				}
			}
			if slot >= 0 {
				x.facts.Runes = append(x.facts.Runes, RuneUse{T: r1(x.clock), Slot: slot, Rune: rune})
			}
		}
	}
}

// creepDied records a lane creep's death. The combat log entry for it arrives in the same tick
// (usually just before), so the killer comes from the pending combat log deaths of the same team
// and creep type. When several match, the one whose killer hero is closest wins.
func (x *extractor) creepDied(e *manta.Entity, siege bool) {
	f2 := x.f2
	team := int(num(e, "m_iTeamNum"))
	ranged := num(e, "m_iAttackCapabilities") == 2
	cx, cy := position(e)
	best, bestDist := -1, math.Inf(1)
	for i, d := range f2.pendingDeaths {
		if d.team != team || d.siege != siege || (!siege && d.ranged != ranged) || x.p.NetTick-d.tick > 3 {
			continue
		}
		dist := 5000.0
		if d.killer >= 0 {
			if hero := x.heroEntity(d.killer); hero != nil {
				hx, hy := position(hero)
				dist = math.Hypot(hx-cx, hy-cy)
			}
		}
		if dist < bestDist {
			best, bestDist = i, dist
		}
	}
	cd := CreepDeath{T: r1(x.clock), Creep: e.GetIndex(), Team: team, Killer: -1, Owner: -1, X: int32(cx), Y: int32(cy)}
	if best >= 0 {
		d := f2.pendingDeaths[best]
		cd.Killer, cd.Owner = d.killer, d.owner
		f2.pendingDeaths = append(f2.pendingDeaths[:best], f2.pendingDeaths[best+1:]...)
	}
	x.facts.CreepDeaths = append(x.facts.CreepDeaths, cd)
}

// ---------- combat log ----------

func (x *extractor) facts2CombatLog(m *dota.CMsgDOTACombatLogEntry, t float64) {
	f2 := x.f2
	switch m.GetType() {
	case dota.DOTA_COMBATLOG_TYPES_DOTA_COMBATLOG_DEATH:
		target := x.combatName(m.GetTargetName())
		siege := strings.Contains(target, "_siege")
		if !strings.HasPrefix(target, "npc_dota_creep_goodguys") && !strings.HasPrefix(target, "npc_dota_creep_badguys") && !siege {
			return
		}
		// Drop stale entries (a death whose entity we never saw).
		keep := f2.pendingDeaths[:0]
		for _, d := range f2.pendingDeaths {
			if x.p.NetTick-d.tick <= 3 {
				keep = append(keep, d)
			}
		}
		f2.pendingDeaths = keep
		killer := -1
		if !m.GetIsAttackerIllusion() {
			killer = x.slotOfName(x.combatName(m.GetAttackerName()))
		}
		f2.pendingDeaths = append(f2.pendingDeaths, pendingDeath{
			tick: x.p.NetTick, t: t, team: int(m.GetTargetTeam()), ranged: strings.Contains(target, "ranged"), siege: siege,
			killer: killer, owner: x.slotOfName(x.combatName(m.GetDamageSourceName())),
		})

	case dota.DOTA_COMBATLOG_TYPES_DOTA_COMBATLOG_DAMAGE:
		attacker := x.combatName(m.GetAttackerName())
		if !strings.HasPrefix(x.combatName(m.GetTargetName()), "npc_dota_neutral_") {
			return
		}
		if !strings.HasPrefix(attacker, "npc_dota_creep_goodguys") && !strings.HasPrefix(attacker, "npc_dota_creep_badguys") {
			return
		}
		team := int(m.GetAttackerTeam())
		if last, ok := f2.lastCampHit[team]; ok && t-last < campHitGap {
			return
		}
		f2.lastCampHit[team] = t
		x.facts.CampHits = append(x.facts.CampHits, CampHit{T: t, Team: team})

	case dota.DOTA_COMBATLOG_TYPES_DOTA_COMBATLOG_MODIFIER_ADD:
		if !m.GetIsAttackerHero() || !m.GetIsTargetHero() || m.GetIsAttackerIllusion() || m.GetIsTargetIllusion() ||
			m.GetAttackerTeam() == m.GetTargetTeam() {
			return
		}
		a := x.slotOfName(x.combatName(m.GetAttackerName()))
		v := x.slotOfName(x.combatName(m.GetTargetName()))
		ability := x.combatName(m.GetModifierAbility())
		if a < 0 || v < 0 || ability == "" || ability == "dota_unknown" {
			return
		}
		x.facts.Debuffs = append(x.facts.Debuffs, Debuff{T: t, Source: a, Target: v, Ability: ability,
			Stun: math.Round(float64(m.GetStunDuration())*10) / 10})
	}
}

// ---------- orders ----------

func (x *extractor) facts2Order(m *dota.CDOTAUserMsg_SpectatorPlayerUnitOrders, slot int) {
	f2 := x.f2
	t := r1(x.clock)
	ot := dota.DotaunitorderT(m.GetOrderType())
	switch ot {
	case dota.DotaunitorderT_DOTA_UNIT_ORDER_MOVE_TO_POSITION, dota.DotaunitorderT_DOTA_UNIT_ORDER_MOVE_TO_TARGET,
		dota.DotaunitorderT_DOTA_UNIT_ORDER_ATTACK_MOVE:
		if last, ok := f2.lastMove[slot]; ok && x.clock-last < moveOrderGap {
			return
		}
		f2.lastMove[slot] = x.clock
	}
	o := Order{T: t, Slot: slot, Type: int(ot), Target: -1}
	if pos := m.GetPosition(); pos != nil {
		o.X, o.Y = int32(pos.GetX()), int32(pos.GetY())
	}
	target := m.GetTargetIndex()
	if s, ok := x.slotByEntity[target]; ok && target != 0 {
		o.Target = s
	}
	switch ot {
	case dota.DotaunitorderT_DOTA_UNIT_ORDER_CAST_POSITION, dota.DotaunitorderT_DOTA_UNIT_ORDER_CAST_TARGET,
		dota.DotaunitorderT_DOTA_UNIT_ORDER_CAST_TARGET_TREE, dota.DotaunitorderT_DOTA_UNIT_ORDER_CAST_NO_TARGET,
		dota.DotaunitorderT_DOTA_UNIT_ORDER_CAST_TOGGLE, dota.DotaunitorderT_DOTA_UNIT_ORDER_VECTOR_TARGET_POSITION:
		if ab := x.p.FindEntity(m.GetAbilityId()); ab != nil {
			o.Ability = x.entityName(ab)
		}
	}
	x.facts.Orders = append(x.facts.Orders, o)

	// Orders on creeps: last-hit attempts and neutral aggro.
	attack := ot == dota.DotaunitorderT_DOTA_UNIT_ORDER_ATTACK_TARGET
	spell := ot == dota.DotaunitorderT_DOTA_UNIT_ORDER_CAST_TARGET
	if !attack && !spell {
		return
	}
	if i, ok := f2.neutrals[target]; ok {
		x.facts.NeutralAggro = append(x.facts.NeutralAggro, NeutralAggro{T: t, Slot: slot, Spawn: i,
			Camp: x.facts.NeutralSpawns[i].Camp, Spell: spell})
		return
	}
	if !attack || !f2.laneCreeps[target] {
		return
	}
	creep := x.p.FindEntity(target)
	hero := x.heroEntity(slot)
	if creep == nil || hero == nil {
		return
	}
	dmg := (num(hero, "m_iDamageMin")+num(hero, "m_iDamageMax"))/2 + num(hero, "m_iDamageBonus")
	hp := num(creep, "m_iHealth")
	if dmg <= 0 || hp > creepAttackMaxHits*dmg {
		return
	}
	x.facts.CreepAttacks = append(x.facts.CreepAttacks, CreepAttack{
		T: t, Slot: slot, Creep: target, HP: int(hp), MaxHP: int(num(creep, "m_iMaxHealth")), Damage: int(math.Round(dmg)),
		Own: int(num(creep, "m_iTeamNum")) == x.tl.Players[slot].Team,
	})
}

// ---------- projectiles ----------

func (x *extractor) onLinearProjectile(m *dota.CDOTAUserMsg_CreateLinearProjectile) error {
	if !x.started {
		return nil
	}
	slot, ok := x.slotByEntity[m.GetEntindex()]
	if !ok {
		return nil
	}
	p := Projectile{T: r1(x.clock), Slot: slot, Distance: int32(m.GetDistance())}
	if o := m.GetOrigin(); o != nil {
		p.X, p.Y = int32(o.GetX()), int32(o.GetY())
	}
	if v := m.GetVelocity(); v != nil {
		p.VX, p.VY = int32(v.GetX()), int32(v.GetY())
	}
	x.f2.projectiles[m.GetHandle()] = len(x.facts.Projectiles)
	x.facts.Projectiles = append(x.facts.Projectiles, p)
	return nil
}

func (x *extractor) onDestroyLinearProjectile(m *dota.CDOTAUserMsg_DestroyLinearProjectile) error {
	if i, ok := x.f2.projectiles[m.GetHandle()]; ok {
		x.facts.Projectiles[i].End = r1(x.clock)
		delete(x.f2.projectiles, m.GetHandle())
	}
	return nil
}

func (x *extractor) onDodgeProjectiles(m *dota.CDOTAUserMsg_DodgeTrackingProjectiles) error {
	if !x.started || m.GetAttacksOnly() {
		return nil
	}
	if slot, ok := x.slotByEntity[m.GetEntindex()]; ok {
		x.facts.Disjoints = append(x.facts.Disjoints, Disjoint{T: r1(x.clock), Slot: slot})
	}
	return nil
}

// CounterFields are the team data fields recorded in Facts.Counters, by name in the facts.
// Float fields (stuns) are stored times 10.
var CounterFields = map[string]string{
	"campsStacked":      "m_iCampsStacked",
	"creepsStacked":     "m_iCreepsStacked",
	"runePickups":       "m_iRunePickups",
	"missCount":         "m_iMissCount",
	"claimedMissCount":  "m_iClaimedMissCount",
	"claimedDenyCount":  "m_iClaimedDenyCount",
	"nearbyCreepDeaths": "m_iNearbyCreepDeathCount",
	"wardsDestroyed":    "m_iWardsDestroyed",
	"smokesUsed":        "m_iSmokesUsed",
	"tpScrollsBought":   "m_iTPScrollsPurchased",
	"goldLostToDeath":   "m_iGoldLostToDeath",
	"goldOnSupport":     "m_iGoldSpentOnSupport",
	"stuns":             "m_fStuns",
}

// sampleCounters records changes of Valve's per-player counters. pre is the player's prefix in
// the team data entity.
func (x *extractor) sampleCounters(i int, e *manta.Entity, pre string, t float64) {
	if x.facts.Counters == nil {
		x.facts.Counters = make([]map[string][][2]int, len(x.tl.Players))
	}
	c := x.facts.Counters[i]
	if c == nil {
		c = map[string][][2]int{}
		x.facts.Counters[i] = c
	}
	for name, field := range CounterFields {
		v := num(e, pre+field)
		if name == "stuns" {
			v *= 10
		}
		iv := int(math.Round(v))
		list := c[name]
		if n := len(list); (n == 0 && iv != 0) || (n > 0 && list[n-1][1] != iv) {
			c[name] = append(list, [2]int{int(math.Round(t * 10)), iv})
		}
	}
}
