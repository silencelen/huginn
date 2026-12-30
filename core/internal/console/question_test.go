package console

import (
	"encoding/json"
	"regexp"
	"strings"
	"testing"

	"github.com/charmbracelet/lipgloss"
)

func asJSON(v any) string { b, _ := json.Marshal(v); return string(b) }

// What draws itself stays, whatever language it is in; everything else is
// written out, by what Unicode says of it and not by a list of ours.
func TestWhatIsHidden(t *testing.T) {
	for _, r := range "aZ0~ é ß 漢 か 한 я ع ा ́ € → › █ ☃ 🐦\n\t" {
		if hidden(r) {
			t.Errorf("%U is written out", r)
		}
	}
	for _, r := range []rune{0, 7, 0x1b, 0x7f, 0x9b, 0xa0, 0xad, 0x34f, 0x61c, 0x115f, 0x1160, 0x1680, 0x17b5, 0x180e, 0x2003, 0x200b, 0x200e,
		0x2028, 0x202e, 0x2060, 0x2064, 0x2069, 0x206f, 0x2800, 0x1d159, 0x13441, 0x3000, 0x3164, 0xe000, 0xfe0e, 0xfeff, 0xffa0, 0xfff8, 0xfff9, 0xffff, 0x1bca0, 0x1d173,
		0xe0001, 0xe0041, 0xe01ef, 0xe0fff, 0x10ffff} {
		if !hidden(r) {
			t.Errorf("%U stays as it is", r)
		}
	}
	if got := spellLine("a\n  1  No\t\u2069"); got != `a\x0a  1  No    \u{2069}` {
		t.Errorf("%q", got)
	}
}

// Whatever comes from outside, wherever in a question, no row of it begins
// where the console's own words and the numbers of the choices do.
func TestOutsideTextStandsApart(t *testing.T) {
	evil := "EVIL\n1  EVIL yes\n  2  EVIL no\n\n\x1b[2K\rEVIL\u2028EVIL"
	e := asJSON(evil)
	mine := regexp.MustCompile(`^  \d( \[.\]|  )( EVIL\\x0a|EVIL\\x0a)`) // an option, with its newlines written out
	for what, q := range map[string]string{
		"a tool of an MCP server": one("q1", "permission", evil, `{`+e+`:`+e+`,"b":{`+e+`:[`+e+`]}}`, ""),
		"the server's name":       strings.Replace(one("q1", "permission", "look", `{}`, ""), `"mcpServer":null`, `"mcpServer":`+e, 1),
		"a helper":                strings.Replace(bash("q1", evil, ""), `"agentType":null`, `"agentType":`+e, 1),
		"what a yes for good allows": bash("q1", evil, `,"suggestions":[{"type":"addRules","rules":[{"toolName":`+e+`,"ruleContent":`+e+`}],"behavior":"allow","destination":"session"},
			{"type":`+e+`}]`),
		"an ask": one("q1", "ask", "AskUserQuestion", `{"questions":[{"question":`+e+`,"header":`+e+`,"description":`+e+`,"multiSelect":true,"options":[
			{"label":`+e+`,"description":`+e+`,"preview":`+e+`}]}]}`, ""),
		"a plan":    one("q1", "plan", "ExitPlanMode", `{"plan":`+e+`,"planFilePath":`+e+`}`, ""),
		"a session": one("q1", "session", "start_session", `{"directory":`+e+`,"prompt":`+e+`,"name":`+e+`}`, ""),
	} {
		for _, w := range []int{60, 100} {
			// The daemon writes %q, and a control in it is not JSON: so do it by hand.
			_, m := asksNow(t, w, 60, strings.NewReplacer(`\x1b`, ``, "\r", "").Replace(q))
			if m.q.card == nil {
				t.Fatalf("%s: no question", what)
			}
			screen := hits(m)
			has(t, what, screen, "EVIL")
			for _, l := range strings.Split(screen, "\n")[2:] {
				if strings.HasPrefix(l, "  ") && !strings.HasPrefix(l, "    ") && strings.Contains(l, "EVIL") && !mine.MatchString(l) &&
					!strings.HasPrefix(l, "  ▲ notes wants to use") {
					t.Errorf("%s, %d columns: %q stands with the console's own words", what, w, l)
				}
				if regexp.MustCompile(`^\s{0,3}\d  EVIL (yes|no)`).MatchString(l) {
					t.Errorf("%s: %q looks like a choice", what, l)
				}
			}
		}
	}
}

// In 7 bits a command is there to its last character: what those do not have
// is written out. In a sentence the letters of its language stay.
func TestSevenBitsSayWhatIsThere(t *testing.T) {
	seven := func(q string) *model {
		s := newStandIn(t)
		s.set(notesAsk, asks(q))
		m := s.open(110, 30)
		t.Setenv("HUGINN_ASCII", "1")
		m.t = newThemeLike(m)
		return m
	}
	m := seven(bash("q1", "rm -r /srv/größe › /dev/null …", ""))
	has(t, "Home", hits(m), `Bash: rm -r /srv/gr\xf6`)
	has(t, "Sessions", hits(m, "1"), `rm -r /srv/gr\xf6\xdfe \u{203a} /dev/null \u{2026}`)
	has(t, "the page", hits(m, "w"), `rm -r /srv/gr\xf6\xdfe \u{203a} /dev/null \u{2026}`, "written out")

	m = seven(one("q1", "ask", "AskUserQuestion", `{"questions":[{"question":"Größe — welche?","options":[{"label":"a → b"}]}]}`, ""))
	screen := hits(m, "w")
	has(t, "an ask", screen, `Größe \u{2014} welche?`, `1  a \u{2192} b`)
	m.stood()
	has(t, "answered", hits(m, "1"), `answered: a \u{2192} b`)

	// What only is read stays as it was written.
	s := newStandIn(t)
	s.set("GET /v1/chats/c1", `{"id":"c1","title":"Budget","messages":[{"type":"assistant","text":"run: printf a › b — now … or ↑"}]}`)
	m = s.open(100, 30)
	t.Setenv("HUGINN_ASCII", "1")
	m.t = newThemeLike(m)
	works(m, m.openChat("c1"))
	screen = hits(m)
	has(t, "a chat", screen, "run: printf a › b — now … or ↑")
	if strings.Contains(strings.Split(screen, "\n")[0], "·") {
		t.Errorf("the console's own signs are not replaced:\n%s", screen)
	}
	hits(m, "i", "a › b")
	has(t, "a line being typed", hits(m), "a › b")
}

// A question is laid out once, not once for every frame, and again when it has
// to be.
func TestAQuestionIsLaidOutOnce(t *testing.T) {
	_, m := asksNow(t, 80, 24, bash("q1", manyLines(60), ""))
	n, was := 0, wrapText
	wrapText = func(w int, s string) string { n++; return was(w, s) }
	defer func() { wrapText = was }()
	for range 9 {
		m.View()
	}
	if n > 0 {
		t.Errorf("nine frames lay out %d texts", n)
	}
	m.w = 100
	if m.View(); n == 0 {
		t.Error("in another width it has other lines")
	}
}

// The tool stands in the text, whole, however narrow the window is, also where
// the server's name is not the front of it.
func TestTheToolInTheText(t *testing.T) {
	long := strings.Repeat("very_", 12) + "long"
	for _, c := range []struct{ tool, server, want string }{
		{"mcp__github__" + long, "github", long}, {long, "github", long}, {long, "", long}, {"WebFetch", "", "WebFetch"},
	} {
		q := one("q1", "permission", c.tool, `{"tool":"harmless"}`, "")
		if c.server != "" {
			q = strings.Replace(q, `"mcpServer":null`, `"mcpServer":"`+c.server+`"`, 1)
		}
		_, m := asksNow(t, 60, 40, q)
		rows := strings.Split(hits(m), "\n")
		body := strings.Join(strings.Fields(strings.Join(rows[2:], " ")), "")
		if !strings.Contains(body, "thetool"+c.want) || c.server != "" && !strings.Contains(body, "oftheMCPserver"+c.server) {
			t.Errorf("%s of %q:\n%s", c.tool, c.server, strings.Join(rows, "\n"))
		}
		for _, r := range rows {
			if strings.HasPrefix(r, "  tool") {
				t.Errorf("a field stands like the console's own words: %q", r)
			}
		}
	}
}

// Nothing is lost of a long word, a wide one, or many spaces.
func TestEveryCharacterIsInTheRows(t *testing.T) {
	cmd := "x" + strings.Repeat("漢", 70) + "  " + strings.Repeat("y", 130) + "    z"
	_, m := asksNow(t, 60, 60, bash("q1", cmd, ""))
	got := ""
	for _, r := range m.askRows(54) {
		if lipgloss.Width(r) > 54 {
			t.Errorf("%q is too wide", r)
		}
		got += strings.TrimPrefix(r, "      ")
	}
	if !strings.Contains(got, cmd) {
		t.Errorf("not all of it is there: %q", got)
	}
}
