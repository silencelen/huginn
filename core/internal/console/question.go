package console

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"math"
	"net/http"
	"regexp"
	"strconv"
	"strings"
	"sync"
	"time"
	"unicode"

	tea "github.com/charmbracelet/bubbletea"
	"github.com/charmbracelet/x/ansi"
)

// What a session asks, as huginn's request registry has it
// (docs/reference/api.md, GET /v1/sessions/<name>/questions): the request
// itself, not a picture of its dialog, so a command is here to its last
// letter, and an answer goes back by the id of what was shown.

type question struct {
	ID          string            `json:"id"`
	Kind        string            `json:"kind"` // ask, permission, plan, session
	ToolName    string            `json:"toolName"`
	AgentID     *string           `json:"agentId"`
	AgentType   *string           `json:"agentType"`
	MCPServer   *string           `json:"mcpServer"`
	Input       json.RawMessage   `json:"input"` // ⚠ as it came: scrub leaves it, spell shows it
	Suggestions []json.RawMessage `json:"suggestions"`
	Fingerprint string            `json:"fingerprint"`
	Since       float64           `json:"since"` // ms
	Bound       bool              `json:"bound"`
	Requester   *struct {
		SessionName *string `json:"sessionName"`
		ChatID      *string `json:"chatId"`
	} `json:"requester"`
	ExpiresAt float64 `json:"expiresAt"` // ms
}

// asked is the answer to "what does this session ask".
type asked struct {
	qs  []*card
	err error
}

func (b *backend) questions(ctx context.Context, name string) asked {
	var r struct {
		Questions []question `json:"questions"`
	}
	a := asked{err: b.get(ctx, "/appd/v1/sessions/"+esc(name)+"/questions", &r)}
	for _, q := range r.Questions { // here, once: a file of a megabyte takes its time
		a.qs = append(a.qs, newCard(q))
	}
	return a
}

type allAsked struct{ asks map[string]asked }

// loadAsks asks what every session that needs its person asks, a dozen at
// most. It comes after the list of sessions, which does not wait for it, and
// one is on its way at a time.
func (m *model) loadAsks() tea.Cmd {
	names := m.needing()
	switch {
	case m.asksBusy:
		m.asksOwed = true
		return nil
	case len(names) == 0:
		m.asks = map[string]asked{}
		return nil
	}
	m.asksBusy = true
	names, b := names[:min(len(names), 12)], m.b
	return func() tea.Msg {
		ctx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
		defer cancel()
		out := map[string]asked{}
		var mu sync.Mutex
		var wg sync.WaitGroup
		for _, name := range names {
			wg.Add(1)
			go func() {
				defer wg.Done()
				a := b.questions(ctx, name)
				mu.Lock()
				defer mu.Unlock()
				out[name] = a
			}()
		}
		wg.Wait()
		return allAsked{out}
	}
}

func (m *model) onAllAsked(msg allAsked) tea.Cmd {
	m.asks, m.asksBusy = msg.asks, false
	if m.asksOwed {
		m.asksOwed = false
		return m.loadAsks()
	}
	return nil
}

// spell is s with everything in it that would not be seen as what it is
// written out: controls (as \x1b), what turns the direction of the text, and
// what has no width, looks like a space or is no character (as \u{202e}).
//
// ⚠ clean DROPS these, which is right for text that is only read. Here a
// person says yes to the text: a command that was shown without its hidden
// part is not the command that runs.
func spell(s string) string {
	if strings.IndexFunc(s, func(r rune) bool { return r == '\t' || hidden(r) }) < 0 {
		return s
	}
	var b strings.Builder
	for _, r := range s {
		switch {
		case r == '\t':
			b.WriteString("    ")
		case !hidden(r):
			b.WriteRune(r)
		default:
			b.WriteString(spelled(r))
		}
	}
	return b.String()
}

// spellLine is spell for what has to stay in one line, such as a name.
func spellLine(s string) string { return strings.ReplaceAll(spell(s), "\n", `\x0a`) }

func spelled(r rune) string {
	if r < 0x100 {
		return fmt.Sprintf(`\x%02x`, r)
	}
	return fmt.Sprintf(`\u{%x}`, r)
}

// hidden: r does not draw what it is. Everything is, but for letters, marks,
// digits, signs and the plain space, and of those the ones that Unicode says
// may be drawn as nothing (the variation selectors and fillers among them), and
// the few signs that are blank: the empty braille cell, a note without a head,
// two hieroglyphs. The apps write out what has no width too
// (PromptDisplay.visible).
func hidden(r rune) bool {
	switch {
	case r == '\n' || r == '\t' || r == ' ':
		return false
	case !unicode.In(r, unicode.L, unicode.M, unicode.N, unicode.P, unicode.S):
		return true
	}
	return r == 0x2800 || r == 0x1d159 || r == 0x13441 || r == 0x13442 || unicode.In(r, unicode.Other_Default_Ignorable_Code_Point, unicode.Variation_Selector)
}

func spells(s string) bool { return strings.IndexFunc(s, hidden) >= 0 }

// field is one entry of a tool's input, in the order it was given.
type field struct {
	key  string
	text string // a string as it is, anything else as JSON
}

func fieldsOf(raw json.RawMessage) ([]field, error) {
	d := json.NewDecoder(bytes.NewReader(raw))
	if tok, err := d.Token(); err != nil || tok != json.Delim('{') {
		return nil, errors.New("not an object")
	}
	var out []field
	for d.More() {
		k, err := d.Token()
		if err != nil {
			return nil, err
		}
		var v json.RawMessage
		if err := d.Decode(&v); err != nil {
			return nil, err
		}
		f := field{key: fmt.Sprint(k)}
		if json.Unmarshal(v, &f.text) != nil || len(v) > 0 && v[0] != '"' {
			var c bytes.Buffer
			json.Indent(&c, v, "", "  ")
			f.text = c.String()
		}
		out = append(out, f)
	}
	return out, nil
}

// card is a question as the console shows it: parts that are answered one
// after the other (all but an ask have one), or why it cannot be shown whole.
type card struct {
	q      question
	what   string // "asks a question", "wants to run a command"
	short  string // one line, for the lists
	parts  []part
	cannot string
	spelt  bool // something hidden was written out
	signs  bool // something in it is not in 7 bits
}

// prose: it is there to be read. Of a command every character counts.
func (c *card) prose() bool { return c.q.Kind == "ask" || c.q.Kind == "plan" }

type part struct {
	key     string // an ask's own question text, exactly
	blocks  []para
	choices []choice
	multi   bool // several of them, sent with Enter
}

// para is a piece of text to read. Code keeps every space.
type para struct {
	label, text string
	code, loud  bool
	ours        bool // the label is the console's own words
	line        bool // the text is a name, in one line
}

type choice struct {
	label  string // as shown
	more   []para
	raw    string                            // an ask's option, exactly
	words  string                            // it takes typed words, and this asks for them
	check  func(string) string               // what is wrong with them
	body   func(words string) map[string]any // the answer; nil: an ask's
	report string                            // what is said when it has arrived
}

// tooLong: more than a person reads in a terminal before a yes.
const tooLong = 48 << 10

var newName = regexp.MustCompile(`^[A-Za-z0-9_][A-Za-z0-9_-]{0,49}$`)

func newCard(q question) *card {
	c := &card{q: q}
	switch q.Kind {
	case "ask":
		c.ask()
	case "permission":
		c.permission()
	case "plan":
		c.plan()
	case "session":
		c.session()
	default:
		c.what, c.short, c.cannot = "asks something", "asks something", "the console does not know this kind of question"
	}
	if c.cannot == "" && !q.Bound {
		c.cannot = "this one can only be answered in the session itself"
	}
	if c.cannot == "" && len(q.Input) > tooLong {
		c.cannot = "it is too long to be read here"
	}
	if c.cannot != "" {
		c.parts = nil
	}
	c.spell()
	return c
}

// spell writes out what is hidden, in everything that is shown. The exact
// texts (key, raw, the bodies) stay as they came.
func (c *card) spell() {
	do := func(s *string, line bool) {
		c.spelt = c.spelt || spells(*s) || line && strings.Contains(*s, "\n")
		c.signs = c.signs || strings.IndexFunc(*s, func(r rune) bool { return outside7(r, c.prose()) }) >= 0
		if line {
			*s = spellLine(*s)
		} else {
			*s = spell(*s)
		}
	}
	do(&c.short, false)
	do(&c.what, true)
	for i := range c.parts {
		p := &c.parts[i]
		for j := range p.blocks {
			do(&p.blocks[j].label, true)
			do(&p.blocks[j].text, p.blocks[j].line)
		}
		for j := range p.choices {
			do(&p.choices[j].label, true)
			for k := range p.choices[j].more {
				do(&p.choices[j].more[k].text, false)
			}
		}
	}
}

func needWords(v string) string {
	if v == "" {
		return "type some words, or esc"
	}
	return ""
}

func (c *card) ask() {
	c.what = "asks a question"
	var in struct {
		Questions []struct {
			Question    string   `json:"question"`
			Header      string   `json:"header"`
			Kind        string   `json:"kind"`
			Description string   `json:"description"`
			MultiSelect bool     `json:"multiSelect"`
			Min         *float64 `json:"min"`
			Max         *float64 `json:"max"`
			Unit        string   `json:"unit"`
			Options     []struct {
				Label       string `json:"label"`
				Description string `json:"description"`
				Preview     string `json:"preview"`
			} `json:"options"`
		} `json:"questions"`
	}
	if err := json.Unmarshal(c.q.Input, &in); err != nil || len(in.Questions) == 0 {
		c.short, c.cannot = "asks a question", "the question came without its text"
		return
	}
	c.short = in.Questions[0].Question
	seen := map[string]bool{}
	for _, q := range in.Questions {
		p := part{key: q.Question, multi: q.MultiSelect}
		if seen[q.Question] {
			c.cannot = "it has the same question twice"
		}
		seen[q.Question] = true
		if q.Header != "" {
			p.blocks = append(p.blocks, para{label: q.Header})
		}
		p.blocks = append(p.blocks, para{text: q.Question, loud: true})
		if q.Description != "" {
			p.blocks = append(p.blocks, para{text: q.Description})
		}
		for _, o := range q.Options {
			ch := choice{label: o.Label, raw: o.Label}
			if o.Description != "" {
				ch.more = append(ch.more, para{text: o.Description})
			}
			if o.Preview != "" {
				ch.more = append(ch.more, para{text: o.Preview, code: true})
			}
			p.choices = append(p.choices, ch)
		}
		own := choice{label: "Something else: type it", words: "your answer:", check: needWords}
		switch q.Kind {
		case "", "choice":
			if len(q.Options) == 0 {
				own.label = "Type the answer"
			}
		case "text":
			own.label, p.multi = "Type the answer", false
		case "number":
			lo, hi := math.Inf(-1), math.Inf(1)
			span := ""
			if q.Min != nil {
				lo, span = *q.Min, fmt.Sprintf(", from %v", *q.Min)
			}
			if q.Max != nil {
				hi, span = *q.Max, span+fmt.Sprintf(", up to %v", *q.Max)
			}
			own.label, p.multi = strings.TrimSpace("Type a number "+q.Unit)+span, false
			own.words = "the number:"
			own.check = func(v string) string {
				if n, err := strconv.ParseFloat(v, 64); err != nil || n < lo || n > hi || n != n {
					return "type a number" + span
				}
				return ""
			}
		default:
			c.cannot = "the console does not know this kind of question"
		}
		p.choices = append(p.choices, own)
		if len(p.choices) > 9 {
			c.cannot = "it has more choices than there are number keys"
		}
		c.parts = append(c.parts, p)
	}
}

// answer is the body for an ask: every part by its exact text.
func (c *card) answer(picks []pick) map[string]any {
	all := map[string]any{}
	for i, p := range c.parts {
		all[p.key] = picks[i].value
	}
	return map[string]any{"answers": all}
}

// pick is what was chosen for one part: a string, or a list of them.
type pick struct {
	value any
	shown string
}

func (c *card) permission() {
	q := c.q
	tool := q.ToolName
	c.what = "wants to use " + tool
	if tool == "Bash" || tool == "PowerShell" {
		c.what = "wants to run a command"
	}
	if s := q.MCPServer; s != nil && *s != "" {
		tool = strings.TrimPrefix(tool, "mcp__"+*s+"__")
		c.what = "wants to use " + tool + ", a tool of " + *s
	}
	in, err := fieldsOf(q.Input)
	if err != nil {
		c.short, c.cannot = c.what, "the request came without what it is about"
		return
	}
	c.short = tool
	for _, k := range []string{"command", "file_path", "url", "pattern", "query", "prompt"} {
		for _, f := range in {
			if text := strings.TrimSpace(f.text); f.key == k && text != "" && c.short == tool {
				c.short = tool + ": " + ansi.Truncate(text, 1000, "…") // one line of it is shown
			}
		}
	}
	p := part{}
	// The title has the tool's name too, but it is cut at the window's edge.
	if !strings.HasPrefix(c.what, "wants to run") {
		p.blocks = append(p.blocks, para{label: "the tool", text: tool, ours: true, line: true, loud: true})
		if s := q.MCPServer; s != nil && *s != "" {
			p.blocks = append(p.blocks, para{label: "of the MCP server", text: *s, ours: true, line: true})
		}
	}
	if q.AgentID != nil || q.AgentType != nil {
		who := para{label: "asked by one of its helpers", ours: true}
		if q.AgentType != nil && *q.AgentType != "" {
			who = para{label: "asked by its helper", text: *q.AgentType, ours: true, line: true}
		}
		p.blocks = append(p.blocks, who)
	}
	for _, first := range []bool{true, false} { // the command stands first
		for _, f := range in {
			if (f.key == "command") == first {
				p.blocks = append(p.blocks, para{label: f.key, text: f.text, code: true, loud: first})
			}
		}
	}
	if len(in) == 0 {
		p.blocks = append(p.blocks, para{label: "It gives the tool nothing to work with.", ours: true})
	}
	p.choices = []choice{
		{label: "Yes, this once", report: "allowed, this once", body: func(string) map[string]any { return map[string]any{"behavior": "allow"} }},
		{label: "No: it stops and waits for you", report: "refused", body: func(string) map[string]any { return map[string]any{"behavior": "deny"} }},
		{label: "No, and say what to do instead", words: "what to do instead:", check: needWords, report: "refused, with your words",
			body: func(w string) map[string]any { return map[string]any{"behavior": "deny", "message": w} }},
	}
	// ⚠ LAST, and never the first: a yes for good is chosen on purpose.
	if len(q.Suggestions) > 0 {
		always := choice{label: "Yes, and do not ask again for this:", report: "allowed, and it will not ask again",
			body: func(string) map[string]any {
				return map[string]any{"behavior": "allow", "updatedPermissions": q.Suggestions}
			}}
		for _, s := range q.Suggestions {
			for _, g := range grants(s) {
				always.more = append(always.more, para{text: g, code: true})
			}
		}
		p.choices = append(p.choices, always)
	}
	c.parts = []part{p}
}

// grants says what one of Claude Code's own suggestions allows for good. One
// that is not known is shown as it is.
func grants(raw json.RawMessage) []string {
	var s struct {
		Type  string `json:"type"`
		Rules []struct {
			ToolName    string `json:"toolName"`
			RuleContent string `json:"ruleContent"`
		} `json:"rules"`
		Behavior    string   `json:"behavior"`
		Mode        string   `json:"mode"`
		Directories []string `json:"directories"`
		Destination string   `json:"destination"`
	}
	where, known := "", json.Unmarshal(raw, &s) == nil
	switch s.Destination {
	case "session":
		where = "in this session"
	case "localSettings":
		where = "in this folder, on this server"
	case "projectSettings":
		where = "in this folder, for everyone who works in it"
	case "userSettings":
		where = "in every folder"
	default:
		known = false
	}
	var out []string
	switch {
	case !known:
	case s.Type == "addRules" && s.Behavior == "allow":
		for _, r := range s.Rules {
			rule := r.ToolName
			if r.RuleContent != "" {
				rule += "(" + r.RuleContent + ")"
			}
			out = append(out, rule+"  "+where)
		}
	case s.Type == "setMode" && s.Mode == "acceptEdits":
		out = append(out, "every edit of a file  "+where)
	case s.Type == "addDirectories":
		for _, d := range s.Directories {
			out = append(out, "work in the folder "+d+"  "+where)
		}
	}
	if len(out) == 0 {
		out = append(out, string(raw))
	}
	return out
}

func (c *card) plan() {
	c.what, c.short = "has a plan ready", "a plan is ready"
	var in struct {
		Plan string `json:"plan"`
		File string `json:"planFilePath"`
	}
	json.Unmarshal(c.q.Input, &in)
	if strings.TrimSpace(in.Plan) == "" {
		c.cannot = "the plan itself did not come with the question"
		return
	}
	p := part{blocks: []para{{text: in.Plan, code: true}}}
	if in.File != "" {
		p.blocks = append(p.blocks, para{label: "the plan is also in", text: in.File, code: true, ours: true})
	}
	p.choices = []choice{
		{label: "Go ahead, and ask before each edit", report: "the plan is approved", body: func(string) map[string]any { return map[string]any{"behavior": "allow"} }},
		{label: "Not yet: say what to change", words: "what to change:", check: needWords, report: "the plan went back with your words",
			body: func(w string) map[string]any { return map[string]any{"behavior": "deny", "message": w} }},
		{label: "Go ahead in auto mode: it edits without asking", report: "the plan is approved, in auto mode",
			body: func(string) map[string]any { return map[string]any{"behavior": "allow", "mode": "auto"} }},
	}
	c.parts = []part{p}
}

func (c *card) session() {
	c.what, c.short = "wants to start a session", "wants to start a session"
	var in struct {
		Directory string  `json:"directory"`
		Prompt    string  `json:"prompt"`
		Name      *string `json:"name"`
	}
	if err := json.Unmarshal(c.q.Input, &in); err != nil || in.Directory == "" {
		c.cannot = "the request came without what it is about"
		return
	}
	c.short = "wants to start a session in " + in.Directory
	p := part{blocks: []para{{label: "folder", text: in.Directory, code: true, ours: true}}}
	if in.Name != nil && *in.Name != "" {
		p.blocks = append(p.blocks, para{label: "name", text: *in.Name, code: true, ours: true})
	}
	p.blocks = append(p.blocks, para{label: "its first message", text: in.Prompt, code: true, loud: true, ours: true})
	if c.q.ExpiresAt > 0 {
		p.blocks = append(p.blocks, para{label: "it waits until " + hhmm(time.UnixMilli(int64(c.q.ExpiresAt))), ours: true})
	}
	// ⚠ `start` and the id say that the whole message was shown (api.md).
	start := func(name string) map[string]any {
		b := map[string]any{"behavior": "allow", "start": true, "id": c.q.ID}
		if name != "" {
			b["name"] = name
		}
		return b
	}
	p.choices = []choice{
		{label: "Start it", report: "started", body: start},
		{label: "Start it under another name", words: "its name:", report: "started", body: start, check: func(v string) string {
			if !newName.MatchString(v) {
				return "not a session name: letters, digits, - and _, up to 50"
			}
			return ""
		}},
		{label: "No", report: "declined", body: func(string) map[string]any { return map[string]any{"behavior": "deny"} }},
		{label: "No, and say why", words: "why not:", check: needWords, report: "declined, with your words",
			body: func(w string) map[string]any { return map[string]any{"behavior": "deny", "message": w} }},
	}
	c.parts = []part{p}
}

// reply is what came back for an answer.
type reply struct {
	Name string `json:"name"` // a session that was started
}

func (b *backend) answer(ctx context.Context, name string, q question, body map[string]any) (reply, error) {
	var r reply
	send := map[string]any{"fingerprint": q.Fingerprint}
	for k, v := range body {
		send[k] = v
	}
	err := b.do(ctx, http.MethodPost, "/appd/v1/sessions/"+esc(name)+"/questions/"+esc(q.ID), send, &r)
	var odd *json.UnmarshalTypeError
	if errors.As(err, &odd) {
		err = nil // it has been taken
	}
	return r, err
}
