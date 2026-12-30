package console

import (
	"context"
	"errors"
	"fmt"
	"maps"
	"slices"
	"strings"
	"time"

	tea "github.com/charmbracelet/bubbletea"
	"github.com/charmbracelet/lipgloss"
	"github.com/charmbracelet/x/ansi"
)

// The page for what one session asks. One column holds the whole of it, the
// command or the question and then the choices with their numbers, and a
// number answers.
//
// Two things stand between a key and an answer:
//   - seen.go: what the key would answer has been on the terminal, whole and as
//     it is now, and for a moment.
//   - the answer carries the id and the fingerprint of what was shown. The
//     server refuses it when that is over or has changed.
//
// ⚠ What comes from outside never begins in the column of the console's own
// words (askRows): a description could draw a list of choices of its own.

const askEvery = 2 * time.Second

type asking struct {
	name  string // the session
	n     int    // numbers each opening: a poll of an earlier one is dropped
	card  *card
	more  int   // questions of the same session after this one
	err   error // why the last poll had nothing
	asked bool  // a poll has come back

	step  int    // the part on screen; past the last one: all answers, to be sent
	picks []pick // one for each part before step
	on    map[int]bool
	own   string            // words of one's own among several choices
	typed map[[2]int]string // words typed for a choice of a part: kept when they could not be sent

	seen
	scroll, w int
	rows      []string // the column, for rowsFor
	rowsFor   rowsKey
	sending   bool
}

type rowsKey struct {
	card        *card
	step, w     int
	marks       string
	seven, pale bool
}

type askTick struct{ n int }
type askLoaded struct {
	n    int
	poll bool
	a    asked
}
type answered struct {
	name, id, report string
	reply            reply
	err              error
}

// openAsk shows what session name asks.
func (m *model) openAsk(name string) tea.Cmd {
	m.follows++
	m.q = asking{name: name, n: m.follows}
	m.q.wait(settleFor)
	if m.input != nil && m.input.about != "" {
		m.input = nil
	}
	if m.scr != scrAsk { // there is one such page, and the way back leads over none that is empty
		m.stack = slices.DeleteFunc(m.stack, func(s screen) bool { return s == scrAsk })
	}
	m.open(scrAsk)
	if qs := m.waiting(m.asks[name]); len(qs) > 0 {
		m.showCard(qs)
	}
	return m.loadAsk(true)
}

// loadAsk asks what the session asks now; poll: and again after a while.
func (m *model) loadAsk(poll bool) tea.Cmd {
	b, name, n := m.b, m.q.name, m.q.n
	return func() tea.Msg {
		ctx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
		defer cancel()
		return askLoaded{n: n, poll: poll, a: b.questions(ctx, name)}
	}
}

func (m *model) askLater(poll bool) tea.Cmd {
	if !poll {
		return nil
	}
	n := m.q.n
	return tea.Tick(askEvery, func(time.Time) tea.Msg { return askTick{n} })
}

// onAskTick asks again while the page is open: a session can go from one
// question to the next without the server calling that a change.
func (m *model) onAskTick(t askTick) tea.Cmd {
	if t.n != m.q.n {
		return nil
	}
	if m.scr != scrAsk && !slices.Contains(m.stack, scrAsk) {
		m.q = asking{}
		return nil
	}
	return m.loadAsk(true) // the next tick is set when it is back
}

// waiting are the questions of a that were not answered here already.
func (m *model) waiting(a asked) (qs []*card) {
	for _, c := range a.qs {
		if !m.settled[c.q.ID] {
			qs = append(qs, c)
		}
	}
	return qs
}

// at is where among qs the question on the page is.
func (m *model) at(qs []*card) int {
	return slices.IndexFunc(qs, func(c *card) bool {
		return m.q.card != nil && c.q.ID == m.q.card.q.ID && c.q.Fingerprint == m.q.card.q.Fingerprint
	})
}

func (m *model) showCard(qs []*card) {
	m.q.card, m.q.more = qs[0], len(qs)-1
	m.q.step, m.q.picks, m.q.sending, m.q.typed = 0, nil, false, map[[2]int]string{}
	m.appear()
}

// appear is a new text on the page: nothing of it is read.
func (m *model) appear() {
	m.q.scroll, m.q.seenTo, m.q.all, m.q.rows = 0, 0, false, nil
	m.q.on, m.q.own = map[int]bool{}, ""
	m.q.anew()
	m.q.wait(settleFor)
}

func (m *model) onAsked(msg askLoaded) tea.Cmd {
	if msg.n != m.q.n {
		return nil
	}
	m.q.asked, m.q.err = true, msg.a.err
	later := m.askLater(msg.poll)
	if msg.a.err != nil {
		return later // what is on screen stays, an answer to it is still checked by the server
	}
	m.asks[m.q.name] = msg.a
	qs := m.waiting(msg.a)
	if m.q.card == nil {
		if len(qs) > 0 {
			m.showCard(qs)
		}
		return later
	}
	if i := m.at(qs); i >= 0 {
		m.q.more = len(qs) - 1 - i
		return later
	}
	if m.q.sending {
		return later // the server's answer says what became of it
	}
	if m.input != nil && m.input.about != "" {
		m.input = nil
	}
	name, unsure := m.q.name, m.unsure[m.q.card.q.ID]
	if len(qs) > 0 {
		m.showCard(qs)
		if unsure {
			m.say("a new question. Your answer to the one before was sent, but no reply came", false)
		} else {
			m.say("the question has changed: this is the new one. Nothing was sent", false)
		}
		return later
	}
	m.closeAsk()
	if unsure {
		m.say(name+": the question is over. Your answer was sent, but no reply to it came", false)
	} else {
		m.say(name+": the question is over. Nothing was sent from here", true)
	}
	return m.fetch()
}

// closeAsk leaves the page, wherever in the way back it is.
func (m *model) closeAsk() {
	if m.scr == scrAsk {
		m.back()
	}
	m.stack = slices.DeleteFunc(m.stack, func(s screen) bool { return s == scrAsk })
	m.q = asking{}
}

func (m *model) onAnswered(msg answered) tea.Cmd {
	here := m.q.name == msg.name && m.q.card != nil && m.q.card.q.ID == msg.id
	if here {
		m.q.sending = false
	}
	if msg.err == nil {
		m.settled[msg.id] = true
		report := msg.name + ": " + msg.report
		if msg.reply.Name != "" {
			report += " as " + msg.reply.Name
		}
		if here {
			if qs := m.waiting(m.asks[msg.name]); len(qs) > 0 {
				m.showCard(qs)
			} else {
				m.closeAsk()
			}
		}
		m.say(report, true)
		return m.fetch()
	}
	var e *apiError
	why, again := "", false
	switch errors.As(msg.err, &e); {
	case e == nil || unreachable(msg.err):
		m.unsure[msg.id] = true
		why = "the server did not answer: look whether the question still stands"
	case e.Reason == "gone" && m.unsure[msg.id]:
		why, again = "over already. The answer before was sent, but no reply came", true
	case e.Reason == "gone":
		why, again = "not sent: the question was over already", true
	case e.Reason == "changed":
		why, again = "not sent: the question has changed", true
	case e.Reason == "unbound", e.Reason == "unsupported":
		why = "not sent: this one has to be answered in the session: press a to attach"
	default:
		why = "not taken: " + e.Msg
	}
	m.say(msg.name+": "+why, false)
	if again && here {
		return m.loadAsk(false)
	}
	return nil
}

// ---- keys ------------------------------------------------------------------------

const tooSoon = "too soon after the last key or change: press it again"

// askKey is a key on the page. The keys that work everywhere are left to key.
func (m *model) askKey(s string) (cmd tea.Cmd, taken bool) {
	q := &m.q
	calm, was := q.calm(q.card, q.step), q.openAt
	q.wait(calmFor) // whatever key it is: a number in the middle of a line is no answer
	page := max(m.askRoom()-1, 1)
	switch s {
	case "ctrl+c", "ctrl+l":
		return nil, false
	case "esc", "left":
		return nil, m.partBack()
	case "tab":
		return m.nextAsk(), true
	case "up", "k":
		q.scroll--
	case "down", "j":
		q.scroll++
	case "pgup":
		q.scroll -= page
	case "pgdown", " ":
		q.scroll += page
	case "home", "g":
		q.scroll = 0
	case "end", "G":
		q.scroll = 1 << 20 // no further than what was read (askView)
	default:
		if !calm {
			m.say(tooSoon, true)
			return nil, true
		}
		m.flash = ""
		switch s {
		case "q", "?", ":":
			return nil, false
		case "backspace", "h":
			return nil, m.partBack()
		case "r":
			m.say("refreshing"+m.t.more, true)
			return m.fetch(), true
		case "a":
			return m.attachTo(q.name, false), true
		case "enter":
			cmd, mine := m.enterAsk()
			if mine {
				q.openAt = was
			}
			return cmd, true
		}
		if len(s) == 1 && s[0] >= '1' && s[0] <= '9' {
			cmd, mine := m.choose(int(s[0] - '1'))
			if mine {
				q.openAt = was
			}
			return cmd, true
		}
	}
	if !m.flashOK || m.flash == tooSoon {
		m.flash = "" // what the last key was refused for is being done
	}
	return nil, true
}

// partBack goes one part back, which is chosen again. False: there is none.
func (m *model) partBack() bool {
	q := &m.q
	if q.step == 0 || q.sending {
		return false
	}
	q.step--
	q.picks = q.picks[:q.step]
	maps.DeleteFunc(q.typed, func(at [2]int, _ string) bool { return at[0] == q.step })
	m.appear()
	return true
}

// nextAsk goes to the next session that needs its person, or to the next
// question of this one, where there is no other or this one cannot be answered
// here.
func (m *model) nextAsk() tea.Cmd {
	names, qs := m.needing(), m.waiting(m.asks[m.q.name])
	if i := m.at(qs); i >= 0 && len(qs) > 1 && !m.q.sending && (len(names) < 2 || m.q.card.cannot != "" && i < len(qs)-1) {
		m.showCard(qs[(i+1)%len(qs):])
		return nil
	}
	if len(names) < 2 {
		m.say("no other session needs you", true)
		return nil
	}
	return m.openAsk(names[(slices.Index(names, m.q.name)+1)%len(names)])
}

func (m *model) needing() (names []string) {
	for _, s := range m.data.sessions {
		if s.state() == stNeeds {
			names = append(names, s.Name)
		}
	}
	return names
}

// mayAnswer: on a page that is calm, the question is one for here and read to
// its end, and no answer is on its way.
func (m *model) mayAnswer() bool {
	q := &m.q
	switch {
	case q.card == nil || q.card.cannot != "":
		m.say("this cannot be answered here: press a to attach to the session", false)
	case q.sending:
		m.say("the answer is on its way", true)
	case !q.all:
		m.say("read it to its end first: "+m.keyWords("↓ or PgDn"), false)
	default:
		return true
	}
	return false
}

// choose takes choice i. mine: the key was for this page and has answered
// nothing yet, so the page stays open to the next one.
func (m *model) choose(i int) (cmd tea.Cmd, mine bool) {
	q := &m.q
	if !m.mayAnswer() {
		return nil, false
	}
	if q.step >= len(q.card.parts) {
		m.say(m.keyWords("⏎ sends the answers, ← changes the last one"), true)
		return nil, false
	}
	p := q.card.parts[q.step]
	if i >= len(p.choices) {
		m.say(fmt.Sprintf("there is no choice %d", i+1), false)
		return nil, false
	}
	ch := p.choices[i]
	switch {
	case p.multi && (q.on[i] || ch.words == ""):
		q.on[i] = !q.on[i]
		return nil, true
	case ch.words == "":
		return m.take(ch, ""), false
	}
	c, step, at := q.card, q.step, [2]int{q.step, i}
	m.askFor(ch.words, q.typed[at], m.t.theirs(ch.label, true), ch.check, func(words string) tea.Cmd {
		if m.q.card != c || m.q.step != step {
			m.say("not sent: the question has changed", false)
			return nil
		}
		m.q.typed[at] = words
		if p.multi {
			m.q.own, m.q.on[i] = words, true
			return nil
		}
		return m.take(ch, words)
	})
	m.input.about, m.input.ti.CharLimit = c.q.ID, 4000
	return nil, true
}

// take is one choice made, with the words typed for it.
func (m *model) take(ch choice, words string) tea.Cmd {
	if ch.body != nil {
		return m.sendAnswer(ch.report, ch.body(words))
	}
	if ch.words != "" {
		return m.pick(pick{value: words, shown: spell(words)})
	}
	return m.pick(pick{value: ch.raw, shown: ch.label})
}

// pick is the answer to one part: the next one, or all of them on their way.
func (m *model) pick(p pick) tea.Cmd {
	q := &m.q
	q.picks = append(q.picks[:q.step:q.step], p)
	if len(q.card.parts) == 1 {
		return m.sendAnswer("answered: "+oneLine(m.t.theirs(p.shown, true)), q.card.answer(q.picks))
	}
	q.step++
	m.appear()
	return nil
}

// enterAsk is Enter. mine: as for choose.
func (m *model) enterAsk() (cmd tea.Cmd, mine bool) {
	q := &m.q
	if !m.mayAnswer() {
		return nil, false
	}
	if q.step >= len(q.card.parts) {
		return m.sendAnswer("answered", q.card.answer(q.picks)), false
	}
	p := q.card.parts[q.step]
	if !p.multi {
		m.say("a number answers", true)
		return nil, false
	}
	list, shown := []string{}, []string{}
	for i, ch := range p.choices {
		switch {
		case !q.on[i]:
		case ch.words != "":
			list, shown = append(list, q.own), append(shown, spell(q.own))
		default:
			list, shown = append(list, ch.raw), append(shown, ch.label)
		}
	}
	if len(list) == 0 {
		m.say("nothing is marked yet: a number marks a choice", false)
		return nil, true
	}
	return m.pick(pick{value: list, shown: strings.Join(shown, ", ")}), false
}

func (m *model) sendAnswer(report string, body map[string]any) tea.Cmd {
	m.q.sending = true
	m.say("sending"+m.t.more, true)
	b, name, q := m.b, m.q.name, m.q.card.q
	return func() tea.Msg {
		ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
		defer cancel()
		r, err := b.answer(ctx, name, q, body)
		return answered{name: name, id: q.ID, report: report, reply: r, err: err}
	}
}

func (m *model) askKeys(k func(key, what string) string) []string {
	q := &m.q
	parts := []string{}
	if q.card != nil && q.card.cannot == "" {
		if q.step >= len(q.card.parts) {
			parts = append(parts, k("⏎", "send"), k("←", "change"))
		} else if p := q.card.parts[q.step]; p.multi {
			parts = append(parts, k(fmt.Sprintf("1-%d", len(p.choices)), "mark"), k("⏎", "done"))
		} else {
			parts = append(parts, k(fmt.Sprintf("1-%d", len(p.choices)), "answer"))
		}
		if !q.all && q.next.end < q.next.n {
			parts = append(parts, k("PgDn", "read on"))
		}
	}
	parts = append(parts, k("a", "attach"))
	if n := len(m.needing()); n > 1 && !(q.more > 0 && q.card.cannot != "") {
		parts = append(parts, k("tab", "next who waits"))
	} else if len(m.waiting(m.asks[q.name])) > 1 {
		parts = append(parts, k("tab", "next question"))
	}
	return append(parts, k("esc", "back"))
}

// ---- view ------------------------------------------------------------------------

// askRoom is how many rows of the column fit: the page has a row for the
// notice, one for the title, an empty one, and one that says what is left.
func (m *model) askRoom() int {
	return max(m.h-lipgloss.Height(m.header())-lipgloss.Height(m.foot())-4, 1)
}

func (m *model) askView() string {
	t, q := m.t, &m.q
	title := "\n  " + t.glyph(stNeeds) + " " + t.title.Render(t.theirs(spellLine(q.name), true)) + " "
	if q.card == nil {
		return title + t.dim.Render("needs you") + "\n\n" + m.askUnknown()
	}
	bits := []string{t.theirs(q.card.what, true)}
	if w := ago(int64(q.card.q.Since)); w != "" {
		bits = append(bits, "since "+hhmm(time.UnixMilli(int64(q.card.q.Since))))
	}
	if n := len(q.card.parts); n > 1 && q.step < n {
		bits = append(bits, fmt.Sprintf("%d of %d", q.step+1, n))
	}
	if q.more > 0 {
		bits = append(bits, fmt.Sprintf("%d more after it", q.more))
	}
	title += t.text.Render(bits[0]) + t.dim.Render(strings.Join(append([]string{""}, bits[1:]...), " · ")) + "\n\n"

	w, room := m.w-6, m.askRoom()
	rows := m.askRows(w)
	if len(rows) > maxRows {
		q.card.cannot = "it is too long to be read here"
		rows = m.askRows(w)
	}
	if q.w != w { // other lines now: what was read in part is read again
		if q.w = w; !q.all {
			q.scroll, q.seenTo = 0, 0
		}
	}
	most := max(len(rows)-room, 0)
	if !q.all {
		most = min(most, q.seenTo)
	}
	q.scroll = max(min(q.scroll, most), 0)
	end := min(q.scroll+room, len(rows))
	q.next = shown{card: q.card, step: q.step, w: w, from: q.scroll, end: end, n: len(rows), marks: q.marks()}

	left := ""
	switch below := len(rows) - end; {
	case below > 0 && !q.all:
		left = t.needs.Render(fmt.Sprintf("↓ %d more lines: read them, then answer", below))
	case below > 0:
		left = t.dim.Render(fmt.Sprintf("↓ %d more lines", below))
	case q.scroll > 0:
		left = t.dim.Render(fmt.Sprintf("↑ %d lines above", q.scroll))
	}
	out := append([]string{}, rows[q.scroll:end]...)
	for len(out) < room {
		out = append(out, "")
	}
	return title + strings.Join(out, "\n") + "\n  " + left
}

const maxRows = 2000

// askUnknown is the page while it is not known what the session asks.
func (m *model) askUnknown() string {
	t, q := m.t, &m.q
	say := func(s string) string {
		return strings.Join(wrapInto(nil, m.w-6, t.text, "   ", s), "\n") + "\n"
	}
	var e *apiError
	switch {
	case !q.asked:
		return "   " + t.dim.Render("loading"+t.more)
	case errors.As(q.err, &e) && e.Status == 404 && !strings.Contains(e.Msg, "session"):
		return say("This server is older than the console: it does not say what a session asks. Press a to attach to the session and answer it there.")
	case q.err != nil:
		return say("What it asks could not be loaded: " + whyNot(q.err) + ". Press a to attach to the session.")
	}
	var b strings.Builder
	b.WriteString(say("The server cannot say what is asked, so it cannot be answered here. Press a to attach to the session.") + "\n")
	for _, s := range m.data.sessions {
		if s.Name != q.name {
			continue
		}
		if s.state() != stNeeds {
			return say("It asks nothing any more.")
		}
		for _, p := range s.Preview {
			if p = strings.TrimSpace(p); p != "" {
				b.WriteString("   " + t.dim.Render(truncate(t.asIs(p), m.w-6)) + "\n")
			}
		}
	}
	return b.String()
}

// marks are the choices that are marked, and the words of one's own among them.
func (q *asking) marks() string {
	if q.card == nil || q.step >= len(q.card.parts) || !q.card.parts[q.step].multi {
		return ""
	}
	var b strings.Builder
	for i := range q.card.parts[q.step].choices {
		fmt.Fprint(&b, q.on[i], " ")
	}
	return b.String() + q.own
}

// askRows is the column at width w, laid out once and not for every frame.
func (m *model) askRows(w int) []string {
	q := &m.q
	if q.card.cannot != "" {
		return m.layRows(w)
	}
	if k := (rowsKey{q.card, q.step, w, q.marks(), m.t.ascii, m.t.pale}); k != q.rowsFor || q.rows == nil {
		q.rows, q.rowsFor = m.layRows(w), k
	}
	return q.rows
}

// layRows is the column at width w.
//
// ⚠ ONLY THE CONSOLE'S OWN WORDS BEGIN IN ITS FIRST COLUMN, and the choices'
// numbers with them. The names of fields, which a tool's author chose, stand
// two columns further in, and what they hold another two, whatever is in it.
func (m *model) layRows(w int) []string {
	t, q := m.t, &m.q
	c := q.card
	var rows []string
	put := func(indent string, style lipgloss.Style, code bool, text string) {
		text = t.theirs(text, c.prose())
		if !code {
			rows = wrapInto(rows, w, style, indent, text)
			return
		}
		// Every space of it, and no word moved to the next line.
		for _, l := range strings.Split(ansi.Hardwrap(text, max(w-len(indent), 8), true), "\n") {
			rows = append(rows, indent+style.Render(l))
		}
	}
	const own, theirs, inside = "  ", "    ", "      "
	if c.cannot != "" {
		put(own, t.text, false, "This cannot be answered here: "+c.cannot+". Press a to attach to the session and answer it there.")
		return append(rows, "", theirs+t.dim.Render(truncate(oneLine(t.theirs(c.short, c.prose())), w-4)))
	}
	if c.spelt || t.ascii && c.signs {
		put(own, t.dim, false, `It holds characters that cannot be seen here. They are written out, as \x1b or \u{202e}.`)
		rows = append(rows, "")
	}
	loud := t.text.Bold(true)
	if q.step >= len(c.parts) {
		put(own, t.text, false, "Your answers:")
		for i, p := range c.parts {
			rows = append(rows, "")
			put(theirs, t.dim, false, spell(p.key))
			put(inside, loud, false, q.picks[i].shown)
		}
		rows = append(rows, "")
		put(own, t.text, false, m.keyWords("⏎ sends them. ← changes the last one."))
		return rows
	}
	p := c.parts[q.step]
	for _, b := range p.blocks {
		at := theirs
		switch {
		case b.label != "" && b.ours:
			put(own, t.dim, false, b.label)
		case b.label != "":
			put(theirs, t.dim, false, b.label)
			at = inside
		}
		if b.text != "" {
			style := t.text
			if b.loud {
				style = loud
			}
			put(at, style, b.code, b.text)
		}
	}
	rows = append(rows, "")
	put(own, t.heading, false, "Your answer:")
	for i, ch := range p.choices {
		mark := t.key.Render(fmt.Sprint(i+1)) + "  "
		if p.multi {
			box := "[ ] "
			if q.on[i] {
				box = "[x] "
			}
			mark = t.key.Render(fmt.Sprint(i+1)) + " " + t.text.Render(box)
		}
		in := strings.Repeat(" ", 2+lipgloss.Width(mark))
		label := ch.label
		if ch.words != "" && q.on[i] {
			label = spell(q.own)
		}
		at := len(rows)
		put(in, t.text, false, label)
		rows[at] = own + mark + strings.TrimPrefix(rows[at], in)
		for _, b := range ch.more {
			put(in, t.dim, b.code, b.text)
		}
	}
	return rows
}

// ---- in the lists ------------------------------------------------------------------

// asksInShort is one line for a session that needs its person: what it asks,
// or its title where that is not known.
func (m *model) asksInShort(s session) string {
	if qs := m.waiting(m.asks[s.Name]); len(qs) > 0 {
		return oneLine(m.t.theirs(qs[0].short, qs[0].prose()))
	}
	return firstLine(s)
}

// askPanel is the question under the list of sessions, in at most most rows;
// "" where it is not known.
func (m *model) askPanel(s session, w, most int) string {
	qs := m.waiting(m.asks[s.Name])
	if len(qs) == 0 {
		return ""
	}
	t, c := m.t, qs[0]
	lines := wrapInto(nil, w, t.text, "    ", oneLine(t.theirs(c.short, c.prose())))
	if n := most - 2; len(lines) > n {
		lines = append(lines[:n-1], truncate(lines[n-1], w-1)+t.dim.Render("…"))
	}
	if c.cannot == "" {
		var all []string // without numbers: here a number goes to a page
		for _, ch := range c.parts[0].choices {
			all = append(all, t.theirs(ch.label, true))
		}
		lines = append(lines, truncate("    "+t.dim.Render(strings.Join(all, " · ")), w))
	}
	lines = append(lines, "    "+t.key.Render("w")+" "+t.dim.Render("shows all of it, and there a number answers"))
	return strings.Join(lines, "\n") + "\n"
}
