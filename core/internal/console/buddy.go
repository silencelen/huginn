package console

import (
	"context"
	"encoding/json"
	"errors"
	"net/http"
	"os"
	"strings"
	"time"

	tea "github.com/charmbracelet/bubbletea"
	"github.com/charmbracelet/lipgloss"
	"github.com/charmbracelet/x/ansi"
	"github.com/mattn/go-runewidth"
	"github.com/muesli/termenv"
)

// The server's buddy, on the console's home and beside its sessions: the one the
// apps show, in the pictures the server draws of it (buddy_sheet.go), where the
// words of the screen leave room for it (buddy_place.go).
//
// ⚠ THE TERMINAL IS OFTEN A PHONE ON A MOBILE NETWORK. So the buddy asks for
// nothing by itself: a look at it goes with the loads the console does anyway,
// and a picture is fetched once, when there is a place for it on the screen
// (lacks). When it moves only the cells that change are
// written (patch), no more of them than the line has room for beside the rest
// (moves), and a while after the last key it stands still.

const (
	hereFor   = 2 * time.Minute  // somebody is there for so long after a key
	saidFor   = 10 * time.Minute // what it said is shown for so long, as in the apps
	petEvery  = 3 * time.Second  // the server is told of a touch this often at most, as by the apps
	nameMost  = 24
	shortMost = 2000

	// Bytes a second that its moving may take of the line, on average, and how long after a key it moves.
	rateHere, movesHere = 6 << 10, hereFor
	rateSSH, movesSSH   = 2 << 10, 30 * time.Second

	aheadMost = time.Second / 2 // so far ahead of that it may be: a key waits no longer behind it

	sheetsKept = 64
	albumMost  = 4 << 20 // bytes

	poseAway = "away" // it is on a journey: its picture is a sign at its place
)

// buddyView is what the console shows of GET /v1/buddy (docs/reference/api.md).
type buddyView struct {
	CanHatch bool `json:"canHatch"`
	Buddy    *struct {
		Name  short  `json:"name"`
		Stage string `json:"stage"`
		Mood  struct {
			Pose string `json:"pose"`
		} `json:"mood"`
	} `json:"buddy"` // nil: it is still an egg
	Lines []struct {
		At   int64 `json:"at"`
		Text short `json:"text"`
	} `json:"lines"`
	Sheets struct {
		Buddy string `json:"buddy"`
		Peek  string `json:"peek"`
		Egg   string `json:"egg"`
	} `json:"sheets"`
}

// short is a text of the server's of which no more is taken than anybody reads.
type short string

func (s *short) UnmarshalJSON(b []byte) error {
	var all string
	err := json.Unmarshal(b, &all)
	n := 0
	for i := range all {
		if n++; n > shortMost {
			all = strings.Clone(all[:i])
			break
		}
	}
	*s = short(all)
	return err
}

// pair are the pictures of it: all of it, and looking over an edge. Each is the
// last one that was wanted, which can be of a pose it had before.
type pair struct{ stands, looks *pictures }

// buddy is what the console has of it.
type buddy struct {
	hidden  bool // HUGINN_BUDDY=0
	off     bool // hidden, or this terminal has not the colours for it: nobody asks for it
	still   bool // HUGINN_REDUCED_MOTION
	profile termenv.Profile
	album   album

	rate     int           // bytes a second
	movesFor time.Duration // after a key

	view  *buddyView // nil: nothing is known of one
	none  bool       // this server has none
	shown pair
	next  *pair    // shown once it has done what it is doing
	stood standing // the picture that was there last, and where
	other bool     // goes back and forth with each new one

	once  bool // it answers a touch, with a clip that is played to its end
	at    int  // the step it is at
	ticks bool // the next step is on its way,
	run   int  // under this number: one with another is old
	drawn drawn
	free  time.Time // the line has enough to do with what is drawn until then

	asked, heard int  // requests are numbered: no answer takes the place of a later one's
	asking, owed bool // one look at a time, and one more after it for what came meanwhile
	petting      bool
	petAt        time.Time

	fetching bool   // a sheet is on its way
	tried    wanted // the last one asked for since the last look: not again before the next
}

// wanted is a sheet of the server's: what it is of, and the key it has there.
type wanted struct{ of, key string }

// buddyMsg is an answer of the server's about its buddy.
type buddyMsg struct {
	n    int
	pet  bool // to a touch
	view buddyView
	err  error
}

// sheetMsg is the sheet that was asked for, or a newer one if it has changed its pose since. Nil: it cannot be had just now.
type sheetMsg struct {
	wanted
	p *pictures
}

type buddyStep struct{ run, at int }

// standing is a picture in its place.
type standing struct {
	p       *pictures
	x, feet int
}

// drawn is what the terminal has of it: this figure, there.
type drawn struct {
	scr screen
	standing
	figure figure
}

// later sends msg after d, and timeNow is the time (seams: the tests have both in their hands).
var (
	later = func(d time.Duration, msg tea.Msg) tea.Cmd {
		return tea.Tick(d, func(time.Time) tea.Msg { return msg })
	}
	timeNow = time.Now
)

// newBuddy: in 7-bit, without colours or with 16 of them it is not there at all.
// In the wrong colours it would be somebody else. Nor is it where the locale has
// signs two columns wide that are one elsewhere: its blocks are among them.
func newBuddy(t theme) buddy {
	b := buddy{
		hidden: os.Getenv("HUGINN_BUDDY") == "0", still: os.Getenv("HUGINN_REDUCED_MOTION") != "",
		profile: lipgloss.ColorProfile(), album: album{held: map[wanted]*pictures{}},
		rate: rateHere, movesFor: movesHere,
	}
	if os.Getenv("SSH_CONNECTION") != "" || os.Getenv("SSH_TTY") != "" {
		b.rate, b.movesFor = rateSSH, movesSSH
	}
	enough := b.profile == termenv.TrueColor || b.profile == termenv.ANSI256
	b.off = b.hidden || t.ascii || !enough || os.Getenv("NO_COLOR") != "" || runewidth.DefaultCondition.EastAsianWidth
	return b
}

// ---- what is asked of the server -------------------------------------------------

func (b *backend) buddy(ctx context.Context, here bool) (v buddyView, err error) {
	path := "/appd/v1/buddy"
	if here {
		path += "?client=terminal"
	}
	return v, b.get(ctx, path, &v)
}

func (b *backend) petBuddy(ctx context.Context) (v buddyView, err error) {
	return v, b.do(ctx, http.MethodPost, "/appd/v1/buddy/pet", struct{}{}, &v)
}

// album holds the pictures this console has seen: it goes back and forth between a few poses all day.
type album struct {
	held   map[wanted]*pictures
	order  []wanted // the oldest first
	weight int
}

func (a *album) keep(of string, p *pictures) {
	w := wanted{of, p.key}
	if a.held[w] != nil {
		return
	}
	a.held[w], a.order, a.weight = p, append(a.order, w), a.weight+p.weight
	for len(a.order) > sheetsKept || a.weight > albumMost {
		a.weight -= a.held[a.order[0]].weight
		delete(a.held, a.order[0])
		a.order = a.order[1:]
	}
}

// isHere: a key was pressed in the last two minutes. The console was opened by one.
func (m *model) isHere() bool { return time.Since(m.keyAt) < hereFor }

// askBuddy looks at it. It goes with the loads of the lists.
func (m *model) askBuddy() tea.Cmd {
	b := &m.buddy
	if b.off {
		return nil
	}
	if b.asking {
		b.owed = true
		return nil
	}
	b.asking = true
	be, here := m.b, m.isHere() && m.isSeen()
	return m.hear(false, func(ctx context.Context) (buddyView, error) { return be.buddy(ctx, here) })
}

// hear asks the server something about its buddy.
func (m *model) hear(pet bool, ask func(context.Context) (buddyView, error)) tea.Cmd {
	b := &m.buddy
	b.asked++
	n := b.asked
	return func() tea.Msg {
		ctx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
		defer cancel()
		view, err := ask(ctx)
		return buddyMsg{n: n, pet: pet, view: view, err: err}
	}
}

func (m *model) onBuddy(msg buddyMsg) tea.Cmd {
	b := &m.buddy
	if msg.pet {
		b.petting = false
	} else {
		b.asking = false
	}
	var e *apiError
	status, why := 0, "the server did not answer"
	if errors.As(msg.err, &e) {
		status, why = e.Status, e.Msg
	}
	none := !msg.pet && status == http.StatusNotFound
	switch {
	case msg.pet && msg.err != nil:
		m.say(why, false)
		b.owed = b.owed || status == http.StatusConflict // something is over, or has begun, that is not known here yet
	case msg.err != nil && !none: // the last picture stays
	case msg.n < b.heard:
	case none:
		b.heard, b.none, b.view = msg.n, true, nil
		b.show(pair{})
	default:
		if msg.view.Buddy != nil {
			msg.view.Buddy.Name = short(ansi.Truncate(oneLine(string(msg.view.Buddy.Name)), nameMost, "…"))
		}
		hatched := b.view != nil && (b.view.Buddy == nil) != (msg.view.Buddy == nil)
		b.heard, b.none, b.view, b.tried = msg.n, false, &msg.view, wanted{}
		b.shows(hatched)
	}
	if b.owed && !b.asking {
		b.owed = false
		return m.askBuddy()
	}
	return nil
}

// stands and looks are the sheets of it as it is now.
func (v *buddyView) stands() wanted {
	if v.Buddy == nil {
		return wanted{"egg", v.Sheets.Egg}
	}
	return wanted{"buddy", v.Sheets.Buddy}
}

func (v *buddyView) looks() wanted { return wanted{"peek", v.Sheets.Peek} }

// shows has the pictures of it as it is now on the screen. One that is not here
// yet leaves the last one there, but not that of an egg that has hatched.
func (b *buddy) shows(hatched bool) {
	is := b.shown
	if b.next != nil {
		is = *b.next
	}
	if hatched {
		is = pair{}
	}
	if p := b.album.held[b.view.stands()]; p != nil {
		is.stands = p
	}
	if p := b.album.held[b.view.looks()]; p != nil || b.view.Sheets.Peek == "" {
		is.looks = p
	}
	b.show(is)
}

// lacks fetches the picture that has a place on the screen, this one, and is not
// here yet. One that would not be seen is not asked for.
func (m *model) lacks(pl place) tea.Cmd {
	b := &m.buddy
	w := b.view.stands()
	if pl.looks {
		w = b.view.looks()
	}
	if b.fetching || w.key == "" || pl.isHere() && w.key == pl.p.key || w == b.tried {
		return nil
	}
	b.fetching, b.tried = true, w
	be, profile := m.b, b.profile
	return func() tea.Msg {
		ctx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
		defer cancel()
		var s sheet
		if be.get(ctx, "/appd/v1/buddy/sheet?of="+w.of, &s) != nil {
			return sheetMsg{wanted: w}
		}
		return sheetMsg{w, newPictures(s, profile)}
	}
}

func (m *model) onSheet(msg sheetMsg) {
	b := &m.buddy
	b.fetching = false
	if msg.p == nil || len(msg.p.reach[clipNow])+len(msg.p.reach[clipEgg]) == 0 {
		return
	}
	b.album.keep(msg.of, msg.p)
	if b.view == nil {
		return
	}
	// It may have changed its pose since the look: what comes is newer then, under its own key.
	switch msg.wanted {
	case b.view.stands():
		b.view.Sheets.Buddy, b.view.Sheets.Egg = msg.p.key, msg.p.key
	case b.view.looks():
		b.view.Sheets.Peek = msg.p.key
	}
	b.shows(false)
}

// ---- what it does ----------------------------------------------------------------

// show has these pictures on the screen: at once, or when it has answered a touch.
func (b *buddy) show(p pair) {
	if b.once {
		b.next = &p
	} else if b.shown != p {
		b.shown, b.at, b.ticks = p, 0, false
	}
}

// rests has it begin again with what it does all the time. True: with other pictures.
func (b *buddy) rests() bool {
	b.once, b.at = false, 0
	if b.next == nil {
		return false
	}
	b.shown, b.next = *b.next, nil
	return true
}

// steps are those of what it is doing at this place. Its answer to a touch is
// its hop; over an edge it has none, and does a step or two instead.
func (b *buddy) steps(pl place) []step {
	clip := pl.p.clips[pl.clip]
	if !b.once {
		return clip
	}
	for _, name := range []string{clipWalk, clipPetted} {
		if c := pl.p.clips[name]; len(c) > 0 {
			clip = c
		}
	}
	if b.still && len(clip) > 0 {
		one := clip[0]
		for _, st := range clip[1:] {
			one.long += st.long
		}
		return []step{one}
	}
	return clip
}

// isWatched: a key was pressed so lately that it moves.
func (m *model) isWatched() bool { return time.Since(m.keyAt) < m.buddy.movesFor }

// stirs is what comes of whatever has just happened: the picture that is missing
// on the screen is fetched, and the next step comes, while it is there to be seen
// and somebody is here. Otherwise it stands still, and nothing waits.
func (m *model) stirs() tea.Cmd {
	b := &m.buddy
	if b.view == nil {
		return nil
	}
	pl, ok := m.spot()
	due := !b.ticks || b.drawn.scr != m.scr
	over := !ok || !pl.isHere() || !m.isWatched() || b.once && b.at >= len(b.steps(pl))
	if due && over && b.rests() {
		pl, ok = m.spot()
	}
	if !ok {
		b.drawn = drawn{}
		return nil
	}
	if pl.isHere() && pl.standing() != b.stood {
		b.stood, b.other = pl.standing(), b.stood != standing{} && !b.other
	}
	if !due || !pl.isHere() || !m.isWatched() {
		return m.lacks(pl)
	}
	return tea.Batch(m.lacks(pl), m.moves(pl))
}

// moves has the next step come. What it writes takes the line some time, by its
// rate. A step that would come before there is time for it is left out, and time
// goes on: the next one there is time for comes just when it would have come anyway.
func (m *model) moves(pl place) tea.Cmd {
	b := &m.buddy
	steps := b.steps(pl)
	if !b.once && (b.still || len(steps) < 2) || len(steps) == 0 {
		return nil
	}
	b.at %= len(steps)
	is := drawn{m.scr, pl.standing(), pl.p.figure(steps[b.at])}
	now, takes := timeNow(), b.takes(is, m.h)
	if b.free.Before(now) {
		b.free = now
	}
	b.free, b.drawn = b.free.Add(takes), is
	// Keys can have more of it written than there is time for. That does not add up: it would stand still long after them.
	if most := now.Add(max(takes, aheadMost)); b.free.After(most) {
		b.free = most
	}

	wait, at := steps[b.at].long, b.at+1
	for ; !b.once || at < len(steps); at++ {
		st, behind := steps[at%len(steps)], b.free.Sub(now.Add(wait))
		if behind <= 0 {
			break
		}
		if behind < aheadMost { // it may be a small one
			if is.figure = pl.p.figure(st); behind+b.takes(is, m.h) <= aheadMost {
				break
			}
		}
		wait += st.long
	}
	b.ticks = true
	b.run++
	return later(wait, buddyStep{b.run, at})
}

// takes is how long the line is busy when the buddy is drawn so.
func (b *buddy) takes(is drawn, rows int) time.Duration {
	was := b.drawn
	if was.scr != is.scr || was.standing != is.standing {
		was.figure = nil
	}
	return time.Duration(is.figure.bytes(was.figure, is.x, rows)) * time.Second / time.Duration(b.rate)
}

func (b *buddy) onStep(msg buddyStep) {
	if msg.run == b.run {
		b.ticks, b.at = false, msg.at
	}
}

// isHome: it is not an egg, and not on a journey.
func (v *buddyView) isHome() bool { return v.Buddy != nil && v.Buddy.Mood.Pose != poseAway }

// canPet: it is there.
func (m *model) canPet() bool {
	_, ok := m.buddyPlace()
	return ok && m.buddy.view.isHome()
}

// canPetSomewhere: one of its screens has a place for it, for the help.
func (m *model) canPetSomewhere() bool {
	was := m.scr
	defer func() { m.scr = was }()
	for _, m.scr = range []screen{scrHome, scrSessions} {
		if _, ok := m.spot(); ok && m.buddy.view != nil && m.buddy.view.isHome() {
			return true
		}
	}
	return false
}

// pet: it answers at once, every time. The server is told once in a while, and
// not again before it has answered.
func (m *model) pet() tea.Cmd {
	b := &m.buddy
	b.once, b.at, b.ticks = true, 0, false
	if b.petting || time.Since(b.petAt) < petEvery {
		return nil
	}
	b.petting, b.petAt = true, time.Now()
	return m.hear(true, m.b.petBuddy)
}

// ---- where it is -----------------------------------------------------------------

// isItsScreen: it can be on this one.
func (m *model) isItsScreen() bool {
	return !m.buddy.off && m.loaded && m.data.coreErr == nil && m.pal == nil &&
		(m.scr == scrHome || m.scr == scrSessions) && m.w >= minW && m.h >= minH
}

// buddyPlace is where it is on the screen as that is now. False: it is not there.
func (m *model) buddyPlace() (place, bool) {
	pl, ok := m.spot()
	return pl, ok && pl.isHere()
}

// spot is where there is room for it, whether its picture is here yet or not.
func (m *model) spot() (place, bool) {
	if !m.isItsScreen() {
		return place{}, false
	}
	return m.spotIn(endsOf(strings.Split(m.text(), "\n")))
}

// spotIn is that on a screen whose lines end at these columns. Its feet go on the
// last row above the line of keys, which is the first of the footer.
func (m *model) spotIn(ends []int) (place, bool) {
	stands, looks := m.buddy.sizes()
	return placeOf(ends, m.w, len(ends)-lipgloss.Height(m.foot()), stands, looks)
}

// sizes are its two pictures, standing and looking over an edge, or about how large
// they will be. They are the same but for the feet: when it looks over an edge it
// has up to four rows less. So one of them tells the size of the other.
//
// With neither here it is a guess by its stage, high for the one that stands and low
// for the other: where there may be room for that only, that is fetched first, and
// tells the rest. Nil: it never looks over an edge. An egg does not, nor does the
// sign of a journey, and for those the guess is low.
func (b *buddy) sizes() (stands, looks *pictures) {
	v, wide, tall, low := b.view, 25, 16, 8
	switch {
	case v == nil:
	case v.Buddy == nil: // an egg
		wide = 20
	case v.Buddy.Stage == "hatchling":
		wide, tall, low = 18, 13, 7
	case v.Buddy.Stage == "fledgling":
		wide, tall, low = 22, 14, 8
	}
	stands, looks = b.shown.stands, b.shown.looks
	if v != nil && v.Sheets.Peek == "" {
		looks, tall = nil, 10
	} else if looks == nil && stands != nil {
		looks = stands.withFeet(-4)
	} else if looks == nil {
		looks = outlined(wide, low)
	}
	if stands == nil && b.shown.looks != nil {
		stands = b.shown.looks.withFeet(4)
	} else if stands == nil {
		stands = outlined(wide, tall)
	}
	return stands, looks
}

// isSeen: it is on the screen. Before the first look at it: there is room for one.
func (m *model) isSeen() bool {
	pl, ok := m.spot()
	return ok && (m.buddy.view == nil || pl.isHere())
}

// withBuddy is the screen with the buddy on it, where that leaves room for it.
func (m *model) withBuddy(screen string) string {
	b := &m.buddy
	if b.view == nil || !m.isItsScreen() {
		return screen
	}
	lines := strings.Split(screen, "\n")
	ends := endsOf(lines)
	pl, ok := m.spotIn(ends)
	if !ok || !pl.isHere() {
		return screen
	}
	pl.other = b.other
	var f figure
	if steps := b.steps(pl); len(steps) > 0 {
		f = pl.p.figure(steps[b.at%len(steps)])
	}
	lines = pl.paint(lines, f, pl.over(b.words(), ends, m.w), m.t.dim, m.w)
	if b.view.isHome() && m.input == nil && m.filtering == nil {
		m.named(lines, ends, pl)
	}
	return strings.Join(lines, "\n")
}

// words are what stands over it: what it said last, for as long as the apps show that, or that the egg can hatch.
func (b *buddy) words() string {
	v := b.view
	switch n := len(v.Lines); {
	case v.Buddy == nil && v.CanHatch:
		return "An egg is waiting.\nIt can hatch in the app."
	case v.Buddy == nil:
		return "An egg is waiting."
	case v.Buddy.Mood.Pose != poseAway && n > 0 && time.Since(time.UnixMilli(v.Lines[n-1].At)) < saidFor:
		return oneLine(ansi.Truncate(string(v.Lines[n-1].Text), 400, "")) // more than there is room for
	}
	return ""
}

// named puts its name and the key for petting it under its feet: in the line of
// keys, or in the one below where that is full.
func (m *model) named(lines []string, ends []int, pl place) {
	hint := m.t.key.Render("p") + " " + m.t.dim.Render(m.buddy.petWords())
	w := lipgloss.Width(hint)
	left, right := pl.sides()
	for y := len(lines) - lipgloss.Height(m.foot()) + 1; y < len(lines); y++ {
		from, _ := room(ends, y, y)
		if x := max(from, min(pl.x+(left+right-w)/2, m.w-margin-w)); x+w <= m.w-margin {
			lines[y] = pad(lines[y], x) + hint
			return
		}
	}
}

func (b *buddy) petWords() string {
	if name := b.view.Buddy.Name; name != "" {
		return "pet " + string(name)
	}
	return "pet it"
}
