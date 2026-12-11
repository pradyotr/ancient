package replay

import (
	"fmt"
	"io"
	"math"
	"sort"
	"strings"

	"github.com/dotabuff/manta"
	"github.com/dotabuff/manta/dota"
)

const (
	ticksPerSecond = 30.0
	heroInterval   = 0.5
	unitInterval   = 1.0
	nullHandle     = 16777215
	steamIDBase    = 76561197960265728
	// Pre-game lasts 90 seconds before the horn.
	preGameSeconds = 90.0
)

// Item slots recorded in ItemState.Slots, by index in m_hItems.
var itemSlots = []int{0, 1, 2, 3, 4, 5, 6, 7, 8, 15, 16, 17}

// Parse reads a decompressed .dem and builds the viewer timeline. radii gives spell areas and may be nil.
func Parse(r io.Reader, matchID int64, radii SpellRadii) (*Timeline, error) {
	tl, _, err := ParseWithFacts(r, matchID, radii)
	return tl, err
}

// ParseWithFacts builds the viewer timeline and the facts used by match analysis in one pass.
func ParseWithFacts(r io.Reader, matchID int64, radii SpellRadii) (*Timeline, *Facts, error) {
	p, err := manta.NewStreamParser(r)
	if err != nil {
		return nil, nil, err
	}
	x := &extractor{
		p:          p,
		tl:         &Timeline{Version: TimelineVersion, MatchID: matchID, Interval: heroInterval, UnitInterval: unitInterval},
		radii:      radii,
		openBuffs:  map[buffKey]int{},
		buildings:  map[int32]int{},
		wards:      map[int32]int{},
		units:      map[int32]int{},
		slotByHero: map[string]int{},
		slotByPID:  map[int]int{},
		facts:      &Facts{Version: FactsVersion, MatchID: matchID},
		f2:         newFacts2(),
	}
	x.tl.UnitFields = []string{"x/8", "y/8", "team", "kind", "hpPct|runeType"}
	x.tl.UnitStride = len(x.tl.UnitFields)

	p.OnEntity(x.onEntity)
	p.Callbacks.OnCMsgDOTACombatLogEntry(x.onCombatLog)
	p.Callbacks.OnCDOTAUserMsg_SpectatorPlayerUnitOrders(x.onOrder)
	p.Callbacks.OnCDOTAUserMsg_ChatMessage(x.onChatMessage)
	p.Callbacks.OnCUserMessageSayText2(x.onSayText2)
	p.Callbacks.OnCDOTAUserMsg_CreateLinearProjectile(x.onLinearProjectile)
	p.Callbacks.OnCDOTAUserMsg_DestroyLinearProjectile(x.onDestroyLinearProjectile)
	p.Callbacks.OnCDOTAUserMsg_DodgeTrackingProjectiles(x.onDodgeProjectiles)

	if err := p.Start(); err != nil {
		return nil, nil, fmt.Errorf("parse replay: %w", err)
	}
	if x.tl.Frames == 0 {
		return nil, nil, fmt.Errorf("parse replay: no game frames found")
	}
	x.finish()
	x.finishFacts()
	return x.tl, x.facts, nil
}

type extractor struct {
	p  *manta.Parser
	tl *Timeline

	rules     *manta.Entity
	resource  *manta.Entity
	teamData  map[int]*manta.Entity // team number -> CDOTA_DataRadiant / CDOTA_DataDire
	buildings map[int32]int         // entity index -> index in tl.Buildings
	wards     map[int32]int         // entity index -> index in tl.Wards
	units     map[int32]int         // entity index -> kind

	playersReady bool
	// Per player: index into PlayerResource arrays and steam id.
	resIndex   []int
	steamIDs   []uint64
	slotByHero map[string]int
	slotByPID  map[int]int // hero m_iPlayerID -> slot

	clock         float64 // current game clock
	nextHeroFrame float64
	nextUnitFrame float64
	started       bool
	lastItems     [][]string
	lastAbilities [][]AbilitySlot

	radii        SpellRadii
	slotByEntity map[int32]int             // real hero entity index -> slot
	orders       []map[string]pendingOrder // per slot, by ability name
	vectors      []map[string]vectorPoint
	openBuffs    map[buffKey]int // -> index in tl.Buffs

	facts *Facts
	f2    *facts2
}

// ---------- value helpers ----------

func num(e *manta.Entity, name string) float64 {
	if e == nil {
		return 0
	}
	switch v := e.Get(name).(type) {
	case int32:
		return float64(v)
	case uint32:
		return float64(v)
	case int64:
		return float64(v)
	case uint64:
		return float64(v)
	case float32:
		return float64(v)
	case float64:
		return v
	case uint8:
		return float64(v)
	case int8:
		return float64(v)
	case uint16:
		return float64(v)
	case int16:
		return float64(v)
	case bool:
		if v {
			return 1
		}
	}
	return 0
}

func u64(e *manta.Entity, name string) uint64 {
	if e == nil {
		return 0
	}
	switch v := e.Get(name).(type) {
	case uint64:
		return v
	case uint32:
		return uint64(v)
	case int32:
		return uint64(v)
	case int64:
		return uint64(v)
	}
	return 0
}

func str(e *manta.Entity, name string) string {
	if e == nil {
		return ""
	}
	s, _ := e.GetString(name)
	return s
}

// position returns the entity's world position.
func position(e *manta.Entity) (float64, float64) {
	cx := num(e, "CBodyComponent.m_cellX")
	cy := num(e, "CBodyComponent.m_cellY")
	vx := num(e, "CBodyComponent.m_vecX")
	vy := num(e, "CBodyComponent.m_vecY")
	return cx*128 + vx - 16384, cy*128 + vy - 16384
}

// entityName returns the unit name, e.g. npc_dota_hero_axe or item_blink.
func (x *extractor) entityName(e *manta.Entity) string {
	idx, ok := e.GetInt32("m_pEntity.m_nameStringTableIndex")
	if !ok || idx < 0 {
		return ""
	}
	s, _ := x.p.LookupStringByIndex("EntityNames", idx)
	return s
}

func (x *extractor) combatName(idx uint32) string {
	s, _ := x.p.LookupStringByIndex("CombatLogNames", int32(idx))
	return s
}

func r1(v float64) float64 { return math.Round(v*10) / 10 }

// ---------- entity tracking ----------

func (x *extractor) onEntity(e *manta.Entity, op manta.EntityOp) error {
	cls := e.GetClassName()
	idx := e.GetIndex()
	x.factsEntity(e, op, cls)

	if op.Flag(manta.EntityOpCreated) {
		switch {
		case cls == "CDOTAGamerulesProxy":
			x.rules = e
		case cls == "CDOTA_PlayerResource":
			x.resource = e
		case cls == "CDOTA_DataRadiant":
			x.setTeamData(2, e)
		case cls == "CDOTA_DataDire":
			x.setTeamData(3, e)
		case cls == "CDOTA_NPC_Observer_Ward" || cls == "CDOTA_NPC_Observer_Ward_TrueSight":
			x.addWard(e, cls)
		default:
			if t := buildingType(cls); t != "" {
				x.addBuilding(e, t)
			} else if k, ok := unitKind(cls); ok {
				x.units[idx] = k
			} else if x.isHeroSummon(e, cls) {
				x.units[idx] = KindSummon
			}
		}
	}
	// A killed ward's entity stays for a few seconds; it ends when it dies.
	if i, ok := x.wards[idx]; ok && x.tl.Wards[i].End == 0 && !op.Flag(manta.EntityOpCreated) &&
		num(e, "m_lifeState") != 0 {
		x.tl.Wards[i].End = r1(x.clock)
	}
	if op.Flag(manta.EntityOpDeleted) {
		if i, ok := x.wards[idx]; ok {
			if x.tl.Wards[i].End == 0 {
				x.tl.Wards[i].End = r1(x.clock)
			}
			delete(x.wards, idx)
		}
		if i, ok := x.buildings[idx]; ok {
			if x.tl.Buildings[i].Death == 0 && x.started {
				x.tl.Buildings[i].Death = r1(x.clock)
			}
			delete(x.buildings, idx)
		}
		delete(x.units, idx)
	}

	x.tick()
	return nil
}

func (x *extractor) setTeamData(team int, e *manta.Entity) {
	if x.teamData == nil {
		x.teamData = map[int]*manta.Entity{}
	}
	x.teamData[team] = e
}

func buildingType(cls string) string {
	switch cls {
	case "CDOTA_BaseNPC_Tower":
		return "tower"
	case "CDOTA_BaseNPC_Barracks":
		return "barracks"
	case "CDOTA_BaseNPC_Fort":
		return "fort"
	case "CDOTA_Unit_Fountain":
		return "fountain"
	case "CDOTA_BaseNPC_Watch_Tower":
		return "outpost"
	}
	return ""
}

func unitKind(cls string) (int, bool) {
	switch {
	case cls == "CDOTA_BaseNPC_Creep_Lane":
		return KindLane, true
	case cls == "CDOTA_BaseNPC_Creep_Siege":
		return KindSiege, true
	case cls == "CDOTA_BaseNPC_Creep_Neutral":
		return KindNeutral, true
	case cls == "CDOTA_Unit_Courier":
		return KindCourier, true
	case cls == "CDOTA_Unit_Roshan":
		return KindRoshan, true
	case cls == "CDOTA_Unit_Miniboss":
		return KindTormentr, true
	case cls == "CDOTA_Item_Rune":
		return KindRune, true
	case strings.HasPrefix(cls, "CDOTA_Unit_Hero_"):
		// Real heroes are filtered out when sampling; the rest are illusions and clones.
		return KindIllusion, true
	case cls == "CDOTA_BaseNPC_Creep", strings.HasPrefix(cls, "CDOTA_Unit_SpiritBear"),
		strings.HasPrefix(cls, "CDOTA_BaseNPC_Venomancer"), strings.HasPrefix(cls, "CDOTA_BaseNPC_ShadowShaman"),
		cls == "CDOTA_BaseNPC_Warlock_Golem", cls == "CDOTA_BaseNPC_Invoker_Forged_Spirit",
		cls == "CDOTA_Unit_Brewmaster_PrimalEarth", cls == "CDOTA_Unit_Brewmaster_PrimalFire",
		cls == "CDOTA_Unit_Brewmaster_PrimalStorm", cls == "CDOTA_Unit_Brewmaster_PrimalVoid",
		cls == "CDOTA_NPC_WitchDoctor_Ward", cls == "CDOTA_Unit_Broodmother_Spiderling",
		cls == "CDOTA_BaseNPC_Creep_Talking", cls == "CDOTA_Unit_VisageFamiliar",
		cls == "CDOTA_Unit_Elder_Titan_AncestralSpirit", cls == "CDOTA_Unit_Undying_Zombie",
		cls == "CDOTA_Unit_Undying_Tombstone", cls == "CDOTA_BaseNPC_Additive":
		return KindSummon, true
	}
	return 0, false
}

// isHeroSummon catches summons whose class is not listed in unitKind, such as the units of a hero
// newer than this code (Bex & Bogg's Cosmic Horrors and Tendril). A unit counts when a hero owns it
// and it has health. The bare CDOTA_BaseNPC class is left out: spell thinkers use it.
func (x *extractor) isHeroSummon(e *manta.Entity, cls string) bool {
	if !strings.HasPrefix(cls, "CDOTA_BaseNPC_") && !strings.HasPrefix(cls, "CDOTA_Unit_") {
		return false
	}
	if num(e, "m_iMaxHealth") <= 0 {
		return false
	}
	h := u64(e, "m_hOwnerEntity")
	if h == 0 || h == nullHandle {
		return false
	}
	o := x.p.FindEntityByHandle(h)
	return o != nil && strings.HasPrefix(o.GetClassName(), "CDOTA_Unit_Hero_")
}

func (x *extractor) addBuilding(e *manta.Entity, typ string) {
	px, py := position(e)
	x.buildings[e.GetIndex()] = len(x.tl.Buildings)
	x.tl.Buildings = append(x.tl.Buildings, Building{
		Name:  x.entityName(e),
		Type:  typ,
		Team:  int(num(e, "m_iTeamNum")),
		X:     int32(px),
		Y:     int32(py),
		MaxHP: int32(num(e, "m_iMaxHealth")),
	})
}

func (x *extractor) addWard(e *manta.Entity, cls string) {
	px, py := position(e)
	typ := "observer"
	if cls == "CDOTA_NPC_Observer_Ward_TrueSight" {
		typ = "sentry"
	}
	owner := x.wardOwner(e)
	x.wards[e.GetIndex()] = len(x.tl.Wards)
	x.tl.Wards = append(x.tl.Wards, Ward{
		Type: typ, Team: int(num(e, "m_iTeamNum")), Owner: owner,
		X: int32(px), Y: int32(py), Start: r1(x.clock),
	})
}

// wardOwner finds the slot of the player who placed a ward, or -1. Sentries are owned by the hero;
// observers by the player controller.
func (x *extractor) wardOwner(e *manta.Entity) int {
	h := u64(e, "m_hOwnerEntity")
	if h == 0 || h == nullHandle {
		return -1
	}
	o := x.p.FindEntityByHandle(h)
	if o == nil {
		return -1
	}
	if s, ok := x.slotByHero[x.entityName(o)]; ok {
		return s
	}
	if hh := u64(o, "m_hAssignedHero"); hh != 0 && hh != nullHandle {
		if hero := x.p.FindEntityByHandle(hh); hero != nil {
			if s, ok := x.slotByHero[x.entityName(hero)]; ok {
				return s
			}
		}
	}
	if o.Exists("m_nPlayerID") {
		if s, ok := x.slotByPID[int(num(o, "m_nPlayerID"))]; ok {
			return s
		}
	}
	return -1
}

// ---------- clock and sampling ----------

// updateClock computes the game clock from the game rules. Game time excludes paused ticks.
// Returns false before the pre-game has started.
func (x *extractor) updateClock() bool {
	if x.rules == nil {
		return false
	}
	paused := num(x.rules, "m_pGameRules.m_nTotalPausedTicks")
	// NetTick is the server tick; it matches combat log timestamps. The demo Tick does not.
	gameTime := (float64(x.p.NetTick) - paused) / ticksPerSecond
	start := num(x.rules, "m_pGameRules.m_flGameStartTime")
	pre := num(x.rules, "m_pGameRules.m_flPreGameStartTime")
	switch {
	case start > 0:
		x.clock = gameTime - start
	case pre > 0:
		x.clock = gameTime - pre - preGameSeconds
	default:
		return false
	}
	return true
}

func (x *extractor) tick() {
	if !x.updateClock() {
		return
	}
	if x.rules != nil {
		if paused, _ := x.rules.GetBool("m_pGameRules.m_bGamePaused"); paused {
			return
		}
		// Stop after the game ends (post-game state).
		if num(x.rules, "m_pGameRules.m_nGameState") >= 6 && x.started {
			return
		}
	}
	if !x.playersReady && !x.setupPlayers() {
		return
	}
	if !x.started {
		x.started = true
		x.tl.Start = math.Ceil(x.clock/heroInterval) * heroInterval
		x.nextHeroFrame = x.tl.Start
		x.nextUnitFrame = x.tl.Start
	}
	for x.clock >= x.nextHeroFrame {
		x.sampleHeroes()
		x.nextHeroFrame += heroInterval
	}
	for x.clock >= x.nextUnitFrame {
		x.sampleUnits()
		x.nextUnitFrame += unitInterval
	}
}

// setupPlayers reads the 10 players once their heroes are picked.
func (x *extractor) setupPlayers() bool {
	if x.resource == nil || x.teamData == nil {
		return false
	}
	type cand struct {
		res, team, teamSlot int
		steam               uint64
	}
	var cands []cand
	for i := 0; i < 24; i++ {
		pre := fmt.Sprintf("m_vecPlayerData.%04d.", i)
		if !x.resource.Exists(pre + "m_iPlayerTeam") {
			break
		}
		team := int(num(x.resource, pre+"m_iPlayerTeam"))
		if team != 2 && team != 3 {
			continue
		}
		tpre := fmt.Sprintf("m_vecPlayerTeamData.%04d.", i)
		h := u64(x.resource, tpre+"m_hSelectedHero")
		if h == 0 || h == nullHandle || x.p.FindEntityByHandle(h) == nil {
			return false // heroes not spawned yet
		}
		cands = append(cands, cand{res: i, team: team, teamSlot: int(num(x.resource, tpre+"m_iTeamSlot")),
			steam: u64(x.resource, pre+"m_iPlayerSteamID")})
	}
	if len(cands) == 0 {
		return false
	}
	sort.Slice(cands, func(a, b int) bool {
		if cands[a].team != cands[b].team {
			return cands[a].team < cands[b].team
		}
		return cands[a].teamSlot < cands[b].teamSlot
	})
	radiant := 0
	dire := 5
	for _, c := range cands {
		slot := radiant
		if c.team == 3 {
			slot = dire
			dire++
		} else {
			radiant++
		}
		pre := fmt.Sprintf("m_vecPlayerData.%04d.", c.res)
		tpre := fmt.Sprintf("m_vecPlayerTeamData.%04d.", c.res)
		hero := x.p.FindEntityByHandle(u64(x.resource, tpre+"m_hSelectedHero"))
		var account int64
		if c.steam > steamIDBase {
			account = int64(c.steam - steamIDBase)
		}
		pl := Player{
			Slot: slot, Team: c.team, AccountID: account,
			Name:     str(x.resource, pre+"m_iszPlayerName"),
			HeroID:   int(num(x.resource, tpre+"m_nSelectedHeroID")),
			HeroName: x.entityName(hero),
		}
		x.slotByHero[pl.HeroName] = slot
		x.slotByPID[int(num(hero, "m_iPlayerID"))] = slot
		x.tl.Players = append(x.tl.Players, pl)
		x.resIndex = append(x.resIndex, c.res)
		x.steamIDs = append(x.steamIDs, c.steam)
	}
	// cands is sorted Radiant first, so Players is already in slot order and resIndex/steamIDs line up.
	x.lastItems = make([][]string, len(x.tl.Players))
	x.lastAbilities = make([][]AbilitySlot, len(x.tl.Players))
	x.orders = make([]map[string]pendingOrder, len(x.tl.Players))
	x.vectors = make([]map[string]vectorPoint, len(x.tl.Players))
	for i := range x.orders {
		x.orders[i] = map[string]pendingOrder{}
		x.vectors[i] = map[string]vectorPoint{}
	}
	x.slotByEntity = map[int32]int{}
	x.facts.OrdersPerMinute = make([][]int, len(x.tl.Players))
	x.playersReady = true
	return true
}

// teamStats finds the DataRadiant/DataDire row for a steam id.
func (x *extractor) teamStats(team int, steam uint64) (*manta.Entity, string) {
	e := x.teamData[team]
	if e == nil {
		return nil, ""
	}
	for i := 0; i < 12; i++ {
		pre := fmt.Sprintf("m_vecDataTeam.%04d.", i)
		if !e.Exists(pre + "m_iPlayerSteamID") {
			break
		}
		if u64(e, pre+"m_iPlayerSteamID") == steam {
			return e, pre
		}
	}
	return nil, ""
}

func (x *extractor) sampleHeroes() {
	t := r1(x.nextHeroFrame)
	for i := range x.tl.Players {
		pl := &x.tl.Players[i]
		res := x.resIndex[i]
		tpre := fmt.Sprintf("m_vecPlayerTeamData.%04d.", res)
		hero := x.p.FindEntityByHandle(u64(x.resource, tpre+"m_hSelectedHero"))

		var px, py, hp, maxHP, mana, maxMana, level, alive float64
		if hero != nil {
			x.slotByEntity[hero.GetIndex()] = pl.Slot
			px, py = position(hero)
			hp = num(hero, "m_iHealth")
			maxHP = num(hero, "m_iMaxHealth")
			mana = num(hero, "m_flMana")
			maxMana = num(hero, "m_flMaxMana")
			level = num(hero, "m_iCurrentLevel")
			if num(hero, "m_lifeState") == 0 {
				alive = 1
			}
			if name := x.entityName(hero); name != "" && name != pl.HeroName {
				pl.HeroName = name
				x.slotByHero[name] = pl.Slot
			}
			x.sampleItems(i, hero, t)
			x.sampleAbilities(i, hero, t)
		} else if n := len(pl.X); n > 0 {
			px, py = float64(pl.X[n-1]), float64(pl.Y[n-1])
		}
		pl.X = append(pl.X, int32(px))
		pl.Y = append(pl.Y, int32(py))
		pl.HP = append(pl.HP, int32(hp))
		pl.MaxHP = append(pl.MaxHP, int32(maxHP))
		pl.Mana = append(pl.Mana, int32(mana))
		pl.MaxMana = append(pl.MaxMana, int32(maxMana))
		pl.Level = append(pl.Level, int32(level))
		pl.Alive = append(pl.Alive, int32(alive))
		pl.Kills = append(pl.Kills, int32(num(x.resource, tpre+"m_iKills")))
		pl.Deaths = append(pl.Deaths, int32(num(x.resource, tpre+"m_iDeaths")))
		pl.Assists = append(pl.Assists, int32(num(x.resource, tpre+"m_iAssists")))

		var nw, gold, xp, lh, dn float64
		if e, pre := x.teamStats(pl.Team, x.steamIDs[i]); e != nil {
			nw = num(e, pre+"m_iNetWorth")
			gold = num(e, pre+"m_iReliableGold") + num(e, pre+"m_iUnreliableGold")
			xp = num(e, pre+"m_iTotalEarnedXP")
			lh = num(e, pre+"m_iLastHitCount")
			dn = num(e, pre+"m_iDenyCount")
			if t >= 0 {
				x.sampleCounters(i, e, pre, t)
			}
		}
		pl.NetWorth = append(pl.NetWorth, int32(nw))
		pl.Gold = append(pl.Gold, int32(gold))
		pl.XP = append(pl.XP, int32(xp))
		pl.LastHits = append(pl.LastHits, int32(lh))
		pl.Denies = append(pl.Denies, int32(dn))
	}
	x.tl.Frames++
	x.tl.End = t
}

func (x *extractor) sampleItems(i int, hero *manta.Entity, t float64) {
	slots := make([]string, len(itemSlots))
	for j, s := range itemSlots {
		h := u64(hero, fmt.Sprintf("m_hItems.%04d", s))
		if h == 0 || h == nullHandle {
			continue
		}
		if it := x.p.FindEntityByHandle(h); it != nil {
			slots[j] = x.entityName(it)
		}
	}
	prev := x.lastItems[i]
	same := prev != nil
	if same {
		for j := range slots {
			if slots[j] != prev[j] {
				same = false
				break
			}
		}
	}
	if !same {
		x.lastItems[i] = slots
		x.tl.Players[i].Items = append(x.tl.Players[i].Items, ItemState{T: t, Slots: slots})
	}
}

// heroEntity returns the hero entity of the player in slot (slot == index in tl.Players).
func (x *extractor) heroEntity(slot int) *manta.Entity {
	if slot < 0 || slot >= len(x.resIndex) {
		return nil
	}
	h := u64(x.resource, fmt.Sprintf("m_vecPlayerTeamData.%04d.m_hSelectedHero", x.resIndex[slot]))
	if h == 0 || h == nullHandle {
		return nil
	}
	return x.p.FindEntityByHandle(h)
}

func (x *extractor) isRealHero(e *manta.Entity) bool {
	for i := range x.tl.Players {
		tpre := fmt.Sprintf("m_vecPlayerTeamData.%04d.", x.resIndex[i])
		h := u64(x.resource, tpre+"m_hSelectedHero")
		if h != 0 && h != nullHandle {
			if hero := x.p.FindEntityByHandle(h); hero != nil && hero.GetIndex() == e.GetIndex() {
				return true
			}
		}
	}
	return false
}

func (x *extractor) sampleUnits() {
	t := x.nextUnitFrame
	frame := make([]int32, 0, len(x.units)*x.tl.UnitStride)
	idxs := make([]int32, 0, len(x.units))
	for idx := range x.units {
		idxs = append(idxs, idx)
	}
	sort.Slice(idxs, func(a, b int) bool { return idxs[a] < idxs[b] })
	for _, idx := range idxs {
		kind := x.units[idx]
		e := x.p.FindEntity(idx)
		if e == nil {
			continue
		}
		extra := int32(0)
		if kind == KindRune {
			extra = int32(num(e, "m_iRuneType"))
		} else {
			if num(e, "m_lifeState") != 0 {
				continue
			}
			if kind == KindIllusion && x.isRealHero(e) {
				continue
			}
			if maxHP := num(e, "m_iMaxHealth"); maxHP > 0 {
				extra = int32(math.Round(100 * num(e, "m_iHealth") / maxHP))
			}
		}
		px, py := position(e)
		frame = append(frame, int32(px/8), int32(py/8), int32(num(e, "m_iTeamNum")), int32(kind), extra)
	}
	x.tl.UnitFrames = append(x.tl.UnitFrames, frame)

	for idx, bi := range x.buildings {
		e := x.p.FindEntity(idx)
		if e == nil {
			continue
		}
		b := &x.tl.Buildings[bi]
		hp := int(num(e, "m_iHealth"))
		if n := len(b.HP); n == 0 || b.HP[n-1][1] != hp {
			b.HP = append(b.HP, []int{int(math.Round(t * 10)), hp})
		}
		if num(e, "m_lifeState") != 0 && b.Death == 0 {
			b.Death = r1(t)
		}
	}
}

// ---------- combat log ----------

func (x *extractor) onCombatLog(m *dota.CMsgDOTACombatLogEntry) error {
	if !x.started || x.rules == nil {
		return nil
	}
	start := num(x.rules, "m_pGameRules.m_flGameStartTime")
	t := x.clock
	if start > 0 {
		// TimestampRaw is server time (NetTick / 30), which includes pauses; the clock does not.
		// (Timestamp already leaves pauses out, but not as m_flGameStartTime counts them, so it is
		// off by the pause length; don't use it.)
		raw := float64(m.GetTimestampRaw())
		if raw == 0 {
			raw = float64(m.GetTimestamp())
		}
		paused := num(x.rules, "m_pGameRules.m_nTotalPausedTicks") / ticksPerSecond
		t = raw - paused - start
	}
	t = r1(t)
	x.factsCombatLog(m, t)
	x.facts2CombatLog(m, t)

	switch m.GetType() {
	case dota.DOTA_COMBATLOG_TYPES_DOTA_COMBATLOG_DEATH:
		target := x.combatName(m.GetTargetName())
		attacker := x.combatName(m.GetAttackerName())
		switch {
		case m.GetIsTargetHero() && !m.GetIsTargetIllusion():
			victim, ok := x.slotByHero[target]
			if !ok {
				return nil
			}
			killer := -1
			if s, ok := x.slotByHero[attacker]; ok {
				killer = s
			}
			ev := Event{T: t, Type: "kill", Victim: victim, Killer: killer, Name: attacker,
				Team: int(m.GetAttackerTeam())}
			for _, a := range m.GetAssistPlayers() {
				if s, ok := x.slotByPID[int(a)]; ok {
					ev.Assists = append(ev.Assists, s)
				}
			}
			for _, pl := range x.tl.Players {
				if pl.Slot == victim && len(pl.X) > 0 {
					ev.X, ev.Y = pl.X[len(pl.X)-1], pl.Y[len(pl.Y)-1]
				}
			}
			x.tl.Events = append(x.tl.Events, ev)
			x.endBuffs(victim, t)
		case strings.Contains(target, "roshan"):
			x.tl.Events = append(x.tl.Events, Event{T: t, Type: "roshan", Victim: -1, Killer: x.slotOr(attacker),
				Team: int(m.GetAttackerTeam()), Name: attacker})
		case strings.Contains(target, "miniboss"):
			x.tl.Events = append(x.tl.Events, Event{T: t, Type: "tormentor", Victim: -1, Killer: x.slotOr(attacker),
				Team: int(m.GetAttackerTeam()), Name: attacker})
		case m.GetIsTargetBuilding() && (strings.Contains(target, "tower") || strings.Contains(target, "rax") ||
			strings.Contains(target, "fort")):
			x.tl.Events = append(x.tl.Events, Event{T: t, Type: "building", Victim: -1, Killer: x.slotOr(attacker),
				Team: int(m.GetAttackerTeam()), Name: target})
		}
	case dota.DOTA_COMBATLOG_TYPES_DOTA_COMBATLOG_FIRST_BLOOD:
		x.tl.Events = append(x.tl.Events, Event{T: t, Type: "firstblood", Victim: -1,
			Killer: x.slotOr(x.combatName(m.GetAttackerName()))})
	case dota.DOTA_COMBATLOG_TYPES_DOTA_COMBATLOG_BUYBACK:
		// Value is the player id (same numbering as the hero's m_iPlayerID).
		slot := -1
		if s, ok := x.slotByPID[int(m.GetValue())]; ok {
			slot = s
		}
		x.tl.Events = append(x.tl.Events, Event{T: t, Type: "buyback", Victim: -1, Killer: slot})
	case dota.DOTA_COMBATLOG_TYPES_DOTA_COMBATLOG_MULTIKILL:
		x.addStreak(m, t, "multikill")
	case dota.DOTA_COMBATLOG_TYPES_DOTA_COMBATLOG_KILLSTREAK:
		x.addStreak(m, t, "streak")
	case dota.DOTA_COMBATLOG_TYPES_DOTA_COMBATLOG_ABILITY, dota.DOTA_COMBATLOG_TYPES_DOTA_COMBATLOG_ITEM:
		x.addCast(m, t)
	case dota.DOTA_COMBATLOG_TYPES_DOTA_COMBATLOG_MODIFIER_ADD:
		x.onModifier(m, t, true)
	case dota.DOTA_COMBATLOG_TYPES_DOTA_COMBATLOG_MODIFIER_REMOVE:
		x.onModifier(m, t, false)
	}
	return nil
}

func (x *extractor) slotOr(name string) int {
	if s, ok := x.slotByHero[name]; ok {
		return s
	}
	return -1
}

func (x *extractor) finish() {
	for i := range x.tl.Wards {
		if x.tl.Wards[i].End == 0 {
			x.tl.Wards[i].End = x.tl.End
		}
	}
	sort.SliceStable(x.tl.Events, func(a, b int) bool { return x.tl.Events[a].T < x.tl.Events[b].T })
	x.endBuffs(-1, x.tl.End)
	for i := range x.tl.Buffs {
		if b := &x.tl.Buffs[i]; b.End > x.tl.End || b.End < b.Start {
			b.End = x.tl.End
		}
	}
	sort.SliceStable(x.tl.Casts, func(a, b int) bool { return x.tl.Casts[a].T < x.tl.Casts[b].T })
	sort.SliceStable(x.tl.Buffs, func(a, b int) bool { return x.tl.Buffs[a].Start < x.tl.Buffs[b].Start })
	sort.SliceStable(x.tl.Chat, func(a, b int) bool { return x.tl.Chat[a].T < x.tl.Chat[b].T })
}
