package notify

import (
	"strings"
	"testing"
	"unicode"
)

func TestCheckWordsEveryCodePoint(t *testing.T) {
	for r := rune(0); r <= 0x10FFFF; r++ {
		if r >= 0xD800 && r <= 0xDFFF {
			continue
		}
		out := Words("a"+string(r)+"b", 50)
		for _, o := range out {
			if o == 'a' || o == 'b' || o == ' ' || o == apos || o == '⟨' || o == '⟩' {
				continue
			}
			ok := unicode.In(o, unicode.L, unicode.M, unicode.N, unicode.P, unicode.S) && !noncharacter(o) &&
				!unicode.Is(unicode.Other_Default_Ignorable_Code_Point, o)
			if !ok || unicode.In(o, unicode.Cc, unicode.Cf, unicode.Co, unicode.Cs, unicode.Cn) {
				t.Fatalf("U+%04X survived as U+%04X", r, o)
			}
		}
		if strings.ContainsRune(out, 0) {
			t.Fatalf("NUL")
		}
	}
}

func TestCheckWordsMarkCap(t *testing.T) {
	in := "e\u0301\u0302\u0303\u200d\u0304\u0305 \u0301\u0302x\u0301\ufe0f\u0301\u0301"
	out := Words(in, 100)
	run, worst := 0, 0
	for _, r := range out {
		if unicode.Is(unicode.M, r) {
			run++
			if run > worst {
				worst = run
			}
		} else {
			run = 0
		}
	}
	if worst > 2 {
		t.Fatalf("%q has %d marks in a row", out, worst)
	}
}
