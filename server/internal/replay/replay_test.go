package replay

import (
	"bytes"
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
	tl, err := Parse(raw, 1)
	if err != nil {
		t.Fatal(err)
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
}
