package notify

import "testing"

// L4 (checker, LOW): Words says unassigned characters go, but its allow-list
// ends in unicode.C, and Go's C table covers every unassigned code point
// (Cn) as well as Cc/Cf/Co/Cs. So any code point this Go's Unicode tables do
// not know yet (assigned since, and given a meaning by the OS that draws the
// notice) and the noncharacters reach a notice, a tooltip and a menu row as
// they came. Every assigned code point is handled (checked exhaustively).
func TestCheckWordsDropsUnassignedCodePoints(t *testing.T) {
	for _, r := range []rune{0x0378, 0x0590, 0xFDD0, 0xFFFE, 0x2FFFF, 0x10FFFF} {
		if got := Words("a"+string(r)+"b", 200); got != "ab" {
			t.Errorf("Words kept the unassigned U+%04X: %+q", r, got)
		}
	}
}
