package replay

import (
	"encoding/json"
	"math"
	"strconv"
	"strings"

	"github.com/dotabuff/manta/dota"
)

// SpellRadii maps an ability or item name (e.g. "alchemist_acid_spray", "item_pipe") to its area of
// effect per level, in world units. It is built from OpenDota's abilities and items constants.
type SpellRadii map[string][]int

// LoadSpellRadii reads OpenDota /constants/abilities and /constants/items. Either may be nil.
func LoadSpellRadii(abilities, items []byte) SpellRadii {
	out := SpellRadii{}
	type attrib struct {
		Key   string          `json:"key"`
		Value json.RawMessage `json:"value"`
	}
	type entry struct {
		Behavior json.RawMessage `json:"behavior"`
		Attrib   []attrib        `json:"attrib"`
	}
	load := func(data []byte, prefix string) {
		var m map[string]entry
		if json.Unmarshal(data, &m) != nil {
			return
		}
		for name, e := range m {
			noTarget := strings.Contains(string(e.Behavior), "No Target")
			values := map[string][]int{}
			keys := make([]string, 0, len(e.Attrib))
			for _, a := range e.Attrib {
				if v := parseLevels(a.Value); len(v) > 0 {
					values[a.Key] = v
					keys = append(keys, a.Key)
				}
			}
			r := pickRadius(keys, values, prefix != "" && noTarget)
			if key, ok := radiusKey[prefix+name]; ok {
				r = values[key] // "" gives nil: no area
			}
			if len(r) > 0 {
				out[prefix+name] = r
			}
		}
	}
	load(abilities, "")
	load(items, "item_")
	return out
}

// radiusKey names the attribute to use for spells that pickRadius gets wrong. An empty key means
// the spell gets no area.
var radiusKey = map[string]string{
	"bex_eldritch_grasp": "tentacle_range", // grabs every enemy this close to the target
	"bex_shriek":         "",               // a cone; radial_blast_radius is only for the ultimate form
}

// pickRadius chooses the attribute that best describes a spell's area: a known area key first, then
// any other "*_radius" that isn't vision, an aura, a pickup or a search range. Auras count only for
// active items with no target (Crimson Guard), whose active hits everyone in the aura.
func pickRadius(keys []string, values map[string][]int, allowAura bool) []int {
	for _, k := range []string{"radius", "area_of_effect", "aoe_radius", "application_radius", "replenish_radius",
		"heal_radius", "barrier_radius", "blast_radius", "pull_radius", "echo_slam_damage_range"} {
		if v, ok := values[k]; ok {
			return v
		}
	}
	skip := []string{"vision", "visibility", "aura", "search", "bonus", "reticle", "start", "end", "secondary",
		"tree", "creep", "scepter", "shard", "charge", "soul", "bash", "watch"}
outer:
	for _, k := range keys {
		if !strings.HasSuffix(k, "radius") {
			continue
		}
		for _, w := range skip {
			if strings.Contains(k, w) {
				continue outer
			}
		}
		return values[k]
	}
	if allowAura {
		if v, ok := values["aura_radius"]; ok {
			return v
		}
	}
	return nil
}

// parseLevels reads "350", "9 / 8 / 7" or ["350", "400"] into per-level numbers.
func parseLevels(raw json.RawMessage) []int {
	var parts []string
	var s string
	var arr []string
	switch {
	case json.Unmarshal(raw, &s) == nil:
		parts = strings.FieldsFunc(s, func(r rune) bool { return r == '/' || r == ' ' })
	case json.Unmarshal(raw, &arr) == nil:
		parts = arr
	default:
		return nil
	}
	var out []int
	for _, p := range parts {
		f, err := strconv.ParseFloat(strings.TrimSpace(p), 64)
		if err != nil || f <= 0 {
			return nil
		}
		out = append(out, int(math.Round(f)))
	}
	return out
}

func (r SpellRadii) at(name string, level int) int {
	v := r[name]
	if len(v) == 0 {
		return 0
	}
	if level < 1 {
		level = 1
	}
	if level > len(v) {
		level = len(v)
	}
	return v[level-1]
}

// skipCast is true for casts that would only add noise on the map.
func skipCast(name string) bool {
	if strings.HasPrefix(name, "ability_") || strings.HasPrefix(name, "courier_") {
		return true // outpost capture, lanterns, famango ...
	}
	switch name {
	case "item_power_treads", "item_ward_observer", "item_ward_sentry", "item_ward_dispenser",
		"item_tango", "item_tango_single", "item_clarity", "item_flask", "item_enchanted_mango",
		"item_faerie_fire", "item_bottle", "item_tpscroll_sentinel", "item_famango", "item_great_famango",
		"item_greater_famango", "item_madstone_bundle":
		return true
	}
	return false
}

// Buff kinds.
const (
	BuffBarrier = "barrier" // absorbs or blocks damage
	BuffImmune  = "immune"  // spell immunity
	BuffSave    = "save"    // other protection (can't die, untargetable, heal)
)

// buffModifiers lists the hero modifiers shown on the map: modifier name -> icon (ability or item) and kind.
var buffModifiers = map[string]struct{ icon, kind string }{
	"modifier_abaddon_aphotic_shield":             {"abaddon_aphotic_shield", BuffBarrier},
	"modifier_item_pipe_barrier":                  {"item_pipe", BuffBarrier},
	"modifier_item_hood_of_defiance_barrier":      {"item_hood_of_defiance", BuffBarrier},
	"modifier_item_crimson_guard_extra":           {"item_crimson_guard", BuffBarrier},
	"modifier_item_eternal_shroud_barrier":        {"item_eternal_shroud", BuffBarrier},
	"modifier_ember_spirit_flame_guard":           {"ember_spirit_flame_guard", BuffBarrier},
	"modifier_templar_assassin_refraction_absorb": {"templar_assassin_refraction", BuffBarrier},
	"modifier_rune_shield":                        {"rune_shield", BuffBarrier},
	"modifier_medusa_mana_shield":                 {"medusa_mana_shield", BuffBarrier},
	"modifier_treant_living_armor":                {"treant_living_armor", BuffBarrier},
	"modifier_item_solar_crest_armor_addition":    {"item_solar_crest", BuffBarrier},
	"modifier_black_king_bar_immune":              {"item_black_king_bar", BuffImmune},
	"modifier_item_lotus_orb_active":              {"item_lotus_orb", BuffSave},
	"modifier_item_glimmer_cape_fade":             {"item_glimmer_cape", BuffSave},
	"modifier_item_aeon_disk_buff":                {"item_aeon_disk", BuffSave},
	"modifier_ghost_state":                        {"item_ghost", BuffSave},
	"modifier_item_blade_mail_reflect":            {"item_blade_mail", BuffSave},
	"modifier_dazzle_shallow_grave":               {"dazzle_shallow_grave", BuffSave},
	"modifier_oracle_false_promise_timer":         {"oracle_false_promise", BuffSave},
	"modifier_omniknight_guardian_angel":          {"omniknight_guardian_angel", BuffSave},
	"modifier_winter_wyvern_cold_embrace":         {"winter_wyvern_cold_embrace", BuffSave},
	"modifier_abaddon_borrowed_time":              {"abaddon_borrowed_time", BuffSave},
}

// ---------- unit orders and casts ----------

// pendingOrder is the last cast order a player gave for one ability. The cast itself comes later
// in the combat log (after the hero walks into range), and carries no position.
type pendingOrder struct {
	t      float64
	kind   string
	x, y   float64
	x2, y2 float64
	target int32 // entity index, 0 if none
}

type vectorPoint struct {
	t    float64
	x, y float64
}

const orderMaxAge = 20.0 // seconds between an order and its cast

func (x *extractor) onOrder(m *dota.CDOTAUserMsg_SpectatorPlayerUnitOrders) error {
	if !x.started {
		return nil
	}
	x.factsOrder(m)
	if len(m.GetUnits()) == 0 {
		return nil
	}
	ot := dota.DotaunitorderT(m.GetOrderType())
	switch ot {
	case dota.DotaunitorderT_DOTA_UNIT_ORDER_CAST_POSITION, dota.DotaunitorderT_DOTA_UNIT_ORDER_CAST_TARGET,
		dota.DotaunitorderT_DOTA_UNIT_ORDER_CAST_TARGET_TREE, dota.DotaunitorderT_DOTA_UNIT_ORDER_CAST_NO_TARGET,
		dota.DotaunitorderT_DOTA_UNIT_ORDER_VECTOR_TARGET_POSITION:
	default:
		return nil
	}
	slot, ok := x.slotByEntity[m.GetUnits()[0]]
	if !ok {
		return nil
	}
	ab := x.p.FindEntity(m.GetAbilityId())
	if ab == nil {
		return nil
	}
	name := x.entityName(ab)
	if name == "" {
		return nil
	}
	pos := m.GetPosition()
	px, py := float64(pos.GetX()), float64(pos.GetY())
	if ot == dota.DotaunitorderT_DOTA_UNIT_ORDER_VECTOR_TARGET_POSITION {
		x.vectors[slot][name] = vectorPoint{t: x.clock, x: px, y: py}
		return nil
	}
	o := pendingOrder{t: x.clock, kind: "none"}
	switch ot {
	case dota.DotaunitorderT_DOTA_UNIT_ORDER_CAST_POSITION:
		o.kind, o.x, o.y = "point", px, py
		if v, ok := x.vectors[slot][name]; ok && x.clock-v.t < 2 {
			o.kind, o.x2, o.y2 = "vector", v.x, v.y
			delete(x.vectors[slot], name)
		}
	case dota.DotaunitorderT_DOTA_UNIT_ORDER_CAST_TARGET:
		o.kind, o.target = "unit", m.GetTargetIndex()
	case dota.DotaunitorderT_DOTA_UNIT_ORDER_CAST_TARGET_TREE:
		if px != 0 || py != 0 {
			o.kind, o.x, o.y = "point", px, py
		}
	}
	x.orders[slot][name] = o
	return nil
}

// addCast records an ability or item use from the combat log.
func (x *extractor) addCast(m *dota.CMsgDOTACombatLogEntry, t float64) {
	if !m.GetIsAttackerHero() || m.GetIsAttackerIllusion() || m.GetIsAbilityToggleOff() {
		return
	}
	slot, ok := x.slotByHero[x.combatName(m.GetAttackerName())]
	if !ok {
		return
	}
	name := x.combatName(m.GetInflictorName())
	if name == "" || skipCast(name) {
		return
	}
	level := int(m.GetAbilityLevel())
	c := Cast{T: t, Caster: slot, Name: name, Kind: "none", Target: -1, Radius: x.radii.at(name, level)}
	var hx, hy float64
	if hero := x.heroEntity(slot); hero != nil {
		hx, hy = position(hero)
		c.X, c.Y = int32(hx), int32(hy)
	}
	targetName := x.combatName(m.GetTargetName())
	if m.GetIsTargetHero() && !m.GetIsTargetIllusion() && !m.GetTargetIsSelf() {
		if s, ok := x.slotByHero[targetName]; ok {
			c.Kind, c.Target = "unit", s
		}
	}
	if o, ok := x.orders[slot][name]; ok && x.clock-o.t <= orderMaxAge {
		delete(x.orders[slot], name)
		switch o.kind {
		case "point", "vector":
			c.Kind, c.X, c.Y, c.X2, c.Y2 = o.kind, int32(o.x), int32(o.y), int32(o.x2), int32(o.y2)
		case "unit":
			c.Kind = "unit"
			if s, ok := x.slotByEntity[o.target]; ok {
				c.Target = s
			}
			if e := x.p.FindEntity(o.target); e != nil {
				tx, ty := position(e)
				c.X, c.Y = int32(tx), int32(ty)
			}
		}
	}
	if c.Kind == "vector" {
		c.X2, c.Y2 = vectorEnd(c, hx, hy)
	}
	if c.Kind == "unit" && c.Target >= 0 {
		if e := x.heroEntity(c.Target); e != nil {
			tx, ty := position(e)
			c.X, c.Y = int32(tx), int32(ty)
		}
	}
	x.tl.Casts = append(x.tl.Casts, c)
}

// onModifier tracks the buffs in buffModifiers on real heroes.
func (x *extractor) onModifier(m *dota.CMsgDOTACombatLogEntry, t float64, added bool) {
	if !m.GetIsTargetHero() || m.GetIsTargetIllusion() {
		return
	}
	mod := x.combatName(m.GetInflictorName())
	info, ok := buffModifiers[mod]
	if !ok {
		info, mod, ok = selfBuff(mod, x.combatName(m.GetAttackerName()), x.combatName(m.GetTargetName()))
	}
	if !ok {
		return
	}
	slot, ok := x.slotByHero[x.combatName(m.GetTargetName())]
	if !ok {
		return
	}
	key := buffKey{slot, mod}
	if added {
		if _, open := x.openBuffs[key]; open {
			return // refreshed
		}
		x.openBuffs[key] = len(x.tl.Buffs)
		x.tl.Buffs = append(x.tl.Buffs, Buff{Slot: slot, Icon: info.icon, Kind: info.kind, Start: t})
		return
	}
	if i, open := x.openBuffs[key]; open {
		x.tl.Buffs[i].End = t
		delete(x.openBuffs, key)
	}
}

// selfBuffs are buffs a hero puts on itself, matched by modifier name prefix. Valve names modifiers
// after their ability, but the exact suffix of a new hero's modifier is not known in advance.
var selfBuffs = []struct{ prefix, hero, icon, kind string }{
	{"modifier_bex_howling_mass", "npc_dota_hero_bex", "bex_howling_mass", BuffBarrier}, // all-damage barrier
}

// selfBuff matches mod against selfBuffs. It returns the prefix as the key, so that two modifiers of
// one ability give one buff.
func selfBuff(mod, attacker, target string) (struct{ icon, kind string }, string, bool) {
	for _, b := range selfBuffs {
		if strings.HasPrefix(mod, b.prefix) && attacker == b.hero && target == b.hero {
			return struct{ icon, kind string }{b.icon, b.kind}, b.prefix, true
		}
	}
	return struct{ icon, kind string }{}, mod, false
}

type buffKey struct {
	slot int
	mod  string
}

// endBuffs closes every open buff on a hero (it died) or on everyone (slot -1, game over).
func (x *extractor) endBuffs(slot int, t float64) {
	for k, i := range x.openBuffs {
		if slot < 0 || k.slot == slot {
			x.tl.Buffs[i].End = t
			delete(x.openBuffs, k)
		}
	}
}

// vectorLength is how far a vector-targeted spell is drawn when the drag was shorter.
const vectorLength = 900.0

// vectorEnd returns where to draw the end of a vector cast. The order only gives a direction point,
// often a few units from the start (quick cast); then the direction from the caster is used.
func vectorEnd(c Cast, casterX, casterY float64) (int32, int32) {
	sx, sy := float64(c.X), float64(c.Y)
	dx, dy := float64(c.X2)-sx, float64(c.Y2)-sy
	n := math.Hypot(dx, dy)
	if n < 50 {
		dx, dy = sx-casterX, sy-casterY
		n = math.Hypot(dx, dy)
	}
	if n < 1 {
		return int32(sx), int32(sy)
	}
	l := math.Max(n, vectorLength)
	return int32(sx + dx/n*l), int32(sy + dy/n*l)
}
