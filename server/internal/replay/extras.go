package replay

import (
	"fmt"
	"strings"

	"github.com/dotabuff/manta"
	"github.com/dotabuff/manta/dota"
)

// Version 3: hero abilities over time, chat, and multi-kill / kill-streak events.

// maxAbilitySlots is the size of m_vecAbilities on heroes.
const maxAbilitySlots = 35

// sampleAbilities records the hero's visible abilities and their levels when they change.
// Rubick's stolen spells, Morphling's morphed abilities and Doom's devoured creep spells are
// regular abilities on the hero while they are usable, so they are picked up here too.
func (x *extractor) sampleAbilities(i int, hero *manta.Entity, t float64) {
	var slots []AbilitySlot
	for s := 0; s < maxAbilitySlots; s++ {
		h := u64(hero, fmt.Sprintf("m_vecAbilities.%04d", s))
		if h == 0 || h == nullHandle {
			continue
		}
		a := x.p.FindEntityByHandle(h)
		if a == nil {
			continue
		}
		name := x.entityName(a)
		if !showAbility(name) || num(a, "m_bHidden") != 0 {
			continue
		}
		slots = append(slots, AbilitySlot{
			Name:   name,
			Level:  int(num(a, "m_iLevel")),
			Stolen: num(a, "m_bStolen") != 0,
		})
	}
	if len(x.tl.Players[i].Abilities) > 0 && sameAbilities(x.lastAbilities[i], slots) {
		return
	}
	x.lastAbilities[i] = slots
	x.tl.Players[i].Abilities = append(x.tl.Players[i].Abilities, AbilityState{T: t, Slots: slots})
}

// showAbility drops talents, placeholders and generic abilities every hero has.
func showAbility(name string) bool {
	if name == "" || strings.Contains(name, "_empty") {
		return false
	}
	for _, p := range []string{"special_bonus_", "generic_hidden", "ability_", "plus_", "dota_", "seasonal_",
		"twin_gate_", "lamp_", "high_five", "abyssal_underlord_portal_warp"} {
		if strings.HasPrefix(name, p) {
			return false
		}
	}
	return true
}

func sameAbilities(a, b []AbilitySlot) bool {
	if len(a) != len(b) {
		return false
	}
	for k := range a {
		if a[k] != b[k] {
			return false
		}
	}
	return true
}

// ---------- chat ----------

// chatChannel maps CDOTAUserMsg_ChatMessage channel types to "all" or "team"; others are skipped.
func chatChannel(ch uint32) string {
	switch dota.DOTAChatChannelTypeT(ch) {
	case dota.DOTAChatChannelTypeT_DOTAChannelType_GameAll:
		return "all"
	case dota.DOTAChatChannelTypeT_DOTAChannelType_GameAllies, dota.DOTAChatChannelTypeT_DOTAChannelType_Team:
		return "team"
	}
	return ""
}

func (x *extractor) onChatMessage(m *dota.CDOTAUserMsg_ChatMessage) error {
	ch := chatChannel(m.GetChannelType())
	slot, ok := x.slotByPID[int(m.GetSourcePlayerId())]
	if ch == "" || !ok {
		return nil
	}
	x.addChat(slot, ch, m.GetMessageText())
	return nil
}

// onSayText2 handles the older chat message, which names the player instead of giving an id.
func (x *extractor) onSayText2(m *dota.CUserMessageSayText2) error {
	ch := ""
	switch m.GetMessagename() {
	case "DOTA_Chat_All":
		ch = "all"
	case "DOTA_Chat_Team", "DOTA_Chat_Allies":
		ch = "team"
	default:
		return nil
	}
	for _, pl := range x.tl.Players {
		if pl.Name == m.GetParam1() {
			x.addChat(pl.Slot, ch, m.GetParam2())
			return nil
		}
	}
	return nil
}

func (x *extractor) addChat(slot int, channel, text string) {
	text = strings.TrimSpace(text)
	if text == "" || !x.playersReady || !x.updateClock() {
		return
	}
	t := r1(x.clock)
	// The same line can arrive as both message types.
	for k := len(x.tl.Chat) - 1; k >= 0 && t-x.tl.Chat[k].T < 2; k-- {
		if c := x.tl.Chat[k]; c.Slot == slot && c.Text == text {
			return
		}
	}
	x.tl.Chat = append(x.tl.Chat, ChatMessage{T: t, Slot: slot, Channel: channel, Text: text})
}

// ---------- multi-kills and kill streaks ----------

// addStreak records a multi-kill (count 2 = double kill ... 5 = rampage) or a kill streak
// (count 3 = killing spree ... 10 = beyond godlike) from the combat log.
func (x *extractor) addStreak(m *dota.CMsgDOTACombatLogEntry, t float64, typ string) {
	slot, ok := x.slotByHero[x.combatName(m.GetAttackerName())]
	count := int(m.GetValue())
	if !ok || count < 2 {
		return
	}
	ev := Event{T: t, Type: typ, Victim: -1, Killer: slot, Count: count, Team: x.tl.Players[slot].Team}
	if pl := x.tl.Players[slot]; len(pl.X) > 0 {
		ev.X, ev.Y = pl.X[len(pl.X)-1], pl.Y[len(pl.Y)-1]
	}
	x.tl.Events = append(x.tl.Events, ev)
}
