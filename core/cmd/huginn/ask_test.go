package main

import (
	"bufio"
	"strings"
	"testing"
)

// Uninstall's question about gigabytes: only y, yes and Enter are a yes, and
// a closed input is a no. Every answer but n and no was a yes.
func TestAskYes(t *testing.T) {
	for in, want := range map[string]bool{
		"y\n": true, "YES\n": true, "\n": true, " y \r\n": true, "y": true,
		"n\n": false, "No\n": false, "": false, "n": false,
		"keep it\nn\n": false, "nope\n\n": true, "nein\nja\ny\n": true, "what?": false, "\x03\nn\n": false,
	} {
		asked, said := 0, 0
		got := askYes(bufio.NewReader(strings.NewReader(in)), func(string) { asked++ }, func(string) { said++ }, "Also remove it?")
		if got != want {
			t.Errorf("%q: %v", in, got)
		}
		if asked == 0 || said >= asked+1 {
			t.Errorf("%q: asked %d times, said %d", in, asked, said)
		}
	}
}
