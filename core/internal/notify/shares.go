package notify

import (
	"encoding/json"
	"regexp"
	"strings"
	"unicode"

	"github.com/silencelen/huginn/core/internal/traystate"
)

// Share is one open screen share as the watch digest carries it (appd
// lib/shares.js view). Only what the tray acts on; the rest is ignored.
type Share struct {
	ID      string `json:"id"`
	Session string `json:"session"`
	Kind    string `json:"kind"`
	Reason  string `json:"reason"` // the SESSION's words, never huginn's: shown through Words
	State   string `json:"state"`
	// Client is the client the share is bound to (accepted), nil while none.
	Client *ShareClient `json:"client"`
}

// ShareClient is the client a share is bound to, as appd keeps it (clientOf):
// its X-Huginn-Client id, and the kind and name it gave at Accept. The name
// is the CLIENT's words: shown through Words.
type ShareClient struct {
	ID   string `json:"id"`
	Kind string `json:"kind"`
	Name string `json:"name"`
}

// UnmarshalJSON never fails: a client that does not decode is a client with
// no id and no name, and the share around it stays (its Stop row with it).
func (c *ShareClient) UnmarshalJSON(b []byte) error {
	type plain ShareClient
	var v plain
	if json.Unmarshal(b, &v) == nil {
		*c = ShareClient(v)
	}
	return nil
}

// ShareList is the digest's `shares`. Decoding it never fails: a list that is
// not a list is no share, and an entry that does not decode is left out. A
// daemon that gets `shares` wrong must not cost the digest around it (the
// attention and finish notices, the icon).
type ShareList []Share

func (l *ShareList) UnmarshalJSON(b []byte) error {
	*l = nil
	var raw []json.RawMessage
	if json.Unmarshal(b, &raw) != nil {
		return nil
	}
	for _, r := range raw {
		var s Share
		if json.Unmarshal(r, &s) == nil {
			*l = append(*l, s)
		}
	}
	return nil
}

// ShareRequest: a session asks to see the screen and no client has answered.
// Uses ShareID, Session, Reason (raw: the notice cleans them through Words).
const ShareRequest Kind = "share_request"

// ShareKey is the key a share request's notice is filed under: one per share.
func ShareKey(id string) string { return traystate.ShareKeyPrefix + id }

// shareID is appd's own form of a share id (lib/shares.js ID_RE). A share with
// any other id is not one appd made: no row, no notice, and nothing it says
// can become a path the core sends a request to.
var shareID = regexp.MustCompile(`^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$`)

// ShareIDOK says id is a share id appd could have minted.
func ShareIDOK(id string) bool { return shareID.MatchString(id) }

// sharesIn is the digest's shares in one of states, in the digest's order
// (appd's: oldest request first), each id once.
func sharesIn(w Watch, states ...string) []Share {
	var out []Share
	seen := map[string]bool{}
	for _, s := range w.Shares {
		if !ShareIDOK(s.ID) || seen[s.ID] {
			continue
		}
		for _, st := range states {
			if s.State == st {
				seen[s.ID] = true
				out = append(out, s)
				break
			}
		}
	}
	return out
}

// LiveShares is the shares that are accepted or live: frames may come up, so
// every tray carries a Stop for each.
func LiveShares(w Watch) []Share { return sharesIn(w, "accepted", "live") }

// OfferedShares is the shares waiting for an answer.
func OfferedShares(w Watch) []Share { return sharesIn(w, "offered") }

// PlanShares decides the share-request notices for a digest, beside Plan.
// prev is what was decided for each share seen offered so far: true = a
// notice was posted, false = held while the app was in front. The returned
// map replaces it.
//
//   - A share offered for the first time is one notice. Even in the first
//     digest the core sees: unlike a waiting question, an open request is
//     never the past (it is answered, or it expires within two minutes).
//   - It is withdrawn the moment the share is not offered any more: accepted
//     anywhere, declined, expired, ended, gone from the digest, or a digest
//     with no `shares` at all (a daemon that cannot share).
//   - appInFront is the "needs you" rule for a visible window: the request's
//     card is on every screen of the app, so with the window in front no
//     notice goes out. Held, not consumed: a window in front is not a card
//     the person saw, so once the app is not in front and the request is
//     still offered, the notice goes out then, once.
//   - Nothing here accepts, declines or captures: the notice only opens the app.
//
// Withdrawals first, as in Plan.
func PlanShares(prev map[string]bool, w Watch, appInFront bool) ([]Decision, map[string]bool) {
	offered := OfferedShares(w)
	open := make(map[string]bool, len(offered))
	for _, s := range offered {
		open[s.ID] = true
	}
	next := make(map[string]bool, len(offered))
	var out []Decision
	for _, id := range sortedKeys(prev) {
		if open[id] {
			next[id] = prev[id]
			continue
		}
		if prev[id] {
			out = append(out, Decision{Kind: Withdraw, Key: ShareKey(id)})
		}
	}
	for _, s := range offered {
		if prev[s.ID] {
			continue
		}
		next[s.ID] = !appInFront
		if !appInFront {
			out = append(out, Decision{Kind: ShareRequest, ShareID: s.ID, Session: s.Session, Reason: s.Reason})
		}
	}
	return out, next
}

// apos is what a quote mark becomes: the modifier letter apostrophe, which
// closes nothing (appd's cleanReason does the same).
const apos = 'ʼ'

// maxMarks is how many combining marks one character keeps: enough for the
// accents of any written language, never a stack.
const maxMarks = 2

// quoteLike: the quotation marks (the Unicode property, Pi and Pf) and the
// look-alikes of " and ' that appd's cleanReason also turns into ʼ.
var quoteLike = &unicode.RangeTable{
	R16: []unicode.Range16{
		{0x0060, 0x0060, 1}, {0x00b4, 0x00b4, 1}, {0x02b9, 0x02bf, 1}, {0x02c8, 0x02c8, 1}, {0x02ca, 0x02cb, 1},
		{0x02dd, 0x02dd, 1}, {0x02ee, 0x02ee, 1}, {0x02f4, 0x02f6, 1}, {0x0374, 0x0374, 1}, {0x0384, 0x0384, 1},
		{0x055a, 0x055b, 1}, {0x055d, 0x055d, 1}, {0x05f3, 0x05f4, 1}, {0x07f4, 0x07f5, 1}, {0x1cd3, 0x1cd3, 1},
		{0x1fbd, 0x1fbd, 1}, {0x1fbf, 0x1fbf, 1}, {0x1fef, 0x1fef, 1}, {0x1ffd, 0x1ffe, 1}, {0x2032, 0x2037, 1},
		{0x2057, 0x2057, 1}, {0x275b, 0x2760, 1}, {0x276e, 0x276f, 1}, {0x3003, 0x3003, 1}, {0xa78b, 0xa78c, 1},
		{0xff40, 0xff40, 1},
	},
	R32: []unicode.Range32{{0x1f676, 0x1f678, 1}},
}

// Words is a session's words made safe to show as one plain line: the core's
// own guard on top of appd's cleaning, so an older or a foreign daemon cannot
// steer a notification, a tooltip or a menu row.
//   - Line breaks, tabs and every kind of space become one space; a run of
//     spaces is one, and none starts or ends the line.
//   - Control, format (bidi, zero-width, tags), private-use, surrogate,
//     unassigned (Cn: any code point this Go's Unicode tables do not know,
//     which a newer OS may give a meaning) and default-ignorable characters
//     go, and so do the noncharacters (U+FDD0 to U+FDEF, U+xFFFE, U+xFFFF):
//     only letters, marks, numbers, punctuation, symbols and spaces stay.
//   - A combining mark with nothing under it goes (it would float as an
//     accent or a quote mark), and so does every mark past the second on one
//     character (a stack of them is drawn over the lines around it).
//   - Every quote mark becomes ʼ, a run of them one: the words cannot open or
//     close a quotation of their own, and huginn never frames them in one.
//   - < and > become ⟨ ⟩: nothing in the words is a tag, whatever draws them.
//   - At most max characters.
func Words(raw string, max int) string {
	out := make([]rune, 0, len(raw))
	marks := 0 // combining marks kept on the last character
	for _, r := range raw {
		switch {
		case r == '\t' || r == '\n' || r == '\r' || r == 0x85 || r == 0x2800 || unicode.In(r, unicode.Zs, unicode.Zl, unicode.Zp):
			r = ' '
		case noncharacter(r) || unicode.Is(unicode.Other_Default_Ignorable_Code_Point, r) ||
			!unicode.In(r, unicode.L, unicode.M, unicode.N, unicode.P, unicode.S):
			// Not unicode.C as an allow-list: Go's C table holds every
			// unassigned code point too. Spaces were taken care of above.
			continue
		case unicode.Is(unicode.M, r):
			if len(out) == 0 || out[len(out)-1] == ' ' || marks >= maxMarks {
				continue
			}
			marks++
			out = append(out, r)
			continue
		case unicode.In(r, unicode.Quotation_Mark, unicode.Pi, unicode.Pf, quoteLike):
			r = apos
		case r == '<':
			r = '⟨'
		case r == '>':
			r = '⟩'
		}
		if r == ' ' && (len(out) == 0 || out[len(out)-1] == ' ') {
			continue
		}
		if r == apos && len(out) > 0 && out[len(out)-1] == apos {
			continue
		}
		marks = 0
		out = append(out, r)
	}
	if len(out) > max {
		out = out[:max]
	}
	return strings.TrimRight(string(out), " ")
}

// noncharacter: the 66 code points Unicode keeps out of interchange.
func noncharacter(r rune) bool {
	return (r >= 0xFDD0 && r <= 0xFDEF) || r&0xFFFE == 0xFFFE
}
