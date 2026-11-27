// Command timeline parses a replay file and writes the viewer timeline as gzipped JSON.
// Usage: timeline <replay.dem[.bz2]> <out.json.gz> [matchId]
package main

import (
	"compress/gzip"
	"encoding/json"
	"fmt"
	"log"
	"os"
	"strconv"
	"time"

	"github.com/pradyotr/ancient/server/internal/replay"
)

func main() {
	if len(os.Args) < 3 {
		log.Fatal("usage: timeline <replay.dem[.bz2]> <out.json.gz> [matchId]")
	}
	var matchID int64
	if len(os.Args) > 3 {
		matchID, _ = strconv.ParseInt(os.Args[3], 10, 64)
	}
	f, err := os.Open(os.Args[1])
	if err != nil {
		log.Fatal(err)
	}
	defer f.Close()
	raw, err := replay.Decompress(f)
	if err != nil {
		log.Fatal(err)
	}
	began := time.Now()
	tl, err := replay.Parse(raw, matchID, nil)
	if err != nil {
		log.Fatal(err)
	}
	parsed := time.Since(began)

	out, err := os.Create(os.Args[2])
	if err != nil {
		log.Fatal(err)
	}
	zw, _ := gzip.NewWriterLevel(out, gzip.BestCompression)
	if err := json.NewEncoder(zw).Encode(tl); err != nil {
		log.Fatal(err)
	}
	zw.Close()
	out.Close()
	st, _ := os.Stat(os.Args[2])

	fmt.Printf("parsed in %s; frames %d (%.1f..%.1f); unit frames %d; gz size %.2f MB\n",
		parsed.Round(time.Millisecond), tl.Frames, tl.Start, tl.End, len(tl.UnitFrames), float64(st.Size())/1e6)
	for _, p := range tl.Players {
		n := len(p.X) - 1
		fmt.Printf("slot %d team %d %-28s acct %-10d %-20q lvl %d k/d/a %d/%d/%d nw %d lh %d items %d\n",
			p.Slot, p.Team, p.HeroName, p.AccountID, p.Name, p.Level[n], p.Kills[n], p.Deaths[n], p.Assists[n],
			p.NetWorth[n], p.LastHits[n], len(p.Items))
	}
	fmt.Printf("buildings %d wards %d events %d\n", len(tl.Buildings), len(tl.Wards), len(tl.Events))
	for _, b := range tl.Buildings {
		fmt.Printf("  %-36s %-8s team %d (%d,%d) death %.1f\n", b.Name, b.Type, b.Team, b.X, b.Y, b.Death)
	}
	count := map[string]int{}
	for _, e := range tl.Events {
		count[e.Type]++
		if e.Type != "kill" || count[e.Type] <= 5 {
			fmt.Printf("  event %+v\n", e)
		}
	}
	fmt.Println(count)
}
