package analysis

import (
	"math"
	"sort"
)

// Lanes and positions are estimated from where heroes spend the laning phase and from net worth.

// Fountain positions, world units.
const (
	radiantFountainX, radiantFountainY = -7000.0, -6500.0
	direFountainX, direFountainY       = 7000.0, 6400.0
	baseRadius                         = 3200.0
)

// zone classifies a map position: base, top, mid, bot or jungle.
// Radiant is bottom-left, Dire top-right. The top lane runs up the left edge and along the top
// edge, the bottom lane along the bottom and right edges, and mid along the diagonal.
func zone(x, y float64) string {
	if dist(x, y, radiantFountainX, radiantFountainY) < baseRadius || dist(x, y, direFountainX, direFountainY) < baseRadius {
		return "base"
	}
	switch {
	case x < -4800 || y > 4600:
		return "top"
	case y < -4600 || x > 4600:
		return "bot"
	case math.Abs(x-y) < 1500:
		return "mid"
	}
	return "jungle"
}

// assignLanes returns each player's lane in the laning phase (1:00 to 10:00): top, mid, bot,
// jungle or roam.
func (g *game) assignLanes() []string {
	out := make([]string, len(g.tl.Players))
	from, to := g.frame(60), g.frame(600)
	for i, p := range g.tl.Players {
		counts := map[string]int{}
		total := 0
		for f := from; f <= to && f < len(p.X); f++ {
			if p.Alive[f] == 0 {
				continue
			}
			z := zone(float64(p.X[f]), float64(p.Y[f]))
			if z == "base" {
				continue
			}
			counts[z]++
			total++
		}
		if total == 0 {
			out[i] = "roam"
			continue
		}
		best, bestN := "", 0
		for _, z := range []string{"top", "mid", "bot"} {
			if counts[z] > bestN {
				best, bestN = z, counts[z]
			}
		}
		switch {
		case float64(bestN) >= 0.4*float64(total):
			out[i] = best
		case counts["jungle"] > bestN:
			out[i] = "jungle"
		default:
			out[i] = "roam"
		}
	}
	return out
}

// laneRole turns a lane into safe/mid/off for a team. Radiant's safe lane is bottom, Dire's is top.
func laneRole(lane string, team int) string {
	switch lane {
	case "mid", "jungle", "roam":
		return lane
	case "bot":
		if team == 2 {
			return "safe"
		}
		return "off"
	case "top":
		if team == 3 {
			return "safe"
		}
		return "off"
	}
	return lane
}

// assignPositions estimates positions 1-5. In each team the three richest heroes (at 20:00 or the
// end) are cores and the other two supports. Cores get 1 (safe lane), 2 (mid) or 3 (off lane) by
// lane, falling back to net worth order; supports get 4 and 5 by net worth.
func (g *game) assignPositions(lanes []string) []int {
	out := make([]int, len(g.tl.Players))
	at := g.frame(math.Min(1200, g.tl.End))
	for _, team := range []int{2, 3} {
		var idx []int
		for i, p := range g.tl.Players {
			if p.Team == team {
				idx = append(idx, i)
			}
		}
		sort.SliceStable(idx, func(a, b int) bool {
			return g.tl.Players[idx[a]].NetWorth[at] > g.tl.Players[idx[b]].NetWorth[at]
		})
		cores, supports := idx, []int(nil)
		if len(idx) > 3 {
			cores, supports = idx[:3], idx[3:]
		}
		taken := map[int]bool{}
		wanted := map[string]int{"safe": 1, "mid": 2, "off": 3}
		for _, i := range cores {
			if pos, ok := wanted[laneRole(lanes[i], team)]; ok && !taken[pos] {
				out[i] = pos
				taken[pos] = true
			}
		}
		for _, i := range cores {
			if out[i] != 0 {
				continue
			}
			for pos := 1; pos <= 3; pos++ {
				if !taken[pos] {
					out[i] = pos
					taken[pos] = true
					break
				}
			}
		}
		for k, i := range supports {
			out[i] = 4 + k
		}
	}
	return out
}

func isCore(position int) bool { return position >= 1 && position <= 3 }

// laneOpponents returns the enemies that laned with player i, and i's lane partners (including i).
func (g *game) laneGroups(i int, lanes []string) (allies, enemies []int) {
	lane := lanes[i]
	if lane != "top" && lane != "mid" && lane != "bot" {
		return nil, nil
	}
	for j, p := range g.tl.Players {
		if lanes[j] != lane {
			continue
		}
		if p.Team == g.tl.Players[i].Team {
			allies = append(allies, j)
		} else {
			enemies = append(enemies, j)
		}
	}
	return allies, enemies
}
