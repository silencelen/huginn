package console

import (
	"encoding/json"
	"reflect"
	"slices"
	"strings"
	"testing"
	"time"

	tea "github.com/charmbracelet/bubbletea"
	"github.com/muesli/termenv"
)

// It says that somebody looks in only while the buddy can be seen, and a
// picture is fetched only when there is a place for it on the screen.
func TestOnlyWhatCanBeSeenIsAskedFor(t *testing.T) {
	colours(t, termenv.TrueColor)
	core := newBuddyCore(t)
	core.many = 30
	m := opens(t, core.sock, 100, 30)
	asks := func(when string, want ...string) {
		t.Helper()
		if got := core.heard(); !reflect.DeepEqual(got, append([]string(nil), want...)) {
			t.Errorf("%s it asks for %q, want %q", when, got, want)
		}
	}
	load := func() { goes(m, m.fetch()) }
	const seen, unseen, stands, looks = "GET ?client=terminal", "GET ", "GET /sheet?of=buddy", "GET /sheet?of=peek"

	asks("on the home screen, with room for all of it,", stands, seen)
	types(m, "1")
	asks("beside a long list of sessions, where it looks over an edge,", looks)
	load()
	asks("with the next load there", seen)
	types(m, "esc", "1", "esc")
	asks("back and forth", []string(nil)...)
	types(m, "2")
	load()
	asks("on the screen of the chats", unseen)

	// Another pose, while it is out of sight: its picture waits until it is wanted.
	core.sheets = map[string]string{"buddy": "asks", "peek": "looks"}
	core.looks("asks", "looks")
	load()
	asks("with a new pose there", unseen)
	types(m, "1", "esc")
	asks("back on the home screen", stands)
	if got := m.buddy.shown.stands.key; got != "asks" {
		t.Errorf("the picture is the one of %q", got)
	}
	types(m, ":")
	load()
	asks("under the palette", unseen)
	types(m, "esc")

	m.Update(tea.WindowSizeMsg{Width: 60, Height: 18})
	load()
	asks("in a window without room for it", unseen)
	core.sheets["buddy"] = "stands"
	core.looks("stands", "looks")
	load()
	asks("with a new pose there", unseen)
	_, cmd := m.Update(tea.WindowSizeMsg{Width: 110, Height: 34})
	goes(m, cmd)
	asks("in a larger one", []string(nil)...) // it has had that picture before
	if _, ok := m.buddyPlace(); !ok {
		t.Error("it is not there")
	}
}

// Its two pictures are the same but for its feet. So where there is room for one of them only, the other one is not asked for.
func TestOnePictureTellsHowLargeTheOtherIs(t *testing.T) {
	colours(t, termenv.TrueColor)
	const seen, unseen, stands, looks = "GET ?client=terminal", "GET ", "GET /sheet?of=buddy", "GET /sheet?of=peek"
	for _, c := range []struct {
		h    int
		many int
		want []string // beside so many sessions in so high a window
	}{
		{24, 12, []string{looks}}, {23, 12, []string{looks}}, {22, 12, []string{looks}}, {24, 3, []string{stands}},
	} {
		core := newBuddyCore(t)
		core.many = c.many
		m := opens(t, core.sock, 80, c.h)
		if got := core.heard(); !reflect.DeepEqual(got, []string{unseen}) {
			t.Errorf("80x%d, on the home screen without room for it: %q", c.h, got)
		}
		types(m, "1")
		if got := core.heard(); !reflect.DeepEqual(got, c.want) {
			t.Errorf("80x%d, beside %d sessions: %q, want %q", c.h, c.many, got, c.want)
		}
		if _, there := m.buddyPlace(); !there {
			t.Errorf("80x%d, beside %d sessions: it is not there", c.h, c.many)
		}
		goes(m, m.fetch())
		if got := core.heard(); !reflect.DeepEqual(got, []string{seen}) {
			t.Errorf("80x%d, beside %d sessions, with the next load: %q", c.h, c.many, got)
		}
	}
}

// Wherever its other picture has room it looks over an edge, also when that is not here yet and only the standing one is known.
func TestItLooksOverAnEdgeWhereverThatHasRoom(t *testing.T) {
	colours(t, termenv.TrueColor)
	var known pair
	for i, of := range []**pictures{&known.stands, &known.looks} {
		var s sheet
		json.Unmarshal([]byte(sheetBody(t, []string{"stands", "looks"}[i])), &s)
		*of = newPictures(s, termenv.TrueColor)
	}
	there := map[bool]int{}
	for h := 18; h < 34; h++ {
		for long := range 7 { // so many lines of the session's reach to the right
			core := newBuddyCore(t)
			row := map[string]any{"name": "work", "state": "idle", "activityAt": time.Now().Unix(), "preview": slices.Repeat([]string{strings.Repeat("words ", 11)}, long)}
			core.list = slices.Repeat([]any{row}, 12)
			look := func(p pair) bool {
				m := opens(t, core.sock, 80, h)
				m.buddy.shown, m.buddy.tried = p, wanted{}
				types(m, "1")
				_, ok := m.buddyPlace()
				return ok
			}
			want := look(known)
			there[want]++
			if got := look(pair{stands: known.stands}); got != want {
				t.Errorf("80x%d, with %d long lines: it is there: %v, want %v", h, long, got, want)
			}
		}
	}
	if there[true] < 10 || there[false] < 10 {
		t.Errorf("there or not: %v, which says little", there)
	}
}

// The sign that is there during a journey, and an egg, never look over an edge. They stand wherever they have room, in the
// window they are seen in first as in one that was larger before.
func TestWhatOnlyStandsIsThereWhereverItHasRoom(t *testing.T) {
	colours(t, termenv.TrueColor)
	for _, what := range []string{"sign", "egg"} {
		there := map[bool]int{}
		for h := 12; h < 36; h++ {
			for _, keys := range [][]string{nil, {"1"}} {
				core := newBuddyCore(t)
				if core.sheets = map[string]string{"buddy": "sign", "egg": "egg"}; what == "egg" {
					core.view["hatched"], core.view["canHatch"], core.view["buddy"] = false, true, nil
					core.set("sheets", map[string]any{"buddy": nil, "peek": nil, "egg": "egg"})
				} else {
					core.is("mood", map[string]any{"pose": "away"})
					core.looks("sign", nil)
				}
				large := opens(t, core.sock, 100, 60, keys...)
				large.Update(tea.WindowSizeMsg{Width: 100, Height: h})
				_, want := large.buddyPlace()
				there[want]++
				if _, got := opens(t, core.sock, 100, h, keys...).buddyPlace(); got != want {
					t.Errorf("100x%d %v: the %s is there: %v, want %v", h, keys, what, got, want)
				}
			}
		}
		if there[true] < 5 || there[false] < 5 {
			t.Errorf("the %s, there or not: %v, which says little", what, there)
		}
	}
}

// Before the first picture there is a guess at its size, by its stage. A window that has no room for it has none fetched.
func TestTheFirstLook(t *testing.T) {
	const seen, unseen, stands, looks, egg = "GET ?client=terminal", "GET ", "GET /sheet?of=buddy", "GET /sheet?of=peek", "GET /sheet?of=egg"
	for _, c := range []struct {
		w, h  int
		stage string // "" is an egg
		want  []string
	}{
		{60, 18, "grown", []string{unseen}},
		{80, 24, "grown", []string{unseen}},
		{85, 24, "grown", []string{unseen}},
		{85, 24, "hatchling", []string{unseen, looks}}, // this one is of a grown one, too wide, and then so is the other
		{100, 30, "grown", []string{stands, seen}},
		{100, 30, "elder", []string{stands, seen}},
		{100, 30, "a new one", []string{stands, seen}},
		{80, 24, "", []string{unseen}},
		{100, 30, "", []string{egg, seen}},
	} {
		colours(t, termenv.TrueColor)
		core := newBuddyCore(t)
		if c.stage == "" {
			core.view["hatched"], core.view["canHatch"], core.view["buddy"] = false, true, nil
			core.set("sheets", map[string]any{"buddy": nil, "peek": nil, "egg": "egg"})
			core.sheets = map[string]string{"egg": "egg"}
		} else {
			core.is("stage", c.stage)
		}
		m := opens(t, core.sock, c.w, c.h)
		if got := core.heard(); !reflect.DeepEqual(got, c.want) {
			t.Errorf("%q at %dx%d asks for %q, want %q", c.stage, c.w, c.h, got, c.want)
		}
		if there := blocks(m.View()) > blocks(without(t, core, c.w, c.h)); there != slices.Contains(c.want, seen) {
			t.Errorf("%q at %dx%d is there: %v", c.stage, c.w, c.h, there)
		}
		// From then on it is known how large it is, and a new pose changes little of that.
		if c.stage != "" && !slices.Contains(c.want, seen) {
			core.looks("another", "another over an edge")
			goes(m, m.fetch())
			if got := core.heard(); !reflect.DeepEqual(got, []string{unseen}) {
				t.Errorf("%q at %dx%d asks for %q with the next pose", c.stage, c.w, c.h, got)
			}
		}
	}
}
