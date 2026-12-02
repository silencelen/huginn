package notify

import (
	"strings"
	"testing"
	"unicode"
	"unicode/utf8"
)

const (
	shareA = "0b8f4c1e-2d3a-4b5c-8d9e-0f1a2b3c4d5e"
	shareB = "1c9a5d2f-3e4b-4c6d-9e0f-1a2b3c4d5e6f"
)

func shareDigest(t *testing.T, raw string) Watch {
	t.Helper()
	w, err := ParseWatch([]byte(raw))
	if err != nil {
		t.Fatalf("a digest that decodes today must still decode: %v", err)
	}
	return w
}

// An older daemon sends no `shares`; a broken one sends the wrong shape. Either
// way the rest of the digest is read exactly as before and there is no share.
func TestShareListNeverBreaksTheDigest(t *testing.T) {
	for _, raw := range []string{
		`{"sessions":{"main":"attention"}}`,
		`{"sessions":{"main":"attention"},"shares":null}`,
		`{"sessions":{"main":"attention"},"shares":{"id":"x"}}`,
		`{"sessions":{"main":"attention"},"shares":"offered"}`,
		`{"sessions":{"main":"attention"},"shares":[{"id":5,"state":["offered"]}]}`,
	} {
		w := shareDigest(t, raw)
		if w.Sessions["main"] != StateAttention {
			t.Fatalf("%s: the sessions were lost", raw)
		}
		if len(LiveShares(w)) != 0 || len(OfferedShares(w)) != 0 {
			t.Fatalf("%s: shares out of nothing: %+v", raw, w.Shares)
		}
	}
	// One bad entry costs only itself.
	w := shareDigest(t, `{"shares":[{"id":7},{"id":"`+shareA+`","session":"main","state":"live"}]}`)
	if l := LiveShares(w); len(l) != 1 || l[0].ID != shareA {
		t.Fatalf("live %+v", l)
	}
}

// Live is accepted or live, and only a share id appd could have minted.
func TestLiveAndOfferedShares(t *testing.T) {
	w := shareDigest(t, `{"shares":[
		{"id":"`+shareA+`","session":"a","state":"offered","reason":"r"},
		{"id":"`+shareB+`","session":"b","state":"accepted"},
		{"id":"2d0b6e3a-4f5c-4d7e-8f1a-2b3c4d5e6f70","session":"c","state":"live"},
		{"id":"3e1c7f4b-5a6d-4e8f-9a2b-3c4d5e6f7081","session":"d","state":"ended"},
		{"id":"../sessions/main","session":"e","state":"live"},
		{"id":"`+shareB+`","session":"b","state":"accepted"}]}`)
	live := LiveShares(w)
	if len(live) != 2 || live[0].Session != "b" || live[1].Session != "c" {
		t.Fatalf("live %+v", live)
	}
	if off := OfferedShares(w); len(off) != 1 || off[0].ID != shareA {
		t.Fatalf("offered %+v", off)
	}
}

func offerOf(id, session, state, reason string) Share {
	return Share{ID: id, Session: session, State: state, Reason: reason}
}

// Offered → one notice; the same digest again → nothing; no longer offered
// (accepted, declined, expired, ended, gone, an older daemon) → withdrawn.
func TestShareRequestNoticeLifecycle(t *testing.T) {
	for _, end := range []struct {
		name string
		w    Watch
	}{
		{"accepted", Watch{Shares: []Share{offerOf(shareA, "main", "accepted", "")}}},
		{"live", Watch{Shares: []Share{offerOf(shareA, "main", "live", "")}}},
		{"declined", Watch{Shares: []Share{offerOf(shareA, "main", "declined", "")}}},
		{"expired", Watch{Shares: []Share{offerOf(shareA, "main", "expired", "")}}},
		{"ended", Watch{Shares: []Share{offerOf(shareA, "main", "ended", "")}}},
		{"gone", Watch{Shares: []Share{}}},
		{"older daemon", Watch{}},
	} {
		offered := Watch{Shares: []Share{offerOf(shareA, "main", "offered", "to read the error")}}
		d, seen := PlanShares(nil, offered, false)
		if len(d) != 1 || d[0].Kind != ShareRequest || d[0].ShareID != shareA || d[0].Session != "main" || d[0].Reason != "to read the error" {
			t.Fatalf("%s: offered gave %+v", end.name, d)
		}
		if d, seen = PlanShares(seen, offered, false); len(d) != 0 {
			t.Fatalf("%s: the same offer was announced again: %+v", end.name, d)
		}
		d, seen = PlanShares(seen, end.w, false)
		if len(d) != 1 || d[0].Kind != Withdraw || d[0].Key != ShareKey(shareA) {
			t.Fatalf("%s: not withdrawn: %+v", end.name, d)
		}
		if d, _ = PlanShares(seen, end.w, false); len(d) != 0 {
			t.Fatalf("%s: withdrawn twice: %+v", end.name, d)
		}
	}
}

// A share first seen accepted (another client was quicker, or "Share screen")
// never asks anybody anything.
func TestAcceptedShareIsNoRequest(t *testing.T) {
	d, _ := PlanShares(nil, Watch{Shares: []Share{offerOf(shareA, "main", "accepted", "x")}}, false)
	if len(d) != 0 {
		t.Fatalf("%+v", d)
	}
}

// With the app in front its card is on screen: no notice. But a window in
// front is not a card the person saw, so the request is held, not consumed:
// once the window is not in front and the request is still offered, the
// notice goes out then, once. A held request that ends is never posted, and
// nothing is withdrawn for it.
func TestShareRequestWithTheAppInFrontIsHeldUntilTheWindowGoes(t *testing.T) {
	offered := Watch{Shares: []Share{offerOf(shareA, "main", "offered", "to read the error")}}
	d, seen := PlanShares(nil, offered, true)
	if len(d) != 0 {
		t.Fatalf("posted over the app's own card: %+v", d)
	}
	if d, seen = PlanShares(seen, offered, true); len(d) != 0 {
		t.Fatalf("posted while the app is still in front: %+v", d)
	}
	d, seen = PlanShares(seen, offered, false)
	if len(d) != 1 || d[0].Kind != ShareRequest || d[0].ShareID != shareA || d[0].Reason != "to read the error" {
		t.Fatalf("the window went and the request still waits: want one notice, got %+v", d)
	}
	if d, seen = PlanShares(seen, offered, true); len(d) != 0 {
		t.Fatalf("the window came back: %+v", d)
	}
	if d, seen = PlanShares(seen, offered, false); len(d) != 0 {
		t.Fatalf("posted twice: %+v", d)
	}
	if d, _ = PlanShares(seen, Watch{}, false); len(d) != 1 || d[0].Kind != Withdraw || d[0].Key != ShareKey(shareA) {
		t.Fatalf("not withdrawn: %+v", d)
	}

	held, seen := PlanShares(nil, offered, true)
	if len(held) != 0 {
		t.Fatalf("%+v", held)
	}
	for _, end := range []Watch{{Shares: []Share{offerOf(shareA, "main", "accepted", "")}}, {}} {
		if d, _ := PlanShares(seen, end, false); len(d) != 0 {
			t.Fatalf("a held request that ended was posted or withdrawn: %+v", d)
		}
	}
}

func TestShareKeyIsPerShare(t *testing.T) {
	if ShareKey(shareA) == ShareKey(shareB) || !strings.HasPrefix(ShareKey(shareA), "share:") {
		t.Fatal(ShareKey(shareA), ShareKey(shareB))
	}
}

// The session's words as one plain line: no controls, no bidi, no
// zero-width, no tag, no quote mark of their own, no run of spaces, capped.
func TestWordsAreSanitized(t *testing.T) {
	hostile := "\u202Eevil\u202C \"Accept\" “now”\n\tline\x00two\x1b[31m \u200B\u2066x\u2069 <b>bold</b> <a href=\"https://example.invalid\">go</a> \U000E0041tag \u0301float \u2028sep"
	got := Words(hostile, 200)
	for _, bad := range []string{"\u202E", "\u202C", "\u2066", "\u2069", "\u200B", "\x00", "\x1b", "\n", "\t", "\u2028", "\U000E0041", "\"", "“", "”", "<", ">", "  "} {
		if strings.Contains(got, bad) {
			t.Errorf("%q left in %q", bad, got)
		}
	}
	if strings.Contains(got, " \u0301") || strings.HasPrefix(got, " ") || strings.HasSuffix(got, " ") {
		t.Errorf("a floating mark or an edge space in %q", got)
	}
	if !strings.Contains(got, "evil") || !strings.Contains(got, "Accept") || !strings.Contains(got, "bold") {
		t.Errorf("the words themselves were lost: %q", got)
	}
	if got := Words("a \"\"\"\" b", 200); got != "a ʼ b" {
		t.Errorf("a run of quote marks is one ʼ: %q", got)
	}
	long := strings.Repeat("é", 500)
	if got := Words(long, 200); utf8.RuneCountInString(got) != 200 || !utf8.ValidString(got) {
		t.Errorf("not capped at 200 characters: %d", utf8.RuneCountInString(got))
	}
	if got := Words("\u200B\u202E \t", 200); got != "" {
		t.Errorf("nothing visible must come out empty: %q", got)
	}
	if got := Words("main", 50); got != "main" {
		t.Errorf("a plain name changed: %q", got)
	}
}

// Every noncharacter goes (U+FDD0 to U+FDEF, and the last two code points of
// each of the 17 planes), and so does every code point this Go's Unicode
// tables leave unassigned; assigned characters of every plane stay. Checked
// over every code point: what Words keeps of one is a letter, a mark, a
// number, a punctuation mark, a symbol, or the one space.
func TestWordsKeepsOnlyAssignedCharacters(t *testing.T) {
	var non []rune
	for r := rune(0xFDD0); r <= 0xFDEF; r++ {
		non = append(non, r)
	}
	for plane := rune(0); plane <= 0x10; plane++ {
		non = append(non, plane<<16|0xFFFE, plane<<16|0xFFFF)
	}
	for _, r := range non {
		if got := Words("a"+string(r)+"b", 200); got != "ab" {
			t.Errorf("Words kept the noncharacter U+%04X: %+q", r, got)
		}
	}
	for _, r := range []rune{'é', 'ж', '中', 0x1F600, 0x20000, 0x1D11E, 0x2A700} {
		if got := Words("a"+string(r)+"b", 200); got != "a"+string(r)+"b" {
			t.Errorf("Words dropped the assigned U+%04X: %+q", r, got)
		}
	}
	for r := rune(0); r <= unicode.MaxRune; r++ {
		if r >= 0xD800 && r <= 0xDFFF {
			continue // not a character a string can hold
		}
		for _, k := range Words("a"+string(r), 4) {
			if k != ' ' && !unicode.In(k, unicode.L, unicode.M, unicode.N, unicode.P, unicode.S) {
				t.Fatalf("Words kept U+%04X (from U+%04X), which is not an assigned character", k, r)
			}
		}
	}
}
