package notify

import (
	"strings"
	"testing"
	"unicode"
)

// K4 (checker, LOW): Words drops a combining mark with nothing under it, but
// keeps a flood of them on one letter. A reason of "a" + 150 marks (well
// inside the 200-character cap) is drawn as a smear that runs over the lines
// around it: the notice's title "<session> asks to see your screen". The
// session's words should not be able to draw outside their own line.
func TestCheckCombiningMarkFloodIsBounded(t *testing.T) {
	flood := "a" + strings.Repeat("\u0301\u0336\u0352", 50) + " please accept"
	got := Words(flood, 200)
	run, worst := 0, 0
	for _, r := range got {
		if unicode.Is(unicode.M, r) {
			run++
			if run > worst {
				worst = run
			}
		} else {
			run = 0
		}
	}
	if worst > 8 {
		t.Fatalf("Words kept %d combining marks stacked on one letter", worst)
	}
}

// At most two combining marks stay on one letter: enough for any written
// language's accents, never a smear. A mark after a character Words drops
// still counts for the letter it lands on.
func TestWordsKeepAtMostTwoMarksPerLetter(t *testing.T) {
	for _, c := range []struct{ in, want string }{
		{"e\u0301", "e\u0301"},
		{"e\u0301\u0302", "e\u0301\u0302"},
		{"e\u0301\u0302\u0303x", "e\u0301\u0302x"},
		{"a\u0301\u0302\x00\u0303\u200B\u0304b\u0305", "a\u0301\u0302b\u0305"},
		{"o\u0308\u0308\u0308 u\u0308", "o\u0308\u0308 u\u0308"},
		{"\u0301\u0302x", "x"},
	} {
		if got := Words(c.in, 200); got != c.want {
			t.Errorf("Words(%+q) = %+q, want %+q", c.in, got, c.want)
		}
	}
}
