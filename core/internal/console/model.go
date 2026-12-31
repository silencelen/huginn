package console

import (
	"context"
	"errors"
	"fmt"
	"os"
	"os/exec"
	"slices"
	"sort"
	"strings"
	"sync"
	"time"

	"github.com/charmbracelet/bubbles/cursor"
	"github.com/charmbracelet/bubbles/textinput"
	tea "github.com/charmbracelet/bubbletea"
	"github.com/charmbracelet/lipgloss"
	"github.com/charmbracelet/x/ansi"
)

// Options is what the core binary hands the console.
type Options struct {
	Socket  string // the core's socket
	Proto   string // the core protocol version
	Version string // this binary's version
	Binary  string // this binary, for `huginn core …` children
	Home    string

	ground ground // the terminal's background, asked by Run
}

// The minimum supported terminal: below it the console says so and offers the verbs.
const minW, minH = 60, 18

type screen int

const (
	scrHome screen = iota
	scrSessions
	scrChats
	scrProjects
	scrRounds
	scrDevices
	scrUsage
	scrArchive
	scrSettings
	scrCore
	scrHelp
	scrChat    // one conversation (from chats or a round)
	scrProject // one project's dashboard
	scrAsk     // what one session asks (ask.go)
)

type section struct {
	scr   screen
	key   string
	name  string
	verb  string // the one-shot command that does the same
	ready bool   // built in this release
}

// sections, in the design's stable numbering (docs/design/console.md §5).
var sections = []section{
	{scrSessions, "1", "sessions", "huginn ls", true},
	{scrChats, "2", "chats", "the desktop or phone app", true},
	{scrProjects, "3", "projects", "huginn projects", true},
	{scrRounds, "4", "rounds", "huginn rounds", true},
	{scrDevices, "5", "devices", "huginn devices", true},
	{scrUsage, "6", "usage", "huginn headroom", true},
	{scrArchive, "7", "archive", "huginn archive", true},
	{scrSettings, "8", "settings", "huginn core status", true},
	{scrCore, "9", "core", "huginn core status", true},
}

func sectionFor(s screen) section {
	for _, x := range sections {
		if x.scr == s {
			return x
		}
	}
	switch s {
	case scrChat:
		return section{scr: s, name: "chat", verb: "the desktop or phone app", ready: true}
	case scrProject:
		return section{scr: s, name: "project", verb: "huginn projects show <name>", ready: true}
	case scrAsk:
		return section{scr: s, name: "question", verb: "huginn <session>, and answer it there", ready: true}
	}
	return section{scr: s, name: "help", verb: "huginn help", ready: true}
}

// ---- messages -----------------------------------------------------------------

type fetched struct {
	core     coreStatus
	coreErr  error
	st       appdStatus
	sessions []session
	devices  []device
	hr       headroom
	lists    lists
	bad      map[screen]error // what could not be loaded this time (loader)
	appdErr  error
	gen      int
	// live: a watch change's reload (fetchLive), which leaves core and st as
	// they were.
	live bool
}

type changed struct{}
type linkState struct{ live bool }
type done struct {
	text    string
	err     error
	refetch bool
	again   *prompt // the question whose answer was refused: it is asked again
	left    *left   // it was an attach
}

// left is a session that was attached to until just now. If the next list has
// it, somebody has detached from it: that is as good as a key. If not, the
// attach has ended with the session, and there may be nobody.
type left struct {
	name string
	born int64 // when it was created, if that is known: one of the same name can have come since
	at   time.Time
	gen  int // of the last list asked for before that
}

func (l *left) in(all []session) bool {
	return slices.ContainsFunc(all, func(s session) bool { return s.Name == l.name && (l.born == 0 || s.CreatedAt == l.born) })
}

type tick struct{}

// ---- model --------------------------------------------------------------------

type model struct {
	o   Options
	b   *backend
	t   theme
	ctx context.Context

	w, h  int
	scr   screen
	stack []screen

	data    fetched
	loaded  bool
	fetchAt time.Time // the last FULL load (fetch); the tick reloads after a minute
	gen     int
	live    bool
	events  chan tea.Msg

	bad   map[screen]error     // what the newest load could not get, by the page that shows it
	okAt  map[screen]time.Time // when that last came
	drops int                  // how often the change signal has failed since it last spoke

	// One watch reload at a time: a change while one is on its way is owed
	// one more after it, never one each (fetchLive).
	liveBusy, liveOwed bool
	fullGen            int // the gen of the newest full load (fetch)
	fullBack           int // and of the newest one that has come back
	listGen            int // that of the lists on the screen

	cur map[screen]int // cursor per screen, kept across refetches

	chat    chatState
	follows int // numbers each follow of a chat's events (chatState.gen)
	proj    projState
	q       asking           // the question on screen (ask.go)
	asks    map[string]asked // what the sessions that need their person ask, by session
	settled map[string]bool  // questions answered here, by id: a list read just before still has them
	unsure  map[string]bool  // an answer to it was sent, and no reply came

	asksBusy, asksOwed bool          // as liveBusy and liveOwed (loadAsks)
	beating            bool          // a beat is on its way (seen.go)
	turn               time.Duration // writeFor; nothing where a test has no renderer
	frames             *tea.Frames   // which of them the terminal has; nil where a test has no program

	filter    map[screen]string // kept `/` filters, per screen
	filtering *textinput.Model  // the `/` field while it has focus
	pal       *palette          // the `:` palette while open

	keyAt time.Time // when somebody last pressed a key
	left  *left
	buddy buddy

	input   *prompt
	replied *prompt // the one that was submitted last
	flash   string
	flashOK bool
	flashAt time.Time
}

// prompt is a one-line question at the bottom of the screen.
type prompt struct {
	label  string
	ti     textinput.Model
	submit func(string) tea.Cmd
	// must, when set, is the exact text the answer has to be (typed confirmation).
	must string
	// check, when set, says what is wrong with an answer. The question stays,
	// with what was typed, until it is right.
	check func(string) string
	note  string // a line above the question
	err   string // why the last answer was not taken
	scr   screen // where it was asked
	about string // the id of the request it answers (ask.go)
}

func newModel(ctx context.Context, o Options) *model {
	t := newTheme(o.ground)
	return &model{
		o: o, b: newBackend(o.Socket, o.Proto), t: t, ctx: ctx,
		cur: map[screen]int{}, events: make(chan tea.Msg, 16), filter: map[screen]string{},
		bad: map[screen]error{}, okAt: map[screen]time.Time{}, settled: map[string]bool{}, unsure: map[string]bool{},
		asks: map[string]asked{}, turn: writeFor,
		keyAt: time.Now(), buddy: newBuddy(t),
	}
}

func (m *model) Init() tea.Cmd {
	go m.follow()
	return tea.Batch(m.fetch(), m.next(), tea.SetWindowTitle("huginn"), every())
}

func every() tea.Cmd { return tea.Tick(30*time.Second, func(time.Time) tea.Msg { return tick{} }) }

// follow keeps appd's change signal open through the core, reconnecting every
// 3 s like the desktop, and turns each change into a refetch.
func (m *model) follow() {
	for m.ctx.Err() == nil {
		err := m.b.watch(m.ctx, func() {
			select {
			case m.events <- changed{}:
			default:
			}
		})
		_ = err
		select {
		case m.events <- linkState{live: false}:
		default:
		}
		select {
		case <-m.ctx.Done():
			return
		case <-time.After(3 * time.Second):
		}
	}
}

func (m *model) next() tea.Cmd {
	return func() tea.Msg {
		select {
		case msg := <-m.events:
			return msg
		case <-m.ctx.Done():
			return nil
		}
	}
}

// loader gets lists in parallel, and keeps for each page why it has none.
type loader struct {
	f  *fetched
	wg sync.WaitGroup
	mu sync.Mutex
}

func (l *loader) get(s screen, fn func() error) {
	l.wg.Add(1)
	go func() {
		defer l.wg.Done()
		if err := fn(); err != nil {
			l.mu.Lock()
			defer l.mu.Unlock()
			l.f.bad[s] = err
			switch s {
			case scrCore, scrSessions, scrDevices, scrUsage:
				if l.f.appdErr == nil {
					l.f.appdErr = err
				}
			}
		}
	}()
}

// lists gets what a change on the server can have moved.
func (l *loader) lists(ctx context.Context, b *backend) {
	f := l.f
	l.get(scrSessions, func() (err error) { f.sessions, err = b.sessions(ctx); return err })
	l.get(scrDevices, func() (err error) { f.devices, err = b.devices(ctx); return err })
	l.get(scrUsage, func() (err error) { f.hr, err = b.headroom(ctx); return err })
	l.get(scrChats, func() (err error) { f.lists.chats, err = b.chats(ctx); return err })
	l.get(scrProjects, func() (err error) { f.lists.projects, err = b.projects(ctx); return err })
	l.get(scrRounds, func() (err error) { f.lists.rounds, err = b.rounds(ctx); return err })
	l.get(scrArchive, func() (err error) { f.lists.archive, err = b.archive(ctx); return err })
}

// fetch loads everything the screens show, in parallel; a generation number
// keeps a late answer from overwriting a newer one.
func (m *model) fetch() tea.Cmd {
	m.gen++
	gen := m.gen
	m.fullGen = gen
	b := m.b
	return func() tea.Msg {
		ctx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
		defer cancel()
		f := fetched{gen: gen, bad: map[screen]error{}}
		f.core, f.coreErr = b.coreStatus(ctx)
		if f.coreErr != nil {
			return f
		}
		l := loader{f: &f}
		l.get(scrCore, func() (err error) { f.st, err = b.appdStatus(ctx); return err })
		l.lists(ctx, b)
		l.wg.Wait()
		return f
	}
}

// fetchLive is what a watch change reloads: the lists the change can have
// moved (sessions and chats are its digest; projects, rounds, the archive,
// devices and usage move with them), not huginn core's status or appd's
// /v1/status.
//
// ⚠ A WATCH CHANGE IS NOT A REASON TO ASK FOR EVERYTHING. Every change used to
// run fetch: nine requests, among them /v1/status, which runs df and tmux on
// the host every time and was the slowest call the console made. A
// busy host changes every few seconds, so an open console asked for it a few
// times a minute, all day; what it shows from it (host, load, uptime, disk,
// the usage summary) is reloaded by the minute tick, by r and after an action.
// And while one reload is on its way, more changes are owed ONE reload after
// it, not one each (liveBusy, liveOwed).
func (m *model) fetchLive() tea.Cmd {
	m.gen++
	gen := m.gen
	b := m.b
	m.liveBusy = true
	return func() tea.Msg {
		ctx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
		defer cancel()
		f := fetched{gen: gen, live: true, bad: map[screen]error{}}
		l := loader{f: &f}
		l.lists(ctx, b)
		l.wg.Wait()
		return f
	}
}

// say puts text on the footer. It is often an error's own words, which can
// carry the server's, so it is cleaned again here.
func (m *model) say(text string, ok bool) {
	m.flash, m.flashOK, m.flashAt = clean(text), ok, time.Now()
}

func (m *model) act(fn func(ctx context.Context) (string, error)) tea.Cmd {
	return func() tea.Msg {
		ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
		defer cancel()
		text, err := fn(ctx)
		return done{text: text, err: err, refetch: true}
	}
}

func (m *model) open(s screen) {
	if s == m.scr {
		return
	}
	m.stack = append(m.stack, m.scr)
	m.scr = s
}

func (m *model) back() bool {
	if len(m.stack) == 0 {
		return false
	}
	if m.scr == scrChat {
		m.stopFollow() // the run itself goes on on the host
	}
	if m.scr == scrAsk {
		m.q = asking{}
	}
	m.scr = m.stack[len(m.stack)-1]
	m.stack = m.stack[:len(m.stack)-1]
	return true
}

func (m *model) Update(msg tea.Msg) (tea.Model, tea.Cmd) {
	m.q.passes(m.turn, m.frames)
	if _, ok := msg.(tea.KeyMsg); ok {
		m.keyAt = time.Now()
	}
	_, cmd := m.update(msg)
	return m, tea.Batch(cmd, m.stirs(), m.beats(msg))
}

func (m *model) update(msg tea.Msg) (tea.Model, tea.Cmd) {
	switch msg := msg.(type) {
	case tea.WindowSizeMsg:
		m.w, m.h = msg.Width, msg.Height
		return m, nil
	case fetched:
		// Whether this has the sessions as they are now, not the last ones kept.
		heard := msg.coreErr == nil && msg.bad[scrSessions] == nil && msg.sessions != nil
		if !msg.live {
			m.fullBack = max(m.fullBack, msg.gen)
		}
		// The newest full load can have been overtaken by watch reloads.
		full := !msg.live && msg.gen >= m.fullGen
		switch {
		case msg.gen == m.gen || !m.loaded || full && msg.gen > m.listGen:
			// ⚠ A cursor stays on its ROW, not its index: a refetch reorders the
			// lists (chats and the archive newest first, sessions by state), and an
			// index kept across one put x (delete, forget) on another row.
			was := m.selectedKeys()
			m.listGen = msg.gen
			m.keep(&msg)
			if msg.live {
				// The core's status and appd's are the last full load's.
				msg.core, msg.coreErr, msg.st = m.data.core, m.data.coreErr, m.data.st
				m.data, m.loaded = msg, true
			} else {
				m.data, m.loaded, m.fetchAt = msg, true, time.Now()
			}
			m.reselect(was)
			if msg.coreErr == nil && msg.appdErr == nil {
				m.live = true
			}
		case full:
			// Their lists are here and newer, its statuses are still the newest
			// there are.
			m.keepStatus(&msg)
			m.data.core, m.data.coreErr, m.data.st, m.fetchAt = msg.core, msg.coreErr, msg.st, time.Now()
		}
		if msg.live {
			m.liveBusy = false
		}
		if l := m.left; l != nil && msg.gen > l.gen && heard {
			if m.left = nil; l.in(msg.sessions) && l.at.After(m.keyAt) {
				m.keyAt = l.at
			}
		}
		var next, look, ask tea.Cmd
		if heard {
			ask = m.loadAsks()
		}
		if m.liveOwed && !m.liveBusy && m.loaded {
			m.liveOwed = false
			next = m.fetchLive()
		}
		if msg.coreErr == nil && !(msg.live && m.buddy.none) {
			look = m.askBuddy()
		}
		return m, tea.Batch(next, look, ask)
	case allAsked:
		return m, m.onAllAsked(msg)
	case beat:
		return m, nil
	case buddyMsg:
		return m, m.onBuddy(msg)
	case sheetMsg:
		m.onSheet(msg)
		return m, nil
	case buddyStep:
		m.buddy.onStep(msg)
		return m, nil
	case askTick:
		return m, m.onAskTick(msg)
	case askLoaded:
		return m, m.onAsked(msg)
	case answered:
		return m, m.onAnswered(msg)
	case changed:
		back := m.drops > 0 || m.down()
		m.live, m.drops = true, 0
		switch {
		case m.loaded && (m.data.coreErr != nil || back) && m.fullBack >= m.fullGen:
			// The core or the server answers again (the change came through
			// both): everything, also what only a full load has, the server's
			// name and its status. One at a time: a server that is slower than
			// its own changes would never be done with the newest.
			return m, tea.Batch(m.fetch(), m.next())
		case m.liveBusy || !m.loaded:
			m.liveOwed = true // once the reload on its way (or the first load) lands
			return m, m.next()
		}
		return m, tea.Batch(m.fetchLive(), m.next())
	case linkState:
		m.live = msg.live
		if msg.live {
			return m, m.next()
		}
		// Once is a dropped stream, which is back in three seconds. Twice is a
		// server that does not answer: the pages ask, so that they can say so.
		if m.drops++; m.drops == 2 && m.loaded && !m.down() {
			return m, tea.Batch(m.fetch(), m.next())
		}
		return m, m.next()
	case tick:
		if m.flash != "" && time.Since(m.flashAt) > 8*time.Second {
			m.flash = ""
		}
		var cmd tea.Cmd
		if m.data.coreErr != nil || m.down() || time.Since(m.fetchAt) > time.Minute {
			cmd = m.fetch()
		}
		return m, tea.Batch(cmd, every())
	case done:
		if msg.left != nil {
			m.left = msg.left
			m.left.at, m.left.gen = time.Now(), m.gen
			m.q.anew() // the session had the terminal
		}
		if p := msg.again; msg.err != nil && p != nil && m.input == nil && m.scr == p.scr {
			p.err = clean(msg.err.Error())
			m.input = p // with what was typed
		} else if msg.err != nil {
			m.say(msg.err.Error(), false)
		} else if msg.text != "" {
			m.say(msg.text, true)
		}
		if msg.refetch {
			return m, m.fetch()
		}
		return m, nil
	case chatLoaded:
		m.chat.loading, m.chat.err = false, msg.err
		if msg.err == nil && msg.d.ID == m.chat.id {
			m.chat.d = msg.d
			m.chat.hist = nil
			m.chat.live.Reset()
			if msg.d.Running && !m.chat.busy {
				m.chat.busy = true
				return m, m.follow1()
			}
		}
		return m, nil
	case chatEvent:
		return m, tea.Batch(m.onChatEvent(msg), m.next())
	case openChatMsg:
		cmd := m.openChat(msg.id)
		if msg.compose {
			return m, tea.Batch(cmd, m.ask("say:", "", "", func(text string) tea.Cmd { return m.send(text) }))
		}
		return m, cmd
	case dashLoaded:
		if msg.id == m.proj.p.ID {
			m.proj.loading, m.proj.err, m.proj.members = false, msg.err, msg.members
		}
		return m, nil
	case revived:
		m.say(msg.text(), true)
		cmd := m.attachTo(msg.name, false)
		if cmd == nil { // it is there all the same
			m.say(msg.text()+". "+m.flash, false)
		}
		return m, tea.Batch(m.fetch(), cmd)
	case tea.KeyMsg:
		switch {
		case m.input != nil:
			return m, m.promptKey(msg)
		case m.pal != nil:
			return m, m.paletteKey(msg)
		case m.filtering != nil:
			return m, m.filterKey(msg)
		}
		return m, m.key(msg)
	}
	return m, nil
}

func (m *model) ask(label, value string, must string, submit func(string) tea.Cmd) tea.Cmd {
	ti := textinput.New()
	ti.Prompt = ""
	ti.SetValue(value)
	ti.CharLimit = 2000
	ti.Cursor.SetMode(cursor.CursorStatic)
	ti.Focus()
	m.input = &prompt{label: label, ti: ti, submit: submit, must: must, scr: m.scr}
	return nil
}

// askFor is ask for an answer that can be wrong: check says how, and note is
// what to know before typing.
func (m *model) askFor(label, value, note string, check func(string) string, submit func(string) tea.Cmd) tea.Cmd {
	m.ask(label, value, "", submit)
	m.input.note, m.input.check = note, check
	return nil
}

// actAgain is act for what a question at the bottom asked: when the server
// refuses it, the question comes back with the reason and what was typed.
func (m *model) actAgain(fn func(ctx context.Context) (string, error)) tea.Cmd {
	p, act := m.replied, m.act(fn)
	return func() tea.Msg {
		msg := act()
		if d, ok := msg.(done); ok && d.err != nil {
			d.again = p
			return d
		}
		return msg
	}
}

func (m *model) promptKey(k tea.KeyMsg) tea.Cmd {
	switch k.Type {
	case tea.KeyEsc, tea.KeyCtrlC:
		m.input = nil
		m.q.wait(calmFor)
		m.say("cancelled", true)
		return nil
	case tea.KeyEnter:
		p := m.input
		v := strings.TrimSpace(p.ti.Value())
		if p.check != nil {
			if p.err = p.check(v); p.err != "" {
				return nil
			}
		}
		m.input, m.replied, m.flash = nil, p, ""
		if p.must != "" && v != p.must {
			m.say("not done: type "+p.must+" exactly to confirm", false)
			return nil
		}
		if v == "" && p.must == "" {
			return nil
		}
		return p.submit(v)
	}
	var cmd tea.Cmd
	// From the first key on the part around the cursor is in view.
	m.input.ti.Width = m.entryRoom(m.input.label)
	m.input.ti, cmd = m.input.ti.Update(k)
	m.input.err = ""
	return cmd
}

func (m *model) key(k tea.KeyMsg) tea.Cmd {
	s := k.String()
	if m.scr == scrAsk && m.data.coreErr == nil {
		if cmd, taken := m.askKey(s); taken {
			return cmd
		}
	}
	switch s {
	case "ctrl+c", "q":
		return tea.Quit
	case "esc", "backspace", "h", "left":
		if s == "esc" && m.filter[m.scr] != "" {
			delete(m.filter, m.scr)
			m.cur[m.scr] = 0
			return nil
		}
		if !m.back() && s == "esc" {
			m.say("q quits", true)
		}
		return nil
	case "?":
		m.open(scrHelp)
		return nil
	case "r":
		if m.scr != scrSessions {
			m.say("refreshing"+m.t.more, true)
			return m.fetch()
		}
	case "ctrl+l":
		return tea.ClearScreen
	}
	if m.data.coreErr != nil && m.loaded {
		return m.gateKey(s)
	}
	switch s {
	case ":":
		return m.startPalette()
	case "/":
		return m.startFilter()
	}
	if s == "p" && m.canPet() {
		return m.pet()
	}
	for _, x := range sections {
		if s == x.key {
			m.stack = []screen{scrHome} // Escape goes back there, also from Home itself
			m.scr = x.scr
			return nil
		}
	}
	if m.scr == scrChat && s == "ctrl+x" {
		return m.chatKey(s)
	}
	switch m.scr {
	case scrHome:
		return m.homeKey(s)
	case scrChats:
		return m.chatsKey(s)
	case scrChat:
		return m.chatKey(s)
	case scrProjects:
		return m.projectsKey(s)
	case scrProject:
		return m.projectKey(s)
	case scrRounds:
		return m.roundsKey(s)
	case scrArchive:
		return m.archiveKey(s)
	case scrSessions:
		return m.sessionsKey(s)
	case scrDevices:
		return m.devicesKey(s)
	case scrCore:
		return m.coreKey(s)
	}
	m.move(s, 0)
	return nil
}

// move handles list navigation for the current screen over n rows.
func (m *model) move(s string, n int) {
	c := m.cur[m.scr]
	switch s {
	case "up", "k":
		c--
	case "down", "j":
		c++
	case "pgup":
		c -= 10
	case "pgdown":
		c += 10
	case "home", "g":
		c = 0
	case "end", "G":
		c = n - 1
	}
	if c >= n {
		c = n - 1
	}
	if c < 0 {
		c = 0
	}
	m.cur[m.scr] = c
}

// listScreens are the screens whose rows come from a fetch.
var listScreens = []screen{scrSessions, scrChats, scrProjects, scrRounds, scrArchive, scrDevices}

// rowKeys are the ids (names, for sessions) of screen s's rows, in the order
// it shows them.
func (m *model) rowKeys(s screen) []string {
	var keys []string
	switch s {
	case scrSessions:
		vis, _ := m.sessionRows()
		for _, x := range vis {
			keys = append(keys, x.Name)
		}
	case scrChats:
		for _, x := range m.chatRows() {
			keys = append(keys, x.ID)
		}
	case scrProjects:
		for _, x := range m.projectRows() {
			keys = append(keys, x.ID)
		}
	case scrRounds:
		for _, x := range m.roundRows() {
			keys = append(keys, x.ID)
		}
	case scrArchive:
		for _, x := range m.archiveRows() {
			keys = append(keys, x.ID)
		}
	case scrDevices:
		for _, x := range m.deviceRows() {
			keys = append(keys, x.ID)
		}
	}
	return keys
}

// selectedKeys: the key of the row each list's cursor is on.
func (m *model) selectedKeys() map[screen]string {
	sel := map[screen]string{}
	for _, s := range listScreens {
		if keys, c := m.rowKeys(s), m.cur[s]; c >= 0 && c < len(keys) {
			sel[s] = keys[c]
		}
	}
	return sel
}

// reselect puts each list's cursor back on the row it was on, wherever that
// row is now. A row that is gone leaves the cursor where it was.
func (m *model) reselect(sel map[screen]string) {
	for s, key := range sel {
		for i, k := range m.rowKeys(s) {
			if k == key {
				m.cur[s] = i
				break
			}
		}
	}
}

// ---- running children with the real terminal ------------------------------------

func (m *model) attachTo(name string, solo bool) tea.Cmd {
	if !hasSSHHost(m.o.Home, sshHost()) {
		m.say("attaching needs SSH to your server: run huginn setup ssh (or :setup ssh)", false)
		return nil
	}
	a, err := newAttach(sshHost(), name, solo)
	if err != nil {
		m.say(err.Error(), false)
		return nil
	}
	was := &left{name: name}
	for _, s := range m.data.sessions {
		if s.Name == name {
			was.born = s.CreatedAt
		}
	}
	m.q.anew()
	return tea.Exec(a, func(err error) tea.Msg {
		if errors.Is(err, errStopped) {
			return done{text: "stopped reconnecting to " + name, refetch: true, left: was}
		}
		if err != nil {
			return done{err: err, refetch: true}
		}
		return done{text: "back from " + name, refetch: true, left: was}
	})
}

// run hands the terminal to a `huginn …` child (core install, update) and
// returns when it exits, so its prompts (UAC, sudo) and output work as usual.
func (m *model) run(what string, args ...string) tea.Cmd {
	c := exec.Command(m.o.Binary, args...)
	return tea.ExecProcess(c, func(err error) tea.Msg {
		if err != nil {
			return done{err: fmt.Errorf("%s: %w", what, err), refetch: true}
		}
		return done{text: what + ": done", refetch: true}
	})
}

// startCore is `huginn core start`: the service, and on Windows a direct
// start when Task Scheduler holds the task back.
func startCore(bin string) error {
	out, err := exec.Command(bin, "core", "start").CombinedOutput()
	if err != nil {
		return errors.New(strings.TrimSpace(string(out)))
	}
	return nil
}

// ---- view ---------------------------------------------------------------------

func (m *model) View() string {
	m.q.next = shown{}
	s := m.withBuddy(m.text())
	m.q.drew()
	return s
}

// text is the screen in words: all of it but the buddy.
func (m *model) text() string { return m.t.plain(m.words()) }

func (m *model) words() string {
	if m.w == 0 {
		return ""
	}
	if m.w < minW || m.h < minH {
		return fmt.Sprintf("huginn: make this window at least %d × %d (it is %d × %d), or use the verbs: huginn help", minW, minH, m.w, m.h)
	}
	var body string
	notice := m.notice(m.scr)
	if notice != "" && m.loaded && m.data.coreErr == nil && m.pal == nil {
		was := m.t
		m.t = m.t.quiet()
		defer func() { m.t = was }()
	} else {
		notice = ""
	}
	switch {
	case !m.loaded:
		body = m.t.dim.Render("  connecting to huginn core" + m.t.more)
	case m.data.coreErr != nil:
		body = m.gateView()
	case m.pal != nil:
		body = m.paletteView()
	default:
		switch m.scr {
		case scrHome:
			body = m.homeView()
		case scrSessions:
			body = m.sessionsView()
		case scrDevices:
			body = m.devicesView()
		case scrUsage:
			body = m.usageView()
		case scrCore:
			body = m.coreView()
		case scrHelp:
			body = m.helpView()
		case scrChats:
			body = m.chatsView()
		case scrChat:
			body = m.chatView()
		case scrProjects:
			body = m.projectsView()
		case scrProject:
			body = m.projectView()
		case scrRounds:
			body = m.roundsView()
		case scrArchive:
			body = m.archiveView()
		case scrSettings:
			body = m.settingsView()
		case scrAsk:
			body = m.askView()
		default:
			body = m.laterView()
		}
	}
	if notice != "" { // in the empty row every page starts with
		body = "  " + m.t.err.Render(notice) + "\n" + strings.TrimPrefix(body, "\n")
	}
	head := clamp(m.header(), m.w)
	foot := m.foot()
	room := m.h - lipgloss.Height(head) - lipgloss.Height(foot)
	body = fit(body, m.w, room)
	return lipgloss.JoinVertical(lipgloss.Left, head, body, foot)
}

// foot is the footer, cut to the window: an error in it can be a whole page. A
// row stays for the screen.
func (m *model) foot() string {
	lines := strings.Split(clamp(m.footer(), m.w), "\n")
	most := max(m.h-lipgloss.Height(m.header())-1, 1)
	return strings.Join(lines[:min(len(lines), most)], "\n")
}

// fit pads or cuts body to exactly rows lines, each no wider than w.
func fit(body string, w, rows int) string {
	lines, rows := strings.Split(body, "\n"), max(rows, 0)
	if len(lines) > rows {
		lines = lines[:rows]
	}
	for len(lines) < rows {
		lines = append(lines, "")
	}
	for i, l := range lines {
		if lipgloss.Width(l) > w {
			lines[i] = truncate(l, w)
		}
	}
	return strings.Join(lines, "\n")
}

// clamp cuts every line of s to w cells.
func clamp(s string, w int) string {
	lines := strings.Split(s, "\n")
	for i, l := range lines {
		if lipgloss.Width(l) > w {
			lines[i] = truncate(l, w)
		}
	}
	return strings.Join(lines, "\n")
}

// truncate cuts s to w cells, and says so with its last one.
func truncate(s string, w int) string {
	if w < 1 {
		return ""
	}
	if lipgloss.Width(strings.TrimRight(ansi.Strip(s), " ")) <= w {
		return ansi.Truncate(s, w, "") // only empty cells go
	}
	return ansi.Truncate(s, w, "…")
}

func (m *model) header() string {
	t := m.t
	left := t.title.Render(raven1(m.attention()) + " huginn")
	crumb := ""
	if m.scr != scrHome {
		crumb = t.dim.Render("  ›  ") + t.text.Render(sectionFor(m.scr).name)
		if t.ascii {
			crumb = t.dim.Render("  >  ") + t.text.Render(sectionFor(m.scr).name)
		}
	}
	var bits []string
	if h := m.data.st.Host; h != "" {
		bits = append(bits, "host "+h)
	}
	bits = append(bits, "core "+m.o.Version)
	switch {
	case !m.loaded:
	case m.data.coreErr != nil:
		bits = append(bits, t.err.Render("core not answering"))
	case m.data.appdErr != nil:
		bits = append(bits, t.err.Render("huginn unreachable"))
	case m.live:
		bits = append(bits, t.ok.Render("live"))
	default:
		bits = append(bits, t.needs.Render("reconnecting"+t.more))
	}
	right := t.dim.Render(strings.Join(bits, " · "))
	// Narrow: the facts go first, the connection word last of all.
	for len(bits) > 1 && lipgloss.Width(left)+lipgloss.Width(crumb)+lipgloss.Width(right)+3 > m.w {
		bits = bits[1:]
		right = t.dim.Render(strings.Join(bits, " · "))
	}
	gap := m.w - lipgloss.Width(left) - lipgloss.Width(crumb) - lipgloss.Width(right) - 2
	if gap < 1 {
		gap = 1
	}
	return " " + left + crumb + strings.Repeat(" ", gap) + right
}

// entry is a line that is being typed, under a line about it. A question that
// leaves no room to type goes above the line, so that the end of it, often the
// word one must type, is never lost.
func (m *model) entry(note, label string, ti textinput.Model, hint string) string {
	if m.above(label) {
		note, label = label, m.t.cursor()
	}
	return " " + m.t.dim.Render(note) + "\n " + m.t.key.Render(label) + " " + m.t.asIs(ti.View()) + "\n " + hint
}

func (m *model) above(label string) bool { return lipgloss.Width(label) > m.w-22 }

func (m *model) entryRoom(label string) int {
	if m.above(label) {
		label = m.t.cursor()
	}
	return max(m.w-lipgloss.Width(label)-4, 8)
}

func (m *model) footer() string {
	t := m.t
	if p := m.input; p != nil {
		hint := t.dim.Render(m.keyWords("⏎ ok · esc cancel"))
		if p.err != "" {
			hint = t.err.Render(p.err)
		}
		return m.entry(p.note, p.label, p.ti, hint)
	}
	if m.pal != nil {
		return m.entry("", ":", m.pal.ti, t.dim.Render(m.keyWords("⏎ go · ↑↓ choose · esc close")))
	}
	if m.filtering != nil {
		return m.entry("", "/", *m.filtering, t.dim.Render(m.keyWords("narrows as you type · ⏎ keep · esc clear")))
	}
	keys := m.keysFor()
	same := ""
	if v := sectionFor(m.scr).verb; v != "" && m.scr != scrHome {
		same = t.dim.Render("same as: " + v)
	}
	line2 := same
	if f := m.filter[m.scr]; f != "" {
		line2 = t.needs.Render("filter: "+f) + t.dim.Render("  · / edits · esc clears")
	}
	if m.flash != "" {
		st := t.ok
		if !m.flashOK {
			st = t.err
		}
		line2 = st.Render(oneLine(m.flash))
	}
	return "\n " + keys + "\n " + line2
}

// keyWords is s with the keys' names in 7 bits, where that was asked for.
func (m *model) keyWords(s string) string {
	if !m.t.ascii {
		return s
	}
	return keysIn7Bits.Replace(s)
}

var keysIn7Bits = strings.NewReplacer("↑↓", "up/dn", "↑", "up", "↓", "down", "←", "left", "⏎", "enter")

func (m *model) keysFor() string {
	t := m.t
	k := func(key, what string) string { return t.key.Render(key) + " " + t.dim.Render(what) }
	var parts []string
	switch {
	case m.loaded && m.data.coreErr != nil:
		parts = []string{k("s", "start core"), k("i", "set it up"), k("a", "attach main"), k("q", "quit")}
	case m.scr == scrHome:
		parts = []string{k("↑↓", "move"), k("⏎", "open"), k("1-9", "jump"), k("?", "help"), k("q", "quit")}
		if m.attention() == stNeeds {
			parts = slices.Insert(parts, 0, k("w", "answer"))
		}
	case m.scr == scrAsk:
		parts = m.askKeys(k)
	case m.scr == scrSessions:
		parts = []string{k("⏎", "attach"), k("n", "new"), k("s", "send"), k("e", "end"), k("R", "rename"), k("x", "kill"), k("esc", "back")}
		if s, ok := m.selectedSession(); ok && s.state() == stNeeds {
			parts = slices.Insert(parts, 0, k("w", "answer"))
		}
	case m.scr == scrDevices:
		parts = []string{k("o", "this machine on/off"), k("c", "scope"), k("esc", "back")}
	case m.scr == scrCore:
		parts = []string{k("u", "update"), k("R", "restart"), k("i", "set up"), k("esc", "back")}
	case m.scr == scrChats:
		parts = []string{k("⏎", "open"), k("n", "new"), k("R", "rename"), k("x", "delete"), k("esc", "back")}
	case m.scr == scrChat:
		parts = []string{k("i", "write"), k("↑↓", "scroll"), k("ctrl+x", "cancel run"), k("esc", "back")}
	case m.scr == scrProjects:
		parts = []string{k("⏎", "dashboard"), k("e", "end"), k("esc", "back")}
	case m.scr == scrProject:
		parts = []string{k("⏎", "attach member"), k("w", "answer"), k("esc", "back")}
	case m.scr == scrRounds:
		parts = []string{k("⏎", "last run"), k("p", "pause/resume"), k("x", "delete"), k("esc", "back")}
	case m.scr == scrArchive:
		parts = []string{k("⏎", "revive"), k("x", "forget"), k("esc", "back")}
	default:
		parts = []string{k("esc", "back"), k("?", "help"), k("q", "quit")}
	}
	if filterable[m.scr] && !(m.loaded && m.data.coreErr != nil) {
		parts = append(parts, k("/", "filter"))
	}
	if !(m.loaded && m.data.coreErr != nil) {
		parts = append(parts, k(":", "go to / run"))
	}
	for i := range parts {
		parts[i] = m.keyWords(parts[i])
	}
	// Whole hints only: those anybody would try give way first, the last one,
	// which leads everywhere, never, and … says that there are more.
	line := strings.Join(parts, "  ")
	for _, give := range []string{"up/dn", "↑↓", "esc", "/", "1-9", "S", "R", "x", "e", "s", "p", "tab", "?"} {
		if lipgloss.Width(line) <= m.w-2 {
			break
		}
		if i := slices.IndexFunc(parts, func(p string) bool { return strings.HasPrefix(ansi.Strip(p), give+" ") }); i >= 0 && i < len(parts)-1 {
			parts = slices.Delete(parts, i, i+1)
			line = strings.Join(slices.Insert(slices.Clone(parts), len(parts)-1, t.dim.Render("…")), "  ")
		}
	}
	return line
}

// attention: any session or the tray summary needs you.
func (m *model) attention() state {
	for _, s := range m.data.sessions {
		if s.state() == stNeeds {
			return stNeeds
		}
	}
	return stWorking
}

// ---- small helpers ---------------------------------------------------------------

func ago(sec int64) string {
	if sec <= 0 {
		return ""
	}
	if sec > 1e12 { // milliseconds
		sec /= 1000
	}
	d := time.Since(time.Unix(sec, 0))
	switch {
	case d < time.Minute:
		return "now"
	case d < time.Hour:
		return fmt.Sprintf("%dm", int(d.Minutes()))
	case d < 48*time.Hour:
		return fmt.Sprintf("%dh", int(d.Hours()))
	}
	return fmt.Sprintf("%dd", int(d.Hours()/24))
}

func until(iso string) string {
	t, err := time.Parse(time.RFC3339Nano, iso)
	if err != nil {
		return ""
	}
	d := time.Until(t)
	if d <= 0 {
		return "now"
	}
	if d < time.Hour {
		return fmt.Sprintf("in %dm", int(d.Minutes()))
	}
	if d < 48*time.Hour {
		return fmt.Sprintf("in %dh %dm", int(d.Hours()), int(d.Minutes())%60)
	}
	return fmt.Sprintf("in %dd", int(d.Hours()/24))
}

func pad(s string, w int) string {
	if n := lipgloss.Width(s); n < w {
		return s + strings.Repeat(" ", w-n)
	}
	return truncate(s, w)
}

// visibleSessions: project sessions live in Projects (owner rule 2026-09-19).
func (m *model) visibleSessions() (out []session, inProjects int) {
	for _, s := range m.data.sessions {
		if s.Project != nil {
			inProjects++
			continue
		}
		out = append(out, s)
	}
	rank := map[state]int{stNeeds: 0, stWorking: 1, stWaiting: 2, stShell: 3}
	sort.SliceStable(out, func(i, j int) bool {
		a, b := out[i], out[j]
		if rank[a.state()] != rank[b.state()] {
			return rank[a.state()] < rank[b.state()]
		}
		return a.ActivityAt > b.ActivityAt
	})
	return out, inProjects
}

func homeDir() string { h, _ := os.UserHomeDir(); return h }
