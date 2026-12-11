package replay

// Timeline is everything the 2D replay viewer needs, extracted from one replay.
// It is sent to the app as gzipped JSON. Arrays are columnar (one array per field) because that
// is much smaller after gzip than one object per frame.
//
// Time is the in-game clock in seconds: 0 is the horn, negative is pre-game. Paused time is skipped.
// Positions are Dota world units. The map runs from about -8300 to +8300 on both axes, with
// Radiant bottom-left and Dire top-right; +y is north.
type Timeline struct {
	Version   int    `json:"version"`
	MatchID   int64  `json:"matchId"`
	GameBuild uint32 `json:"gameBuild"`

	// Hero frames are sampled every Interval seconds, starting at Start.
	Start    float64 `json:"start"`
	Interval float64 `json:"interval"`
	Frames   int     `json:"frames"`
	End      float64 `json:"end"`

	Players []Player `json:"players"`

	// Units (creeps, neutrals, couriers, Roshan, illusions, runes) are sampled every UnitInterval
	// seconds from Start. UnitFrames[i] is a flat list of UnitStride values per unit; see UnitFields.
	UnitInterval float64   `json:"unitInterval"`
	UnitFields   []string  `json:"unitFields"`
	UnitStride   int       `json:"unitStride"`
	UnitFrames   [][]int32 `json:"unitFrames"`

	Buildings []Building `json:"buildings"`
	Wards     []Ward     `json:"wards"`
	Events    []Event    `json:"events"`

	// Added in version 2.
	Casts []Cast `json:"casts"`
	Buffs []Buff `json:"buffs"`

	// Added in version 3: all and team chat, in time order.
	Chat []ChatMessage `json:"chat"`
}

// TimelineVersion is the current format. Bump it when the format changes; timelines saved with an
// older version are parsed again when the app asks for them.
// Version 4 has the same fields as 3 but fixes combat log times (kills, casts, buffs) in games with
// pauses, and ends wards when they die instead of when their entity is removed.
const TimelineVersion = 4

// Unit kinds used in UnitFrames.
const (
	KindLane     = 0
	KindSiege    = 1
	KindNeutral  = 2
	KindCourier  = 3
	KindRoshan   = 4
	KindTormentr = 5
	KindIllusion = 6
	KindSummon   = 7
	KindRune     = 8
)

// Player is one of the 10 players and their hero's state over time.
type Player struct {
	Slot      int    `json:"slot"` // 0-4 Radiant, 5-9 Dire
	Team      int    `json:"team"` // 2 Radiant, 3 Dire
	AccountID int64  `json:"accountId"`
	Name      string `json:"name"`
	HeroID    int    `json:"heroId"`
	HeroName  string `json:"heroName"` // e.g. npc_dota_hero_axe

	// One value per frame.
	X        []int32 `json:"x"`
	Y        []int32 `json:"y"`
	HP       []int32 `json:"hp"`
	MaxHP    []int32 `json:"maxHp"`
	Mana     []int32 `json:"mana"`
	MaxMana  []int32 `json:"maxMana"`
	Level    []int32 `json:"level"`
	Alive    []int32 `json:"alive"` // 1 alive, 0 dead
	NetWorth []int32 `json:"netWorth"`
	Gold     []int32 `json:"gold"`
	XP       []int32 `json:"xp"`
	LastHits []int32 `json:"lastHits"`
	Denies   []int32 `json:"denies"`
	Kills    []int32 `json:"kills"`
	Deaths   []int32 `json:"deaths"`
	Assists  []int32 `json:"assists"`

	// Inventory changes. Each entry is the full inventory from that time on.
	Items []ItemState `json:"items"`

	// Ability changes (version 3). Each entry is the full list of visible abilities from that time on.
	Abilities []AbilityState `json:"abilities"`
}

// AbilityState is a hero's visible abilities from time T until the next AbilityState, in slot order.
// Talents and hidden abilities are left out. Stolen marks spells Rubick has stolen.
type AbilityState struct {
	T     float64       `json:"t"`
	Slots []AbilitySlot `json:"slots"`
}

type AbilitySlot struct {
	Name   string `json:"name"` // e.g. lion_impale, rubick_spell_steal
	Level  int    `json:"level"`
	Stolen bool   `json:"stolen,omitempty"`
}

// ChatMessage is one chat line from a player.
type ChatMessage struct {
	T       float64 `json:"t"`
	Slot    int     `json:"slot"`
	Channel string  `json:"channel"` // all, team
	Text    string  `json:"text"`
}

// ItemState is a hero's inventory from time T until the next ItemState.
// Slots holds item names (e.g. "item_blink") or "" for empty, in this order:
// 6 inventory slots, 3 backpack slots, teleport slot, neutral slot, neutral enchantment slot.
type ItemState struct {
	T     float64  `json:"t"`
	Slots []string `json:"slots"`
}

// Building is a tower, barracks, Ancient, fountain or outpost.
type Building struct {
	Name  string  `json:"name"` // e.g. npc_dota_goodguys_tower1_top
	Type  string  `json:"type"` // tower, barracks, fort, fountain, outpost
	Team  int     `json:"team"`
	X     int32   `json:"x"`
	Y     int32   `json:"y"`
	MaxHP int32   `json:"maxHp"`
	HP    [][]int `json:"hp"`              // [clock*10, hp] each time hp changes (sampled every UnitInterval)
	Death float64 `json:"death,omitempty"` // clock when destroyed, 0 if it survived
}

// Ward is an observer or sentry ward.
type Ward struct {
	Type  string  `json:"type"` // observer, sentry
	Team  int     `json:"team"`
	Owner int     `json:"owner"` // player slot, -1 if unknown
	X     int32   `json:"x"`
	Y     int32   `json:"y"`
	Start float64 `json:"start"`
	End   float64 `json:"end"`
}

// Event is something to mark on the timeline and show in the kill feed.
type Event struct {
	T float64 `json:"t"`
	// kill, building, roshan, tormentor, firstblood, buyback, and (version 3) multikill, streak.
	Type string `json:"type"`
	// Player slots involved, -1 if none (e.g. the killer was a tower or creep).
	Victim  int    `json:"victim"`
	Killer  int    `json:"killer"`
	Assists []int  `json:"assists,omitempty"`
	Name    string `json:"name,omitempty"` // building name, killer unit name or item name
	Team    int    `json:"team,omitempty"` // team that did it
	X       int32  `json:"x,omitempty"`
	Y       int32  `json:"y,omitempty"`
	// multikill: 2 double kill, 3 triple, 4 ultra, 5 rampage. streak: 3 killing spree ... 10 beyond godlike.
	Count int `json:"count,omitempty"`
}

// Cast is one use of an ability or item by a player's hero.
//
// Kind says how it was aimed:
//   - "unit": at a unit. Target is the hero's slot (or -1 for a creep, building ...); X/Y is the
//     target's position at cast time.
//   - "point": at a point X/Y.
//   - "vector": a vector-targeted spell from X/Y towards X2/Y2.
//   - "none": no target. X/Y is the caster's position at cast time.
type Cast struct {
	T      float64 `json:"t"`
	Caster int     `json:"caster"` // player slot
	Name   string  `json:"name"`   // ability or item, e.g. lion_impale, item_blink
	Kind   string  `json:"kind"`
	Target int     `json:"target"`
	X      int32   `json:"x"`
	Y      int32   `json:"y"`
	X2     int32   `json:"x2,omitempty"`
	Y2     int32   `json:"y2,omitempty"`
	Radius int     `json:"radius,omitempty"` // area of effect in world units, 0 if none or unknown
}

// Buff is a protective modifier on a hero, such as Aphotic Shield, a Pipe barrier or BKB.
type Buff struct {
	Slot  int     `json:"slot"`
	Icon  string  `json:"icon"` // ability or item that gives it, e.g. item_pipe
	Kind  string  `json:"kind"` // barrier, immune, save
	Start float64 `json:"start"`
	End   float64 `json:"end"`
}
