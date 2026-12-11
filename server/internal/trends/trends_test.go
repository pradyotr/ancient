package trends

import (
	"context"
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"
	"testing"

	"github.com/pradyotr/ancient/server/internal/cache"
	"github.com/pradyotr/ancient/server/internal/opendota"
	"github.com/pradyotr/ancient/server/internal/stratz"
)

func TestBuildHeroTrends(t *testing.T) {
	const w0, w1 = 1795651200, 1796256000 // two STRATZ weeks
	wins := []winRow{
		{Week: w1, HeroID: 1, MatchCount: 60, WinCount: 30},
		{Week: w0, HeroID: 1, MatchCount: 40, WinCount: 10},
		{Week: w1, HeroID: 2, MatchCount: 40, WinCount: 25},
	}
	day0 := int64(w0 / 86400)
	bans := []banRow{
		{Day: day0, HeroID: 1, MatchCount: 3},
		{Day: day0 + 6, HeroID: 2, MatchCount: 2},  // still week 0
		{Day: day0 + 7, HeroID: 1, MatchCount: 5},  // week 1
		{Day: day0 + 14, HeroID: 1, MatchCount: 9}, // after the last week: dropped
	}
	tr := buildHeroTrends("ALL", wins, bans)
	if len(tr.Weeks) != 2 || tr.Weeks[0] != w0 || tr.Weeks[1] != w1 {
		t.Fatalf("weeks = %v", tr.Weeks)
	}
	if tr.Games[1] != 10 || tr.Games[0] != 4 {
		t.Errorf("games = %v, want [4 10]", tr.Games)
	}
	if tr.Bans[0] != 5 || tr.Bans[1] != 5 {
		t.Errorf("bans = %v, want [5 5]", tr.Bans)
	}
	h := tr.Heroes[0]
	if h.HeroID != 1 || h.Matches[0] != 40 || h.Wins[1] != 30 || h.Bans[0] != 3 || h.Bans[1] != 5 {
		t.Errorf("hero 1 = %+v", h)
	}
	if b := tr.Heroes[1].Matches[0]; b != 0 {
		t.Errorf("hero 2 week 0 matches = %d, want 0", b)
	}
}

func TestBuildHeroDetail(t *testing.T) {
	c := &constants{
		items: map[int]itemConst{
			145: {Name: "bfury", ID: 145, Created: true, Qual: "epic"},
			44:  {Name: "tango", ID: 44, Qual: "consumable"},
			29:  {Name: "boots", ID: 29, Qual: "component"},
		},
		talentTier: map[string]int{"t10a": 10, "t10b": 10, "t15a": 15},
		abilityIDs: map[int]string{1: "t10a", 2: "t10b", 3: "t15a"},
		labels:     map[string]string{"t10a": "+{s:bonus_damage}% Damage", "t10b": "+10 Strength"},
	}
	d := &HeroDetail{Weeks: []int64{1, 2}}
	items := [][]itemRow{
		{{ItemID: 145, Time: 10, MatchCount: 30, WinCount: 15}, {ItemID: 145, Time: 20, MatchCount: 10, WinCount: 8},
			{ItemID: 145, Instance: 1, Time: 30, MatchCount: 5}, {ItemID: 44, MatchCount: 99}, {ItemID: 29, MatchCount: 90}},
		{{ItemID: 145, Time: 12, MatchCount: 50, WinCount: 20}},
	}
	talents := [][]talentRow{
		{{AbilityID: 1, MatchCount: 60, WinCount: 30}, {AbilityID: 2, MatchCount: 40, WinCount: 20}, {AbilityID: 3, MatchCount: 70}},
		{{AbilityID: 1, MatchCount: 80, WinCount: 30}, {AbilityID: 2, MatchCount: 20, WinCount: 20}},
	}
	buildHeroDetail(d, c, items, talents)
	if d.Sample[0] != 100 || d.Sample[1] != 100 {
		t.Errorf("sample = %v, want [100 100]", d.Sample)
	}
	if len(d.Items) != 1 || d.Items[0].ItemID != 145 || d.Items[0].Matches[0] != 40 || d.Items[0].Wins[0] != 23 {
		t.Fatalf("items = %+v", d.Items)
	}
	if m := d.Items[0].Minute; m < 12.2 || m > 12.3 { // (10*30 + 20*10 + 12*50) / 90
		t.Errorf("minute = %v", m)
	}
	// t15a has no games in the last week: removed by a patch, so left out.
	if len(d.Talents) != 2 || d.Talents[0].Tier != 10 || d.Talents[1].AbilityID != 2 {
		t.Fatalf("talents = %+v", d.Talents)
	}
	if d.Talents[0].Label != "Damage" {
		t.Errorf("label = %q, want Damage", d.Talents[0].Label)
	}
}

// TestLive calls STRATZ for real when STRATZ_TOKEN is set, and prints a summary.
func TestLive(t *testing.T) {
	token := os.Getenv("STRATZ_TOKEN")
	if token == "" {
		t.Skip("STRATZ_TOKEN not set")
	}
	dir := t.TempDir()
	sc, _ := cache.NewDisk(filepath.Join(dir, "s"))
	oc, _ := cache.NewDisk(filepath.Join(dir, "o"))
	s := &Service{SZ: stratz.New(sc, token), OD: opendota.New(oc, "")}
	ctx := context.Background()
	h, err := s.Heroes(ctx, "LEGEND_ANCIENT")
	if err != nil {
		t.Fatal(err)
	}
	fmt.Println("weeks", h.Weeks, "games", h.Games, "bans", h.Bans, "heroes", len(h.Heroes))
	d, err := s.Hero(ctx, 1, "LEGEND_ANCIENT")
	if err != nil {
		t.Fatal(err)
	}
	fmt.Println("detail weeks", d.Weeks, "sample", d.Sample)
	for _, r := range d.Ranks {
		fmt.Println(" rank", r.Bracket, "matches", r.Matches, "bans", r.Bans)
	}
	for _, it := range d.Items[:min(8, len(d.Items))] {
		fmt.Printf(" item %-20s %v wins %v minute %.1f\n", it.Name, it.Matches, it.Wins, it.Minute)
	}
	for _, tl := range d.Talents {
		fmt.Printf(" talent %2d %-45s %v\n", tl.Tier, tl.Label, tl.Matches)
	}
	b, _ := json.Marshal(d)
	fmt.Println("detail json bytes", len(b))
}
