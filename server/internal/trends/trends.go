// Package trends builds rank-wide hero, item and talent trends from STRATZ: weekly pick, win and
// ban numbers for every hero per rank bracket, and per hero the items and talents players take with
// their win rates, week by week. It is the app's "meta" page, like Dota Plus trends.
package trends

import (
	"context"
	"encoding/json"
	"fmt"
	"regexp"
	"sort"
	"strconv"
	"strings"
	"time"

	"github.com/pradyotr/ancient/server/internal/opendota"
	"github.com/pradyotr/ancient/server/internal/stratz"
)

// Brackets the apps can ask for, STRATZ's basic bracket names. ALL is every ranked game.
var Brackets = []string{"HERALD_GUARDIAN", "CRUSADER_ARCHON", "LEGEND_ANCIENT", "DIVINE_IMMORTAL", "ALL"}

// fineBrackets maps a basic bracket to the ranks winWeek takes.
var fineBrackets = map[string][]string{
	"HERALD_GUARDIAN": {"HERALD", "GUARDIAN"},
	"CRUSADER_ARCHON": {"CRUSADER", "ARCHON"},
	"LEGEND_ANCIENT":  {"LEGEND", "ANCIENT"},
	"DIVINE_IMMORTAL": {"DIVINE", "IMMORTAL"},
}

const (
	// Weeks of hero history.
	Weeks = 8
	// Weeks of item and talent history (one STRATZ query per week each).
	DetailWeeks = 6

	overviewTTL = 6 * time.Hour
	detailTTL   = 12 * time.Hour
	constTTL    = 24 * time.Hour
)

func ValidBracket(b string) bool {
	for _, x := range Brackets {
		if x == b {
			return true
		}
	}
	return false
}

type Service struct {
	SZ *stratz.Client
	OD *opendota.Client
}

func (s *Service) Enabled() bool { return s != nil && s.SZ.Enabled() }

// ---------- hero overview ----------

// HeroTrends is every hero's weekly numbers in one bracket. All series are per week, oldest first.
type HeroTrends struct {
	Bracket string  `json:"bracket"`
	Weeks   []int64 `json:"weeks"` // unix time each week starts
	// Games is the number of ranked games each week (hero picks / 10).
	Games []int64 `json:"games"`
	// Bans is the number of bans STRATZ recorded each week over all heroes. It is a small sample of
	// the games, so the apps show a hero's share of all bans, not a ban rate.
	Bans    []int64      `json:"bans"`
	Heroes  []HeroSeries `json:"heroes"`
	Updated int64        `json:"updated"`
}

type HeroSeries struct {
	HeroID  int     `json:"heroId"`
	Matches []int64 `json:"matches"`
	Wins    []int64 `json:"wins"`
	Bans    []int64 `json:"bans"`
}

type winRow struct {
	Week       int64 `json:"week"`
	HeroID     int   `json:"heroId"`
	MatchCount int64 `json:"matchCount"`
	WinCount   int64 `json:"winCount"`
}

type banRow struct {
	Day        int64 `json:"day"` // days since 1970-01-01
	HeroID     int   `json:"heroId"`
	MatchCount int64 `json:"matchCount"`
}

func (s *Service) Heroes(ctx context.Context, bracket string) (*HeroTrends, error) {
	if !ValidBracket(bracket) {
		return nil, fmt.Errorf("unknown bracket %q", bracket)
	}
	winFilter, banFilter := "", ""
	if fine, ok := fineBrackets[bracket]; ok {
		winFilter = "bracketIds: [" + strings.Join(fine, ", ") + "], "
		banFilter = "bracketBasicIds: [" + bracket + "], "
	}
	// banDay requires a heroId but returns every hero when grouped by day.
	q := fmt.Sprintf(`{ heroStats {
  win: winWeek(%sgameModeIds: [ALL_PICK_RANKED], take: %d) { week heroId matchCount winCount }
  ban: banDay(heroId: 1, %stake: %d, groupByDay: true) { day heroId matchCount }
} }`, winFilter, Weeks, banFilter, Weeks*7+7)
	var r struct {
		HeroStats struct {
			Win []winRow `json:"win"`
			Ban []banRow `json:"ban"`
		} `json:"heroStats"`
	}
	if err := s.SZ.Query(ctx, q, overviewTTL, &r); err != nil {
		return nil, err
	}
	t := buildHeroTrends(bracket, r.HeroStats.Win, r.HeroStats.Ban)
	t.Updated = time.Now().Unix()
	return t, nil
}

// buildHeroTrends turns STRATZ rows into per-week series. Bans are counted per day and added to the
// week the day falls in; days after the last full week are left out.
func buildHeroTrends(bracket string, wins []winRow, bans []banRow) *HeroTrends {
	weekSet := map[int64]bool{}
	for _, w := range wins {
		weekSet[w.Week] = true
	}
	t := &HeroTrends{Bracket: bracket, Heroes: []HeroSeries{}}
	for w := range weekSet {
		t.Weeks = append(t.Weeks, w)
	}
	sort.Slice(t.Weeks, func(a, b int) bool { return t.Weeks[a] < t.Weeks[b] })
	n := len(t.Weeks)
	idx := map[int64]int{}
	for i, w := range t.Weeks {
		idx[w] = i
	}
	t.Games = make([]int64, n)
	t.Bans = make([]int64, n)
	heroes := map[int]*HeroSeries{}
	hero := func(id int) *HeroSeries {
		h := heroes[id]
		if h == nil {
			h = &HeroSeries{HeroID: id, Matches: make([]int64, n), Wins: make([]int64, n), Bans: make([]int64, n)}
			heroes[id] = h
		}
		return h
	}
	picks := make([]int64, n)
	for _, w := range wins {
		i := idx[w.Week]
		h := hero(w.HeroID)
		h.Matches[i] += w.MatchCount
		h.Wins[i] += w.WinCount
		picks[i] += w.MatchCount
	}
	for i := range picks {
		t.Games[i] = picks[i] / 10
	}
	if n > 0 {
		anchor := t.Weeks[0] / 86400
		for _, b := range bans {
			start := (b.Day - floorMod(b.Day-anchor, 7)) * 86400
			i, ok := idx[start]
			if !ok {
				continue
			}
			hero(b.HeroID).Bans[i] += b.MatchCount
			t.Bans[i] += b.MatchCount
		}
	}
	for _, h := range heroes {
		t.Heroes = append(t.Heroes, *h)
	}
	sort.Slice(t.Heroes, func(a, b int) bool { return t.Heroes[a].HeroID < t.Heroes[b].HeroID })
	return t
}

func floorMod(a, m int64) int64 {
	r := a % m
	if r < 0 {
		r += m
	}
	return r
}

// ---------- one hero ----------

// HeroDetail is one hero's trends: its numbers in every bracket, and the items and talents players
// of the chosen bracket take.
type HeroDetail struct {
	HeroID  int    `json:"heroId"`
	Bracket string `json:"bracket"`
	// Ranks has the hero's weekly numbers in every bracket, in Brackets order.
	Ranks []RankSeries `json:"ranks"`
	// Weeks of the item and talent series, oldest first.
	Weeks []int64 `json:"weeks"`
	// Sample is the estimated number of the hero's games in STRATZ's item and talent sample each
	// week (parsed games, fewer than in Ranks). Buy and pick rates are shares of it.
	Sample  []int64        `json:"sample"`
	Items   []ItemSeries   `json:"items"`
	Talents []TalentSeries `json:"talents"`
	Updated int64          `json:"updated"`
}

type RankSeries struct {
	Bracket   string  `json:"bracket"`
	Weeks     []int64 `json:"weeks"`
	Games     []int64 `json:"games"`
	Matches   []int64 `json:"matches"`
	Wins      []int64 `json:"wins"`
	Bans      []int64 `json:"bans"`
	TotalBans []int64 `json:"totalBans"`
}

type ItemSeries struct {
	ItemID  int     `json:"itemId"`
	Name    string  `json:"name"` // internal name without item_, e.g. bfury
	Matches []int64 `json:"matches"`
	Wins    []int64 `json:"wins"`
	// Minute is the average game minute of the first purchase, over all the weeks.
	Minute float64 `json:"minute"`
}

type TalentSeries struct {
	AbilityID int    `json:"abilityId"`
	Name      string `json:"name"`
	Label     string `json:"label"`
	// Tier is the hero level the talent is taken at (10, 15, 20, 25), 0 if unknown.
	Tier    int     `json:"tier"`
	Matches []int64 `json:"matches"`
	Wins    []int64 `json:"wins"`
}

type itemRow struct {
	ItemID     int   `json:"itemId"`
	Instance   int   `json:"instance"`
	Time       int64 `json:"time"`
	MatchCount int64 `json:"matchCount"`
	WinCount   int64 `json:"winCount"`
}

type talentRow struct {
	AbilityID  int   `json:"abilityId"`
	MatchCount int64 `json:"matchCount"`
	WinCount   int64 `json:"winCount"`
}

func (s *Service) Hero(ctx context.Context, heroID int, bracket string) (*HeroDetail, error) {
	if !ValidBracket(bracket) {
		return nil, fmt.Errorf("unknown bracket %q", bracket)
	}
	d := &HeroDetail{HeroID: heroID, Bracket: bracket, Updated: time.Now().Unix()}
	var weeks []int64
	for _, b := range Brackets {
		t, err := s.Heroes(ctx, b)
		if err != nil {
			return nil, err
		}
		rs := RankSeries{Bracket: b, Weeks: t.Weeks, Games: t.Games, TotalBans: t.Bans}
		for _, h := range t.Heroes {
			if h.HeroID == heroID {
				rs.Matches, rs.Wins, rs.Bans = h.Matches, h.Wins, h.Bans
			}
		}
		if rs.Matches == nil {
			n := len(t.Weeks)
			rs.Matches, rs.Wins, rs.Bans = make([]int64, n), make([]int64, n), make([]int64, n)
		}
		d.Ranks = append(d.Ranks, rs)
		if b == bracket {
			weeks = t.Weeks
		}
	}
	if len(weeks) > DetailWeeks {
		weeks = weeks[len(weeks)-DetailWeeks:]
	}
	d.Weeks = weeks

	filter := ""
	if bracket != "ALL" {
		filter = "bracketBasicIds: [" + bracket + "], "
	}
	var q strings.Builder
	q.WriteString("{ heroStats {\n")
	for i, w := range weeks {
		fmt.Fprintf(&q, "  i%d: itemFullPurchase(heroId: %d, %sweek: %d) { itemId instance time matchCount winCount }\n", i, heroID, filter, w)
		fmt.Fprintf(&q, "  t%d: talent(heroId: %d, %sweek: %d) { abilityId matchCount winCount }\n", i, heroID, filter, w)
	}
	q.WriteString("} }")
	var r struct {
		HeroStats map[string]json.RawMessage `json:"heroStats"`
	}
	if len(weeks) > 0 {
		if err := s.SZ.Query(ctx, q.String(), detailTTL, &r); err != nil {
			return nil, err
		}
	}
	items := make([][]itemRow, len(weeks))
	talents := make([][]talentRow, len(weeks))
	for i := range weeks {
		_ = json.Unmarshal(r.HeroStats["i"+strconv.Itoa(i)], &items[i])
		_ = json.Unmarshal(r.HeroStats["t"+strconv.Itoa(i)], &talents[i])
	}
	c := s.constants(ctx)
	buildHeroDetail(d, c, items, talents)
	return d, nil
}

// constants is the OpenDota data used to name and filter items and talents. Missing parts are
// empty: items are then not filtered and talents have no tier.
type constants struct {
	items      map[int]itemConst // by id
	talentTier map[string]int    // talent name -> hero level, for this hero
	abilityIDs map[int]string
	labels     map[string]string // ability name -> display name
}

type itemConst struct {
	Name    string
	Qual    string `json:"qual"`
	Cost    int    `json:"cost"`
	Created bool   `json:"created"`
	ID      int    `json:"id"`
}

func (s *Service) constants(ctx context.Context) *constants {
	c := &constants{items: map[int]itemConst{}, talentTier: map[string]int{}, abilityIDs: map[int]string{}, labels: map[string]string{}}
	if s.OD == nil {
		return c
	}
	get := func(name string, v any) {
		if b, err := s.OD.Get(ctx, "/constants/"+name, nil, constTTL); err == nil {
			_ = json.Unmarshal(b, v)
		}
	}
	var items map[string]itemConst
	get("items", &items)
	for name, it := range items {
		it.Name = name
		c.items[it.ID] = it
	}
	var ids map[string]string
	get("ability_ids", &ids)
	for k, v := range ids {
		if id, err := strconv.Atoi(k); err == nil {
			c.abilityIDs[id] = v
		}
	}
	var abilities map[string]struct {
		Dname string `json:"dname"`
	}
	get("abilities", &abilities)
	for k, v := range abilities {
		if v.Dname != "" {
			c.labels[k] = v.Dname
		}
	}
	var heroAbilities map[string]struct {
		Talents []struct {
			Name  string `json:"name"`
			Level int    `json:"level"`
		} `json:"talents"`
	}
	get("hero_abilities", &heroAbilities)
	for _, h := range heroAbilities {
		for _, t := range h.Talents {
			c.talentTier[t.Name] = 5 + 5*t.Level // level 1 is the hero's level 10 talent
		}
	}
	return c
}

// isBuildItem reports whether an item is worth listing: a finished item, not a consumable or
// component. Without item constants every item is listed.
func (c *constants) isBuildItem(id int) bool {
	if len(c.items) == 0 {
		return true
	}
	it, ok := c.items[id]
	if !ok {
		return false
	}
	return it.Created && it.Qual != "consumable" && !strings.HasPrefix(it.Name, "recipe_")
}

const maxItems = 40

func buildHeroDetail(d *HeroDetail, c *constants, items [][]itemRow, talents [][]talentRow) {
	n := len(d.Weeks)
	d.Sample = make([]int64, n)
	d.Items = []ItemSeries{}
	d.Talents = []TalentSeries{}

	// ----- talents -----
	tal := map[int]*TalentSeries{}
	for i, rows := range talents {
		tierSum := map[int]int64{}
		for _, r := range rows {
			t := tal[r.AbilityID]
			if t == nil {
				name := c.abilityIDs[r.AbilityID]
				t = &TalentSeries{AbilityID: r.AbilityID, Name: name, Label: talentLabel(name, c.labels[name]),
					Tier: c.talentTier[name], Matches: make([]int64, n), Wins: make([]int64, n)}
				tal[r.AbilityID] = t
			}
			t.Matches[i] += r.MatchCount
			t.Wins[i] += r.WinCount
			if t.Tier > 0 {
				tierSum[t.Tier] += r.MatchCount
			}
		}
		// Every game that reached level 10 took one level 10 talent: the largest tier is the
		// closest count of games in the sample.
		for _, v := range tierSum {
			if v > d.Sample[i] {
				d.Sample[i] = v
			}
		}
	}
	for _, t := range tal {
		// Talents nobody took in the latest week were removed by a patch.
		if n > 0 && t.Matches[n-1] == 0 {
			continue
		}
		d.Talents = append(d.Talents, *t)
	}
	sort.Slice(d.Talents, func(a, b int) bool {
		ta, tb := d.Talents[a], d.Talents[b]
		if ta.Tier != tb.Tier {
			return ta.Tier < tb.Tier
		}
		return ta.AbilityID < tb.AbilityID
	})

	// ----- items: first purchase only (instance 0), summed over purchase minutes -----
	its := map[int]*ItemSeries{}
	minuteSum := map[int]float64{}
	for i, rows := range items {
		for _, r := range rows {
			if r.Instance != 0 || !c.isBuildItem(r.ItemID) {
				continue
			}
			it := its[r.ItemID]
			if it == nil {
				it = &ItemSeries{ItemID: r.ItemID, Name: c.items[r.ItemID].Name, Matches: make([]int64, n), Wins: make([]int64, n)}
				its[r.ItemID] = it
			}
			it.Matches[i] += r.MatchCount
			it.Wins[i] += r.WinCount
			minuteSum[r.ItemID] += float64(r.Time * r.MatchCount)
		}
		for _, it := range its {
			if it.Matches[i] > d.Sample[i] {
				d.Sample[i] = it.Matches[i]
			}
		}
	}
	var sampleTotal int64
	for _, v := range d.Sample {
		sampleTotal += v
	}
	for id, it := range its {
		total := sum(it.Matches)
		// Leave out items bought in under 2% of games.
		if total == 0 || total*50 < sampleTotal {
			continue
		}
		it.Minute = minuteSum[id] / float64(total)
		d.Items = append(d.Items, *it)
	}
	sort.Slice(d.Items, func(a, b int) bool { return sum(d.Items[a].Matches) > sum(d.Items[b].Matches) })
	if len(d.Items) > maxItems {
		d.Items = d.Items[:maxItems]
	}
}

// placeholder matches OpenDota's unfilled talent values, such as "+{s:bonus_damage}%".
var placeholder = regexp.MustCompile(`[+-]?\{s:[^}]*\}[%s]?\s*`)

func talentLabel(name, dname string) string {
	dname = strings.TrimSpace(placeholder.ReplaceAllString(dname, ""))
	switch {
	case dname != "":
		return dname
	case name == "special_bonus_attributes":
		return "Attribute bonus"
	case name != "":
		return name
	}
	return "Unknown talent"
}

func sum(v []int64) int64 {
	var s int64
	for _, x := range v {
		s += x
	}
	return s
}
