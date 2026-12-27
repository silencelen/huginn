package console

import (
	"encoding/json"
	"fmt"
	"testing"

	"github.com/muesli/termenv"
)

// The console shows the buddy and has no words for what it does. So whatever that is, in one of its houses, under its oak or
// in its sleep by day, the screen is the same, and it can be petted; and a server may say what no client has a word for.
func TestWhateverItDoesItIsThere(t *testing.T) {
	colours(t, termenv.TrueColor)
	core := newBuddyCore(t)
	want := opens(t, core.sock, 100, 30).View()
	naps := map[string]any{"pose": "napping", "mood": "content", "sign": nil, "stroll": false, "wander": false, "settled": true, "keen": false}
	for _, busy := range []any{
		nil,
		map[string]any{"does": "shelters", "right": false, "inside": nil},
		map[string]any{"does": "watches", "right": false, "inside": "library"},
		map[string]any{"does": "reads", "right": false, "inside": "library"},
		map[string]any{"does": "paints", "right": false, "inside": "art-museum"},
		map[string]any{"does": "hums", "right": false, "inside": "music-hall"},
		map[string]any{"does": "naps", "right": false, "inside": "library"},
		map[string]any{"does": "looks", "right": true, "inside": "travel-museum"},
		map[string]any{"does": "dances", "inside": "tea-house"},
		map[string]any{"does": 7, "inside": []any{1}},
	} {
		core.set("busy", busy)
		core.is("mood", naps)
		m := opens(t, core.sock, 100, 30)
		if got := m.View(); got != want {
			t.Errorf("%v changes the screen:\n%s", busy, plain(got))
		}
		core.heard()
		types(m, "p")
		if got := core.heard(); len(got) != 1 || got[0] != "POST /pet" {
			t.Errorf("%v: petting it asks for %q", busy, got)
		}
	}
}

// One that naps has a clip more, in which it looks at a ball: nobody throws it one here, and it lies there as its sheet has it.
func TestOneThatNapsHasAClipMore(t *testing.T) {
	colours(t, termenv.TrueColor)
	core := newBuddyCore(t)
	want := opens(t, core.sock, 100, 30).View()
	var s map[string]any
	if err := json.Unmarshal([]byte(sheetBody(t, "stands")), &s); err != nil {
		t.Fatal(err)
	}
	s["clips"].(map[string]any)["peeks"] = []any{[]any{0, 260}, []any{1, 1100}, []any{0, 140}, []any{1, 900}, []any{0, 320}}
	b, err := json.Marshal(s)
	if err != nil {
		t.Fatal(err)
	}
	core.sheets["buddy"] = string(b)
	if got := opens(t, core.sock, 100, 30).View(); got != want {
		t.Errorf("the clip %s changes the screen:\n%s", fmt.Sprint(s["clips"].(map[string]any)["peeks"]), plain(got))
	}
}
