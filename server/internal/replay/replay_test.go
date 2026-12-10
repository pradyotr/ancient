package replay

import (
	"bytes"
	"encoding/json"
	"fmt"
	"io"
	"os"
	"testing"

	"github.com/klauspost/compress/zstd"
)

func TestDecompressDetectsFormat(t *testing.T) {
	demo := append([]byte("PBDEMS2\x00"), bytes.Repeat([]byte("x"), 100)...)

	var zbuf bytes.Buffer
	zw, _ := zstd.NewWriter(&zbuf)
	zw.Write(demo)
	zw.Close()

	for name, in := range map[string][]byte{"raw": demo, "zstd": zbuf.Bytes()} {
		r, err := Decompress(bytes.NewReader(in))
		if err != nil {
			t.Fatalf("%s: %v", name, err)
		}
		got, err := io.ReadAll(r)
		if err != nil {
			t.Fatalf("%s: %v", name, err)
		}
		if !bytes.Equal(got, demo) {
			t.Errorf("%s: output differs", name)
		}
	}

	if _, err := Decompress(bytes.NewReader([]byte("not a replay"))); err == nil {
		t.Error("expected an error for unknown data")
	}
}

// TestParseReplay runs the full extractor on a real replay when REPLAY_FILE is set.
// Replays are 50+ MB, so none is committed.
func TestParseReplay(t *testing.T) {
	path := os.Getenv("REPLAY_FILE")
	if path == "" {
		t.Skip("set REPLAY_FILE to a .dem or .dem.bz2 to run")
	}
	f, err := os.Open(path)
	if err != nil {
		t.Fatal(err)
	}
	defer f.Close()
	raw, err := Decompress(f)
	if err != nil {
		t.Fatal(err)
	}
	tl, err := Parse(raw, 1, nil)
	if err != nil {
		t.Fatal(err)
	}
	// TIMELINE_OUT writes the parsed timeline as JSON, e.g. to test the apps' decoders on real data.
	if out := os.Getenv("TIMELINE_OUT"); out != "" {
		b, _ := json.Marshal(tl)
		if err := os.WriteFile(out, b, 0o644); err != nil {
			t.Fatal(err)
		}
	}
	if len(tl.Players) != 10 {
		t.Errorf("got %d players, want 10", len(tl.Players))
	}
	if tl.Start > -80 || tl.Start < -100 {
		t.Errorf("timeline should start in pre-game (about -90), got %.1f", tl.Start)
	}
	for _, p := range tl.Players {
		if len(p.X) != tl.Frames || len(p.NetWorth) != tl.Frames {
			t.Errorf("slot %d: frame arrays have wrong length", p.Slot)
		}
		if p.HeroName == "" || p.HeroID == 0 {
			t.Errorf("slot %d: missing hero", p.Slot)
		}
	}
	if len(tl.UnitFrames) == 0 || len(tl.Buildings) < 30 {
		t.Errorf("units %d buildings %d", len(tl.UnitFrames), len(tl.Buildings))
	}
	kills := 0
	for _, e := range tl.Events {
		if e.Type == "kill" {
			kills++
		}
	}
	if kills == 0 {
		t.Error("no kills found")
	}
	if tl.Version != TimelineVersion {
		t.Errorf("version %d", tl.Version)
	}
	kinds := map[string]int{}
	for _, c := range tl.Casts {
		kinds[c.Kind]++
		if c.Caster < 0 || c.Caster > 9 || c.Name == "" {
			t.Fatalf("bad cast %+v", c)
		}
	}
	t.Logf("casts %d by kind %v, buffs %d", len(tl.Casts), kinds, len(tl.Buffs))
	if kinds["unit"] == 0 || kinds["point"] == 0 || kinds["none"] == 0 {
		t.Errorf("expected unit, point and no-target casts, got %v", kinds)
	}
	streaks := map[string]int{}
	for _, e := range tl.Events {
		if e.Type == "multikill" || e.Type == "streak" {
			streaks[fmt.Sprintf("%s%d", e.Type, e.Count)]++
			if e.Killer < 0 || e.Count < 2 {
				t.Errorf("bad streak event %+v", e)
			}
		}
	}
	channels := map[string]int{}
	for _, c := range tl.Chat {
		channels[c.Channel]++
	}
	t.Logf("streak events %v, chat %d by channel %v", streaks, len(tl.Chat), channels)
	for k, c := range tl.Chat {
		if k < 8 {
			t.Logf("chat %.0fs slot %d %s: %s", c.T, c.Slot, c.Channel, c.Text)
		}
	}
	for _, p := range tl.Players {
		if len(p.Abilities) == 0 {
			t.Errorf("slot %d (%s): no abilities", p.Slot, p.HeroName)
			continue
		}
		last := p.Abilities[len(p.Abilities)-1]
		desc := []string{}
		for _, a := range last.Slots {
			s := fmt.Sprintf("%s:%d", a.Name, a.Level)
			if a.Stolen {
				s += "(stolen)"
			}
			desc = append(desc, s)
		}
		t.Logf("slot %d %s: %d ability changes, last %v", p.Slot, p.HeroName, len(p.Abilities), desc)
	}
	for _, b := range tl.Buffs {
		if b.End < b.Start || b.Icon == "" {
			t.Errorf("bad buff %+v", b)
		}
	}
}

func TestLoadSpellRadii(t *testing.T) {
	abilities := []byte(`{
	  "alchemist_acid_spray": {"behavior": ["Point Target", "AOE"], "attrib": [{"key": "radius", "value": ["350", "400", "450", "500"]}, {"key": "abilitycastrange", "value": "900"}]},
	  "mirana_starfall": {"behavior": "No Target", "attrib": [{"key": "starfall_radius", "value": "675"}, {"key": "starfall_secondary_radius", "value": "675"}]},
	  "enigma_black_hole": {"attrib": [{"key": "vision_radius", "value": "800"}, {"key": "radius", "value": "420"}]},
	  "lion_impale": {"attrib": [{"key": "width", "value": "140"}]},
	  "bex_eldritch_grasp": {"behavior": ["Unit Target", "AOE"], "attrib": [{"key": "tentacle_range", "value": ["425", "475", "525", "575"]}]},
	  "bex_shriek": {"behavior": ["Point Target", "AOE"], "attrib": [{"key": "radial_blast_radius", "value": "550"}]}
	}`)
	items := []byte(`{
	  "crimson_guard": {"behavior": ["Instant Cast", "No Target"], "attrib": [{"key": "bonus_aoe_radius", "value": "1200"}, {"key": "aura_radius", "value": "1200"}]},
	  "black_king_bar": {"behavior": "No Target", "attrib": [{"key": "duration", "value": "9 / 8 / 7"}]}
	}`)
	r := LoadSpellRadii(abilities, items)
	for name, want := range map[string]int{"alchemist_acid_spray": 400, "mirana_starfall": 675, "enigma_black_hole": 420,
		"lion_impale": 0, "item_crimson_guard": 1200, "item_black_king_bar": 0, "bex_eldritch_grasp": 475, "bex_shriek": 0} {
		if got := r.at(name, 2); got != want {
			t.Errorf("%s: got %d, want %d", name, got, want)
		}
	}
	if got := r.at("alchemist_acid_spray", 9); got != 500 {
		t.Errorf("level clamp: got %d", got)
	}
}

func TestVectorEnd(t *testing.T) {
	// A real drag keeps its direction and is drawn at least vectorLength long.
	x2, y2 := vectorEnd(Cast{X: 0, Y: 0, X2: 100, Y2: 0}, -500, 0)
	if x2 != int32(vectorLength) || y2 != 0 {
		t.Errorf("drag: got %d,%d", x2, y2)
	}
	// A quick cast (no drag) points away from the caster.
	x2, y2 = vectorEnd(Cast{X: 0, Y: 0, X2: 1, Y2: 2}, 0, -300)
	if x2 != 0 || y2 != int32(vectorLength) {
		t.Errorf("quick cast: got %d,%d", x2, y2)
	}
}

func TestSelfBuff(t *testing.T) {
	const bex = "npc_dota_hero_bex"
	for _, c := range []struct {
		mod, attacker, target string
		want                  bool
	}{
		{"modifier_bex_howling_mass", bex, bex, true},
		{"modifier_bex_howling_mass_barrier", bex, bex, true},
		{"modifier_bex_howling_mass_damage", bex, "npc_dota_hero_axe", false}, // on an enemy
		{"modifier_bex_madness", bex, bex, false},
	} {
		info, key, ok := selfBuff(c.mod, c.attacker, c.target)
		if ok != c.want {
			t.Errorf("%s on %s: got %v", c.mod, c.target, ok)
		}
		if ok && (info.icon != "bex_howling_mass" || info.kind != BuffBarrier || key != "modifier_bex_howling_mass") {
			t.Errorf("%s: got %+v key %s", c.mod, info, key)
		}
	}
}
