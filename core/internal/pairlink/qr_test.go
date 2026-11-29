package pairlink

import (
	"fmt"
	"strings"
	"testing"
)

// rowsToMatrix strips q's quiet zone, after checking it is there and light.
func rowsToMatrix(t *testing.T, q QR) [][]bool {
	t.Helper()
	if len(q.Rows) != q.Size {
		t.Fatalf("%d rows for size %d", len(q.Rows), q.Size)
	}
	for y, r := range q.Rows {
		if len(r) != q.Size || strings.Trim(r, "01") != "" {
			t.Fatalf("row %d is %q", y, r)
		}
		for x, c := range r {
			inZone := x < QuietZone || y < QuietZone || x >= q.Size-QuietZone || y >= q.Size-QuietZone
			if inZone && c != '0' {
				t.Fatalf("dark module in the quiet zone at %d,%d", x, y)
			}
		}
	}
	n := q.Size - 2*QuietZone
	m := make([][]bool, n)
	for y := range m {
		m[y] = make([]bool, n)
		for x := range m[y] {
			m[y][x] = q.Rows[y+QuietZone][x+QuietZone] == '1'
		}
	}
	return m
}

func vectorLinks(t *testing.T) []string {
	var out []string
	for _, v := range loadVectors(t).Valid {
		out = append(out, v.Link)
	}
	if len(out) < 3 {
		t.Fatal("too few canonical links in the vectors")
	}
	return out
}

func TestQRRowsDecodeBackToTheLink(t *testing.T) {
	links := vectorLinks(t)
	// The longest a link may be, too.
	long := "huginn://pair?v=1&c=7K3M9QXR2D5T8VWZ4HJN6PBC&fp=" + strings.Repeat("0f", 32) + "&u="
	long += strings.Repeat("a", MaxLength-len(long))
	links = append(links, long)
	for _, l := range links {
		q, err := Encode(l)
		if err != nil {
			t.Fatalf("%d chars: %v", len(l), err)
		}
		got, err := decodeQR(rowsToMatrix(t, q))
		if err != nil {
			t.Fatalf("%d chars, size %d: %v", len(l), q.Size, err)
		}
		if got != l {
			t.Fatalf("decoded\n%q\nwant\n%q", got, l)
		}
	}
}

func TestEncodeRefusesTextPastTheLimit(t *testing.T) {
	if _, err := Encode(strings.Repeat("a", MaxLength+1)); err == nil {
		t.Fatal("encoded 401 characters")
	}
}

// parseHalfBlocks turns the terminal art back into modules: each cell is the
// upper half block with the top module as its foreground and the bottom one
// as its background, BOTH set explicitly on every line.
func parseHalfBlocks(t *testing.T, art string) [][]bool {
	t.Helper()
	if !strings.HasSuffix(art, "\n") {
		t.Fatal("the art does not end its last line")
	}
	lines := strings.Split(strings.TrimSuffix(art, "\n"), "\n")
	var grid [][]bool
	width := -1
	for li, line := range lines {
		if !strings.HasSuffix(line, "\x1b[0m") {
			t.Fatalf("line %d does not reset its colours: %q", li, line)
		}
		line = strings.TrimSuffix(line, "\x1b[0m")
		var top, bot []bool
		fg, bg := -1, -1 // unknown at the start of each line: nothing carries over
		for len(line) > 0 {
			if strings.HasPrefix(line, "\x1b[") {
				end := strings.IndexByte(line, 'm')
				if end < 0 {
					t.Fatalf("line %d: an escape that does not end", li)
				}
				for _, p := range strings.Split(line[2:end], ";") {
					switch p {
					case "30":
						fg = 1
					case "97":
						fg = 0
					case "40":
						bg = 1
					case "107":
						bg = 0
					default:
						t.Fatalf("line %d: colour %q is not one of the four", li, p)
					}
				}
				line = line[end+1:]
				continue
			}
			if !strings.HasPrefix(line, "▀") {
				t.Fatalf("line %d: %q is not a half block", li, line[:1])
			}
			if fg < 0 || bg < 0 {
				t.Fatalf("line %d: a cell drawn before both colours were set", li)
			}
			top, bot = append(top, fg == 1), append(bot, bg == 1)
			line = line[len("▀"):]
		}
		if width < 0 {
			width = len(top)
		} else if len(top) != width {
			t.Fatalf("line %d is %d cells, line 0 %d", li, len(top), width)
		}
		grid = append(grid, top, bot)
	}
	return grid
}

func TestHalfBlocksCarryTheQuietZoneAndDecode(t *testing.T) {
	for _, l := range vectorLinks(t) {
		q, err := Encode(l)
		if err != nil {
			t.Fatal(err)
		}
		g := parseHalfBlocks(t, q.HalfBlocks())
		// size is odd, so the last line's lower half is one more light row.
		if len(g) != q.Size+1 {
			t.Fatalf("%d module rows for size %d", len(g), q.Size)
		}
		for x, dark := range g[q.Size] {
			if dark {
				t.Fatalf("the padding row is dark at %d", x)
			}
		}
		var back QR
		back.Size = q.Size
		for _, r := range g[:q.Size] {
			if len(r) != q.Size {
				t.Fatalf("a row of %d cells for size %d", len(r), q.Size)
			}
			var b strings.Builder
			for _, d := range r {
				fmt.Fprint(&b, map[bool]string{true: "1", false: "0"}[d])
			}
			back.Rows = append(back.Rows, b.String())
		}
		got, err := decodeQR(rowsToMatrix(t, back))
		if err != nil || got != l {
			t.Fatalf("the art decodes to %q, %v", got, err)
		}
	}
}

// The reader is only worth something if it can fail: one data module flipped
// must break a Reed-Solomon check, and the version information (v7 and up)
// must be read, not assumed.
func TestTheTestReaderNoticesAFlippedModule(t *testing.T) {
	var l string // the longest: version 7 or more
	for _, v := range vectorLinks(t) {
		if len(v) > len(l) {
			l = v
		}
	}
	q, err := Encode(l)
	if err != nil {
		t.Fatal(err)
	}
	m := rowsToMatrix(t, q)
	if ver := (len(m) - 17) / 4; ver < 7 {
		t.Fatalf("version %d: this case no longer reaches the version information", ver)
	}
	n := len(m)
	m[n-1][n-1] = !m[n-1][n-1] // the first data bit
	if _, err := decodeQR(m); err == nil || !strings.Contains(err.Error(), "Reed-Solomon") {
		t.Fatalf("a flipped data module: %v", err)
	}
	m[n-1][n-1] = !m[n-1][n-1]
	m[0][n-11] = !m[0][n-11] // version information, top-right copy
	if _, err := decodeQR(m); err == nil || !strings.Contains(err.Error(), "version information") {
		t.Fatalf("a flipped version module: %v", err)
	}
}
