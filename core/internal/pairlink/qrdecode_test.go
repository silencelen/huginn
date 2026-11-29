package pairlink

import (
	"errors"
	"fmt"
)

// A test-only QR reader for what Encode makes: byte mode, ECC level M,
// versions 1-20, no damage. Written from ISO/IEC 18004 independently of the
// encoder, so a matrix that comes back as the link was laid out the way a
// phone's scanner reads it: format and version information in their places,
// the zig-zag order, the mask, the block interleaving and valid Reed-Solomon
// check bytes (every syndrome zero).

// eccM is per version: check bytes per block, then (blocks, data bytes) for
// group 1 and group 2.
var eccM = [21][5]int{
	1: {10, 1, 16, 0, 0}, 2: {16, 1, 28, 0, 0}, 3: {26, 1, 44, 0, 0}, 4: {18, 2, 32, 0, 0},
	5: {24, 2, 43, 0, 0}, 6: {16, 4, 27, 0, 0}, 7: {18, 4, 31, 0, 0}, 8: {22, 2, 38, 2, 39},
	9: {22, 3, 36, 2, 37}, 10: {26, 4, 43, 1, 44}, 11: {30, 1, 50, 4, 51}, 12: {22, 6, 36, 2, 37},
	13: {22, 8, 37, 1, 38}, 14: {24, 4, 40, 5, 41}, 15: {24, 5, 41, 5, 42}, 16: {28, 7, 45, 3, 46},
	17: {28, 10, 46, 1, 47}, 18: {26, 9, 43, 4, 44}, 19: {26, 3, 44, 11, 45}, 20: {26, 3, 41, 13, 42},
}

var alignAt = [21][]int{
	2: {6, 18}, 3: {6, 22}, 4: {6, 26}, 5: {6, 30}, 6: {6, 34}, 7: {6, 22, 38}, 8: {6, 24, 42},
	9: {6, 26, 46}, 10: {6, 28, 50}, 11: {6, 30, 54}, 12: {6, 32, 58}, 13: {6, 34, 62},
	14: {6, 26, 46, 66}, 15: {6, 26, 48, 70}, 16: {6, 26, 50, 74}, 17: {6, 30, 54, 78},
	18: {6, 30, 56, 82}, 19: {6, 30, 58, 86}, 20: {6, 34, 62, 90},
}

func bch(data, gen uint32, genBits uint) uint32 {
	r := data << (genBits - 1)
	for i := 31; i >= int(genBits-1); i-- {
		if r&(1<<uint(i)) != 0 {
			r ^= gen << (uint(i) - (genBits - 1))
		}
	}
	return data<<(genBits-1) | r
}

// decodeQR reads m (true = dark, m[y][x], no quiet zone).
func decodeQR(m [][]bool) (string, error) {
	n := len(m)
	if n < 21 || (n-17)%4 != 0 {
		return "", fmt.Errorf("size %d is no QR size", n)
	}
	ver := (n - 17) / 4
	if ver > 20 {
		return "", fmt.Errorf("version %d is past this reader", ver)
	}
	at := func(x, y int) bool { return m[y][x] }
	bit := func(b bool) uint32 {
		if b {
			return 1
		}
		return 0
	}

	// Finder patterns: a 7x7 ring, a white ring, a 3x3 core.
	for _, c := range [][2]int{{0, 0}, {n - 7, 0}, {0, n - 7}} {
		for dy := 0; dy < 7; dy++ {
			for dx := 0; dx < 7; dx++ {
				ring := max(abs(dx-3), abs(dy-3))
				if want := ring != 2; at(c[0]+dx, c[1]+dy) != want {
					return "", fmt.Errorf("finder at %v broken at %d,%d", c, dx, dy)
				}
			}
		}
	}
	// Timing patterns.
	for i := 8; i < n-8; i++ {
		if at(i, 6) != (i%2 == 0) || at(6, i) != (i%2 == 0) {
			return "", fmt.Errorf("timing pattern broken at %d", i)
		}
	}
	if !at(8, n-8) {
		return "", errors.New("the dark module is missing")
	}

	// Format information, both copies (bit i as in the standard's figure).
	var f1, f2 uint32
	for i := 0; i <= 5; i++ {
		f1 |= bit(at(8, i)) << uint(i)
	}
	f1 |= bit(at(8, 7)) << 6
	f1 |= bit(at(8, 8)) << 7
	f1 |= bit(at(7, 8)) << 8
	for i := 9; i < 15; i++ {
		f1 |= bit(at(14-i, 8)) << uint(i)
	}
	for i := 0; i < 8; i++ {
		f2 |= bit(at(n-1-i, 8)) << uint(i)
	}
	for i := 8; i < 15; i++ {
		f2 |= bit(at(8, n-15+i)) << uint(i)
	}
	if f1 != f2 {
		return "", fmt.Errorf("the two format copies differ: %015b %015b", f1, f2)
	}
	mask := -1
	for mk := 0; mk < 8; mk++ { // level M is 00
		if bch(uint32(mk), 0x537, 11)^0x5412 == f1 {
			mask = mk
		}
	}
	if mask < 0 {
		return "", fmt.Errorf("format %015b is not level M with any mask", f1)
	}

	// Version information from version 7 up, both copies.
	if ver >= 7 {
		want := bch(uint32(ver), 0x1f25, 13)
		for i := 0; i < 18; i++ {
			a, b := n-11+i%3, i/3
			if bit(at(a, b)) != (want>>uint(i))&1 || bit(at(b, a)) != (want>>uint(i))&1 {
				return "", fmt.Errorf("version information bit %d wrong", i)
			}
		}
	}

	// What is not data.
	fn := make([][]bool, n)
	for y := range fn {
		fn[y] = make([]bool, n)
	}
	rect := func(x0, y0, w, h int) {
		for y := y0; y < y0+h; y++ {
			for x := x0; x < x0+w; x++ {
				if x >= 0 && y >= 0 && x < n && y < n {
					fn[y][x] = true
				}
			}
		}
	}
	rect(0, 0, 9, 9)
	rect(n-8, 0, 8, 9)
	rect(0, n-8, 9, 8)
	rect(6, 0, 1, n)
	rect(0, 6, n, 1)
	if ver >= 7 {
		rect(n-11, 0, 3, 6)
		rect(0, n-11, 6, 3)
	}
	al := alignAt[ver]
	for i, ay := range al {
		for j, ax := range al {
			if (i == 0 && j == 0) || (i == 0 && j == len(al)-1) || (i == len(al)-1 && j == 0) {
				continue // under a finder
			}
			rect(ax-2, ay-2, 5, 5)
		}
	}

	// Zig-zag from the bottom right, two columns at a time, skipping column 6.
	var bits []bool
	for right := n - 1; right >= 1; right -= 2 {
		if right == 6 {
			right = 5
		}
		for vert := 0; vert < n; vert++ {
			for j := 0; j < 2; j++ {
				x := right - j
				y := vert
				if (right+1)&2 == 0 {
					y = n - 1 - vert
				}
				if fn[y][x] {
					continue
				}
				v := at(x, y)
				if maskBit(mask, x, y) {
					v = !v
				}
				bits = append(bits, v)
			}
		}
	}
	e := eccM[ver]
	total := e[1]*(e[2]+e[0]) + e[3]*(e[4]+e[0])
	if len(bits)/8 != total {
		return "", fmt.Errorf("version %d holds %d codewords by its layout, %d by the table", ver, len(bits)/8, total)
	}
	cw := make([]byte, total)
	for i := range cw {
		for k := 0; k < 8; k++ {
			if bits[i*8+k] {
				cw[i] |= 1 << uint(7-k)
			}
		}
	}

	// De-interleave the blocks and check each one's Reed-Solomon bytes.
	nb := e[1] + e[3]
	blocks := make([][]byte, nb)
	lens := make([]int, nb)
	for b := range nb {
		lens[b] = e[2]
		if b >= e[1] {
			lens[b] = e[4]
		}
	}
	k := 0
	for i := 0; i < max(e[2], e[4]); i++ {
		for b := range nb {
			if i < lens[b] {
				blocks[b] = append(blocks[b], cw[k])
				k++
			}
		}
	}
	for i := 0; i < e[0]; i++ {
		for b := range nb {
			blocks[b] = append(blocks[b], cw[k])
			k++
		}
	}
	var data []byte
	for b := range nb {
		if !rsValid(blocks[b], e[0]) {
			return "", fmt.Errorf("block %d fails its Reed-Solomon check", b)
		}
		data = append(data, blocks[b][:lens[b]]...)
	}

	// One byte-mode segment.
	r := bitReader{b: data}
	if mode := r.read(4); mode != 4 {
		return "", fmt.Errorf("mode %04b, not byte mode", mode)
	}
	cb := 8
	if ver >= 10 {
		cb = 16
	}
	cnt := r.read(cb)
	out := make([]byte, cnt)
	for i := range out {
		out[i] = byte(r.read(8))
	}
	if r.over {
		return "", errors.New("the count runs past the data")
	}
	return string(out), nil
}

func maskBit(mask, x, y int) bool {
	switch mask {
	case 0:
		return (x+y)%2 == 0
	case 1:
		return y%2 == 0
	case 2:
		return x%3 == 0
	case 3:
		return (x+y)%3 == 0
	case 4:
		return (x/3+y/2)%2 == 0
	case 5:
		return x*y%2+x*y%3 == 0
	case 6:
		return (x*y%2+x*y%3)%2 == 0
	}
	return ((x+y)%2+x*y%3)%2 == 0
}

// rsValid: the block, as a polynomial over GF(256) (0x11d), vanishes at
// alpha^0 .. alpha^(ec-1).
func rsValid(block []byte, ec int) bool {
	var exp [512]byte
	var log [256]int
	x := 1
	for i := 0; i < 255; i++ {
		exp[i] = byte(x)
		log[x] = i
		x <<= 1
		if x&0x100 != 0 {
			x ^= 0x11d
		}
	}
	for i := 255; i < 512; i++ {
		exp[i] = exp[i-255]
	}
	mul := func(a, b byte) byte {
		if a == 0 || b == 0 {
			return 0
		}
		return exp[log[a]+log[b]]
	}
	for i := 0; i < ec; i++ {
		var s byte
		for _, c := range block {
			s = mul(s, exp[i]) ^ c
		}
		if s != 0 {
			return false
		}
	}
	return true
}

type bitReader struct {
	b    []byte
	pos  int
	over bool
}

func (r *bitReader) read(n int) int {
	v := 0
	for range n {
		if r.pos >= len(r.b)*8 {
			r.over = true
			return 0
		}
		v = v<<1 | int(r.b[r.pos/8]>>uint(7-r.pos%8)&1)
		r.pos++
	}
	return v
}

func abs(a int) int {
	if a < 0 {
		return -a
	}
	return a
}
