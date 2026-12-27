package tea

import (
	"strings"
	"unicode/utf8"

	"github.com/charmbracelet/x/ansi"
)

// huginn: this file is huginn's own.

// inColumns is a line, from its start on, that comes out in our columns on any
// terminal. Terminals disagree on how wide some signs are, and all that follows
// one in its line would stand elsewhere than we count. So around each of them the
// column is said: the cells it has by our count are cleared, the sign is written
// into them, and what comes after it begins where they end. A line without such a
// sign stays as it is. The width is the window's, 0 when it is not known.
//
// A line can have wrapping off for itself, and then it is left at that.
func inColumns(line string, width int) string {
	if strings.IndexFunc(line, mayBeUnsure) < 0 {
		return line
	}
	var b strings.Builder
	col, off := 0, false
	next := func() (string, int) {
		sign, w, n, _ := ansi.DecodeSequence(line, ansi.NormalState, nil)
		line = line[n:]
		return sign, w
	}
	for line != "" {
		sign, w := next()
		if sign[0] == ansi.ESC {
			off = sign == ansi.ResetAutoWrapMode || off && sign != ansi.SetAutoWrapMode
			var n int
			if move, ok := strings.CutSuffix(sign, "C"); ok { // to the right, as a line's diff does
				for _, c := range strings.TrimPrefix(move, "\x1b[") {
					n = n*10 + int(c-'0')
				}
				col += max(n, 1)
			}
			b.WriteString(sign)
			continue
		}
		for r, _ := utf8.DecodeRuneInString(line); joins(r); r, _ = utf8.DecodeRuneInString(line) {
			more, _ := next()
			sign += more
		}
		if !unsure(sign, w) {
			b.WriteString(sign)
			col += w
			continue
		}
		b.WriteString(ansi.CursorHorizontalAbsolute(col + 1))
		b.WriteString(strings.Repeat(" ", w))
		b.WriteString(ansi.CursorHorizontalAbsolute(col + 1))
		if !off && (width < 1 || col+2*utf8.RuneCountInString(sign) > width) {
			// A terminal may take it over the edge: then not into the next line.
			b.WriteString(ansi.ResetAutoWrapMode + sign + ansi.SetAutoWrapMode)
		} else {
			b.WriteString(sign)
		}
		col += w
		b.WriteString(ansi.CursorHorizontalAbsolute(col + 1))
	}
	return b.String()
}

// unsure tells whether terminals disagree on how wide this sign is: the pictographs
// (many have become two columns wide since Unicode 6), flags and skin tones among
// them, and what is joined of several, a keycap, or a sign that is told to be one.
func unsure(sign string, width int) bool {
	for _, r := range sign {
		if joins(r) || r >= 0x1f000 && r <= 0x1faff {
			return true
		}
	}
	r, _ := utf8.DecodeRuneInString(sign)
	return width == 2 && r >= 0x231a && r <= 0x2bff
}

// joins tells whether r makes another sign of the one before it.
func joins(r rune) bool {
	switch r {
	case 0x200d, 0x20e3, 0xfe0e, 0xfe0f: // the joiner, a keycap's frame, "as text" and "as a picture"
		return true
	}
	return r >= 0x1f3fb && r <= 0x1f3ff // the skin tones
}

// mayBeUnsure is a first look at a letter that costs little.
func mayBeUnsure(r rune) bool {
	return joins(r) || r >= 0x1f000 && r <= 0x1faff || r >= 0x231a && r <= 0x2bff && (r < 0x2500 || r > 0x259f) // without boxes and blocks
}

// unwrapped is how often the lines among these that have wrapping off for
// themselves say so, at their start. 0: there are none.
func unwrapped(lines []string) (n int) {
	for _, l := range lines {
		for ; strings.HasPrefix(l, ansi.ResetAutoWrapMode); n++ {
			l = l[len(ansi.ResetAutoWrapMode):]
		}
		if n > 0 {
			break
		}
	}
	return n
}
