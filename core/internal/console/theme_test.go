package console

import (
	"fmt"
	"math"
	"strconv"
	"strings"
	"testing"

	"github.com/charmbracelet/lipgloss"
	"github.com/muesli/termenv"
)

func light(t *testing.T, hex string) float64 {
	t.Helper()
	n, err := strconv.ParseUint(strings.TrimPrefix(hex, "#"), 16, 32)
	if err != nil || len(hex) != 7 {
		t.Fatalf("not a colour: %q", hex)
	}
	ch := func(v uint64) float64 {
		if c := float64(v&255) / 255; c > 0.04045 {
			return math.Pow((c+0.055)/1.055, 2.4)
		} else {
			return c / 12.92
		}
	}
	return 0.2126*ch(n>>16) + 0.7152*ch(n>>8) + 0.0722*ch(n)
}

func contrast(t *testing.T, a, b string) float64 {
	x, y := light(t, a), light(t, b)
	return (max(x, y) + 0.05) / (min(x, y) + 0.05)
}

// The sixteen colours are the terminal's to choose: these are xterm's and VGA's.
var sixteen = map[string][]string{
	"xterm": {"#000000", "#cd0000", "#00cd00", "#cdcd00", "#0000ee", "#cd00cd", "#00cdcd", "#e5e5e5", "#7f7f7f", "#ff0000", "#00ff00", "#ffff00", "#5c5cff", "#ff00ff", "#00ffff", "#ffffff"},
	"VGA":   {"#000000", "#aa0000", "#00aa00", "#aa5500", "#0000aa", "#aa00aa", "#00aaaa", "#aaaaaa", "#555555", "#ff5555", "#55ff55", "#ffff55", "#5555ff", "#ff55ff", "#55ffff", "#ffffff"},
}

func TestEveryColourCanBeRead(t *testing.T) {
	dark, white := []string{"#000000", "#0c0c0c", "#141615", "#1e1e1e", "#282a36", "#002b36"}, []string{"#ffffff", "#fdf6e3", "#f4f6f3"}
	for name, c := range map[string]struct {
		ground ground
		on     []string
	}{"dark": {groundDark, dark}, "light": {groundLight, white}, "not known": {groundUnknown, append([]string{"#000000", "#0c0c0c", "#1e1e1e"}, white...)}} {
		set := sets[c.ground]
		words := map[string]lipgloss.CompleteColor{"accent": set.accent, "needs": set.needs, "error": set.err, "ok": set.ok, "info": set.info, "dim": set.dim}
		marks := map[string]lipgloss.CompleteColor{"accent": set.mAccent, "working": set.mWorking, "needs": set.mNeeds, "error": set.mErr, "ok": set.mOK, "info": set.mInfo, "dim": set.mDim}
		at := func(what, colour string, grounds []string, least float64) {
			if colour == "" {
				return // the terminal's own
			}
			for _, g := range grounds {
				if r := contrast(t, colour, g); r < least {
					t.Errorf("%s, %s: %s on %s is %.2f to 1, want %.1f", name, what, colour, g, r, least)
				}
			}
		}
		for i, colours := range []map[string]lipgloss.CompleteColor{words, marks} {
			least := []float64{4.5, 3}[i]
			for what, k := range colours {
				what = []string{"word ", "mark "}[i] + what
				// Also on the ground of the selected row.
				at(what, k.TrueColor, append(c.on[:len(c.on):len(c.on)], only24(set.selBg.TrueColor)...), least)
				at(what+" of 256", hex256(t, k.ANSI256), append(c.on[:len(c.on):len(c.on)], only24(hex256(t, set.selBg.ANSI256))...), least)
				if k.ANSI == "" {
					continue
				}
				n, _ := strconv.Atoi(k.ANSI)
				for pal, sixteen := range sixteen {
					grounds := map[ground][]string{groundDark: {"#000000"}, groundLight: {"#ffffff"}, groundUnknown: {"#000000", "#ffffff"}}[c.ground]
					at(what+" of 16, "+pal, sixteen[n], grounds, least)
				}
			}
		}
		if c.ground == groundUnknown {
			for what, k := range words {
				if k != (lipgloss.CompleteColor{}) {
					t.Errorf("the ground is not known, and %s has a colour", what)
				}
			}
		}
	}
}

func only24(hex string) []string {
	if hex == "" {
		return nil
	}
	return []string{hex}
}

func hex256(t *testing.T, s string) string {
	if s == "" {
		return ""
	}
	n, err := strconv.Atoi(s)
	if err != nil || n < 16 || n > 255 {
		t.Fatalf("%q is one of the sixteen, which every terminal draws as it likes", s)
	}
	if n >= 232 {
		return fmt.Sprintf("#%02x%02[1]x%02[1]x", 8+(n-232)*10)
	}
	step := []int{0, 95, 135, 175, 215, 255}
	return fmt.Sprintf("#%02x%02x%02x", step[(n-16)/36], step[(n-16)/6%6], step[(n-16)%6])
}

func TestTheGroundTheTerminalTells(t *testing.T) {
	for _, c := range []struct {
		bg    termenv.Color
		fgbg  string
		is    ground
		other string
	}{
		{termenv.RGBColor("#ffffff"), "", groundLight, ""}, {termenv.RGBColor("#fdf6e3"), "", groundLight, ""},
		{termenv.RGBColor("#1e1e1e"), "", groundDark, ""}, {termenv.RGBColor("#000000"), "", groundDark, ""},
		{termenv.ANSIColor(0), "", groundUnknown, "termenv says black when nothing answers"},
		{termenv.ANSIColor(15), "0;15", groundLight, ""}, {termenv.ANSIColor(0), "15;0", groundDark, ""},
		{termenv.NoColor{}, "", groundUnknown, ""}, {nil, "", groundUnknown, ""},
	} {
		if g := groundOf(c.bg, c.fgbg); g != c.is {
			t.Errorf("%v %q: ground %d, want %d %s", c.bg, c.fgbg, g, c.is, c.other)
		}
	}
}

// Ordinary text has no colour of its own, on no ground and with no number of colours.
func TestOrdinaryTextIsTheTerminals(t *testing.T) {
	was := lipgloss.ColorProfile()
	t.Cleanup(func() { lipgloss.SetColorProfile(was) })
	for _, p := range []termenv.Profile{termenv.TrueColor, termenv.ANSI256, termenv.ANSI, termenv.Ascii} {
		lipgloss.SetColorProfile(p)
		for _, g := range []ground{groundDark, groundLight, groundUnknown} {
			th := newTheme(g)
			if got := th.text.Render("words"); got != "words" {
				t.Errorf("%v, ground %d: %q", p, g, got)
			}
			if row := th.sel("a " + th.needs.Render("b") + " c"); p != termenv.Ascii && !strings.HasPrefix(row, "\x1b[") {
				t.Errorf("%v, ground %d: the selected row does not stand out: %q", p, g, row)
			}
		}
	}
}
