package voicelines

import "testing"

const sample = `<h2><span class="mw-headline" id="Loadout">Loadout</span><span class="mw-editsection">[]</span></h2>
<ul><li><span><audio hidden="" class="ext-audiobutton"><source src="https://static.example/Vo_axe_spawn_01.mp3/revision/latest?cb=1&amp;x=2" type="audio/mpeg" /><a href="x">Link</a></audio><a class="ext-audiobutton" data-state="play" title="Play/Pause">▶️</a></span> Axe!</li>
<li><span><audio hidden=""><source src="https://static.example/b.mp3" type="audio/mpeg" /></audio><a class="ext-audiobutton" data-state="play">▶️</a></span> There is <b>no</b> team in Axe!</li>
<li>A line without audio</li></ul>
<h2><span class="mw-headline" id="Killing_an_enemy">Killing an enemy</span></h2>
<ul><li><span><audio><source src="https://static.example/c.mp3" /></audio></span> Cut &amp; run!</li></ul>
<h2><span class="mw-headline" id="Empty">Empty</span></h2><p>nothing</p>`

func TestParseHTML(t *testing.T) {
	got := ParseHTML(sample)
	if len(got) != 2 {
		t.Fatalf("got %d sections, want 2: %+v", len(got), got)
	}
	if got[0].Title != "Loadout" || len(got[0].Lines) != 2 {
		t.Fatalf("first section wrong: %+v", got[0])
	}
	if l := got[0].Lines[0]; l.Text != "Axe!" || l.URL != "https://static.example/Vo_axe_spawn_01.mp3/revision/latest?cb=1&x=2" {
		t.Errorf("first line wrong: %+v", l)
	}
	if l := got[0].Lines[1]; l.Text != "There is no team in Axe!" {
		t.Errorf("tags not stripped: %q", l.Text)
	}
	if got[1].Title != "Killing an enemy" || got[1].Lines[0].Text != "Cut & run!" {
		t.Errorf("second section wrong: %+v", got[1])
	}
}
