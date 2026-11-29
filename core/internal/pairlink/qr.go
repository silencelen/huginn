package pairlink

import (
	"fmt"
	"strings"

	"rsc.io/qr"
)

// QuietZone is the light margin, in modules, around every QR this package
// makes: the four the standard asks for. It is part of Rows, so a front end
// that draws Rows as they are cannot forget it.
const QuietZone = 4

// QR is a pairing link's QR code (byte mode, error correction M): Size
// modules a side including the quiet zone, and Rows top to bottom, each a
// string of '0' (light) and '1' (dark), Size long. The desktop draws pixels
// from it without a QR library of its own.
type QR struct {
	Size int      `json:"size"`
	Rows []string `json:"rows"`
}

// Encode makes the QR for text (a pairing link: at most MaxLength bytes).
func Encode(text string) (QR, error) {
	if len(text) > MaxLength {
		return QR{}, fmt.Errorf("%d characters is more than a pairing QR carries (%d)", len(text), MaxLength)
	}
	c, err := qr.Encode(text, qr.M)
	if err != nil {
		return QR{}, err
	}
	size := c.Size + 2*QuietZone
	rows := make([]string, size)
	light := strings.Repeat("0", size)
	var b strings.Builder
	for y := range size {
		if y < QuietZone || y >= size-QuietZone {
			rows[y] = light
			continue
		}
		b.Reset()
		for x := range size {
			if c.Black(x-QuietZone, y-QuietZone) { // false outside the code
				b.WriteByte('1')
			} else {
				b.WriteByte('0')
			}
		}
		rows[y] = b.String()
	}
	return QR{Size: size, Rows: rows}, nil
}

// The four colours of the terminal art, set EXPLICITLY for both kinds of
// module: a terminal's own background shows nowhere, so the code scans the
// same on a dark terminal and a light one (dark = black, light = bright white).
const (
	fgDark, fgLight = "30", "97"
	bgDark, bgLight = "40", "107"
	upperHalf       = "▀"
	reset           = "\x1b[0m"
)

// HalfBlocks draws q for a terminal, two module rows to a line: each cell is
// an upper half block, its foreground the upper module and its background the
// lower one. A colour is written when it changes and again at the start of
// every line, and each line ends with a reset, so nothing bleeds past the art.
// An odd last row is paired with a light one.
func (q QR) HalfBlocks() string {
	var b strings.Builder
	dark := func(x, y int) bool { return y < len(q.Rows) && x < len(q.Rows[y]) && q.Rows[y][x] == '1' }
	for y := 0; y < q.Size; y += 2 {
		fg, bg := "", ""
		for x := 0; x < q.Size; x++ {
			wantFG, wantBG := fgLight, bgLight
			if dark(x, y) {
				wantFG = fgDark
			}
			if dark(x, y+1) {
				wantBG = bgDark
			}
			switch {
			case wantFG != fg && wantBG != bg:
				b.WriteString("\x1b[" + wantFG + ";" + wantBG + "m")
			case wantFG != fg:
				b.WriteString("\x1b[" + wantFG + "m")
			case wantBG != bg:
				b.WriteString("\x1b[" + wantBG + "m")
			}
			fg, bg = wantFG, wantBG
			b.WriteString(upperHalf)
		}
		b.WriteString(reset + "\n")
	}
	return b.String()
}
