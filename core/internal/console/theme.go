package console

import (
	"os"
	"runtime"
	"strings"
	"unicode"

	"github.com/charmbracelet/lipgloss"
	"github.com/charmbracelet/x/ansi"
	"github.com/muesli/termenv"
)

// The brand in a terminal (assets/brand/BRAND.md §3, §4): its light and its
// dark scheme, the state glyphs with their 7-bit twins, and no meaning carried
// by colour alone. lipgloss degrades to 256/16 colours and honours NO_COLOR by
// itself.
//
// ⚠ ORDINARY TEXT HAS NO COLOUR OF ITS OWN. It is the one the terminal writes
// in, which can be read on whatever ground the person chose. Only what carries
// a meaning is coloured, from the set for the ground the terminal told
// (terminalGround); TestEveryColourCanBeRead measures all of them.

// ground is the terminal's background, as far as it is known.
type ground int

const (
	groundDark ground = iota
	groundLight
	groundUnknown // it did not answer, or this is Windows
)

// colourSet is one set. An empty string is the terminal's own colour.
type colourSet struct {
	accent, needs, err, ok, info, dim lipgloss.CompleteColor // words
	mAccent, mWorking, mNeeds         lipgloss.CompleteColor // marks: one cell, always beside a word
	mErr, mOK, mInfo, mDim            lipgloss.CompleteColor
	selBg                             lipgloss.CompleteColor // under the selected row; none: reverse video
}

func rgb(true24, c256, c16 string) lipgloss.CompleteColor {
	return lipgloss.CompleteColor{TrueColor: true24, ANSI256: c256, ANSI: c16}
}

// both takes one set for words and marks.
func both(c colourSet) colourSet {
	c.mAccent, c.mNeeds, c.mErr, c.mOK, c.mInfo, c.mDim = c.accent, c.needs, c.err, c.ok, c.info, c.dim
	return c
}

var sets = map[ground]colourSet{
	groundDark: both(colourSet{
		accent: rgb("#7CB98E", "108", "13"), needs: rgb("#E8D07E", "186", "11"), err: rgb("#EE757D", "210", "9"),
		ok: rgb("#80CFC9", "116", "14"), info: rgb("#B49CDB", "147", "13"), dim: rgb("#A2ABA5", "248", "7"),
		mWorking: rgb("#7CB98E", "108", "2"), selBg: rgb("#2D3230", "236", ""),
	}),
	groundLight: both(colourSet{
		accent: rgb("#1F5A3A", "22", "5"), needs: rgb("#3D2B05", "58", "5"), err: rgb("#B3262E", "124", "1"),
		ok: rgb("#176B66", "23", "4"), info: rgb("#5B3E8A", "54", "5"), dim: rgb("#535B56", "240", ""),
		mWorking: rgb("#1F5A3A", "22", "4"), selBg: rgb("#E6EAE6", "254", ""),
	}),
	// Nothing known: no word is coloured, and the marks have the middle tones
	// that stand out from black and from white.
	groundUnknown: {
		mAccent: rgb("#4F8F63", "65", "5"), mWorking: rgb("#4F8F63", "65", "12"), mNeeds: rgb("#A07A1E", "136", "5"),
		mErr: rgb("#D9545D", "167", "9"), mOK: rgb("#2F8F88", "66", "12"), mInfo: rgb("#8F6FC4", "98", "5"),
	},
}

// terminalGround asks the terminal for its background. It has to be asked
// before the program owns the terminal (Run). termenv says black when nothing
// answered, so only a colour the terminal itself named counts, or COLORFGBG,
// which some terminals set in place of an answer.
func terminalGround() ground {
	switch v := strings.ToLower(os.Getenv("HUGINN_BACKGROUND")); v {
	case "light":
		return groundLight
	case "dark":
		return groundDark
	}
	out := termenv.NewOutput(os.Stdout, termenv.WithEnvironment(asks11{}))
	return groundOf(out.BackgroundColor(), os.Getenv("COLORFGBG"))
}

// asks11 is the environment, but for tmux and screen: termenv does not ask
// there. tmux passes the answer on, and one that does not know it answers the
// question about the cursor that termenv sends along, so nothing is waited for.
type asks11 struct{}

func (asks11) Environ() []string { return os.Environ() }
func (asks11) Getenv(k string) string {
	v := os.Getenv(k)
	if k == "TERM" && (strings.HasPrefix(v, "tmux") || strings.HasPrefix(v, "screen")) {
		return "xterm-256color"
	}
	return v
}

func groundOf(bg termenv.Color, fgbg string) ground {
	if _, told := bg.(termenv.RGBColor); !told && !strings.Contains(fgbg, ";") {
		return groundUnknown
	}
	if _, _, l := termenv.ConvertToRGB(bg).Hsl(); l < 0.5 {
		return groundDark
	}
	return groundLight
}

type theme struct {
	ascii   bool
	reverse bool   // the selected row in reverse video
	pale    bool   // this is the quiet one
	more    string // after a word for something that goes on

	title, heading, dim, text, key, err, ok, needs, working, info lipgloss.Style
	selected                                                      lipgloss.Style

	marks map[state]lipgloss.Style
}

func newTheme(g ground) theme {
	c := sets[g]
	t := theme{ascii: useASCII(), more: "…"}
	if t.ascii {
		t.more = "..."
	}
	in := func(c lipgloss.CompleteColor) lipgloss.Style {
		if c == (lipgloss.CompleteColor{}) {
			return lipgloss.NewStyle()
		}
		return lipgloss.NewStyle().Foreground(c)
	}
	t.text = lipgloss.NewStyle()
	t.title, t.key = in(c.accent).Bold(true), in(c.accent).Bold(true)
	t.heading = in(c.info).Bold(true)
	t.dim, t.err, t.ok, t.info = in(c.dim), in(c.err), in(c.ok), in(c.info)
	t.needs = in(c.needs).Bold(true)
	t.working = in(c.mWorking) // the bar on Usage
	t.marks = map[state]lipgloss.Style{stShell: in(c.mDim), stWaiting: in(c.mDim), stWorking: in(c.mWorking),
		stNeeds: in(c.mNeeds).Bold(true), stOK: in(c.mOK), stError: in(c.mErr), stInfo: in(c.mInfo)}
	// Selection: a ground in colour, reverse video without one. Never a left
	// accent bar.
	p := lipgloss.ColorProfile()
	t.selected = lipgloss.NewStyle().Background(c.selBg)
	t.reverse = os.Getenv("NO_COLOR") != "" || p == termenv.ANSI || p != termenv.Ascii && g == groundUnknown
	return t
}

// sel is row as the selected one. The parts of a row have colours of their
// own, and each of them ends with a reset, which would take the ground away
// for the rest of the row: it is set again after every one.
//
// ⚠ With NO_COLOR lipgloss writes no sequence at all, so the reverse video is
// written here.
func (t theme) sel(row string) string {
	if t.reverse {
		return "\x1b[7m" + ansi.Strip(row) + "\x1b[0m"
	}
	on, off, _ := strings.Cut(t.selected.Render("x"), "x")
	if on == "" {
		return row
	}
	return on + strings.ReplaceAll(row, "\x1b[0m", "\x1b[0m"+on) + off
}

// quiet is the theme of a page that shows what was, not what is: everything
// steps back to the second colour, but for errors and keys.
func (t theme) quiet() theme {
	q := t
	q.pale = true
	q.title, q.heading, q.text, q.ok, q.needs, q.working, q.info = t.dim, t.dim.Bold(true), t.dim, t.dim, t.dim, t.dim, t.dim
	q.marks = map[state]lipgloss.Style{}
	for s := range t.marks {
		q.marks[s] = t.dim
	}
	return q
}

// plain is the whole screen in 7 bits, where that was asked for: the signs of
// the console's own words, one cell each, so that no column moves.
//
// ⚠ IT GOES OVER WHAT PEOPLE AND CLAUDE WROTE TOO, and a sign of theirs is part
// of what it says: "a › b" is not "a > b". So a question goes through theirs,
// and other text that can have a command in it through asIs.
func (t theme) plain(s string) string {
	if !t.ascii {
		return s
	}
	return sevenBits.Replace(s)
}

// asIs is text that somebody wrote, which plain leaves as it is.
func (t theme) asIs(s string) string {
	if !t.ascii {
		return s
	}
	return aside.Replace(s)
}

// theirs is text of a question, which somebody says yes to. In 7 bits what
// those do not have is written out, as spell does it; in prose only the signs,
// and the letters of its language stay.
func (t theme) theirs(s string, prose bool) string {
	out := func(r rune) bool { return outside7(r, prose) }
	if !t.ascii || strings.IndexFunc(s, out) < 0 {
		return s
	}
	var b strings.Builder
	for _, r := range s {
		if out(r) {
			b.WriteString(spelled(r))
		} else {
			b.WriteRune(r)
		}
	}
	return b.String()
}

func outside7(r rune, prose bool) bool {
	return r > 0x7e && !(prose && unicode.In(r, unicode.L, unicode.M, unicode.N))
}

// sevenBits has the signs, and aside what holds the place of one that stays:
// code points that are no characters, one cell wide as well.
var sevenBits, aside = func() (*strings.Replacer, *strings.Replacer) {
	var out, in []string
	for i, s := range [][2]string{{"·", "-"}, {"—", "-"}, {"…", "~"}, {"→", ">"}, {"›", ">"}, {"↓", "v"}, {"↑", "^"}} {
		hold := string(rune(0xfdd0 + i))
		out, in = append(out, s[0], s[1], hold, s[0]), append(in, s[0], hold)
	}
	return strings.NewReplacer(out...), strings.NewReplacer(in...)
}()

// useASCII: the 7-bit twins when Unicode is not safe — asked for, a locale
// that is not UTF-8, or the classic Windows console (its default fonts break
// the half-blocks), unless Windows Terminal says it is there.
func useASCII() bool {
	if v := os.Getenv("HUGINN_ASCII"); v != "" {
		return v != "0"
	}
	if runtime.GOOS == "windows" {
		return os.Getenv("WT_SESSION") == "" && os.Getenv("TERM_PROGRAM") == ""
	}
	for _, k := range []string{"LC_ALL", "LC_CTYPE", "LANG"} {
		if v := os.Getenv(k); v != "" {
			v = strings.ToLower(v)
			return !strings.Contains(v, "utf-8") && !strings.Contains(v, "utf8")
		}
	}
	return false
}

// state is one of the brand's seven words.
type state int

const (
	stShell state = iota
	stWorking
	stNeeds
	stWaiting
	stOK
	stError
	stInfo
)

var stateWords = map[state]string{stShell: "shell", stWorking: "working", stNeeds: "needs you", stWaiting: "waiting", stOK: "ok", stError: "error", stInfo: "info"}

func (t theme) glyph(s state) string {
	uni := map[state]string{stShell: "◦", stWorking: "●", stNeeds: "▲", stWaiting: "○", stOK: "■", stError: "×", stInfo: "▸"}
	seven := map[state]string{stShell: "-", stWorking: "*", stNeeds: "!", stWaiting: "o", stOK: "+", stError: "x", stInfo: ">"}
	g := uni[s]
	if t.ascii {
		g = seven[s]
	}
	return t.marks[s].Render(g)
}

// sessionState maps appd's hook state to the brand word.
func sessionState(s string) state {
	switch s {
	case "running":
		return stWorking
	case "attention":
		return stNeeds
	case "idle":
		return stWaiting
	}
	return stShell
}

func (t theme) cursor() string {
	if t.ascii {
		return ">"
	}
	return "›"
}
