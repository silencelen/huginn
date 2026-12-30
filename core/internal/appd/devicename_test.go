package appd

import (
	"os"
	"regexp"
	"strings"
	"testing"
)

// The rule here is appd's own, word for word: a name taken here and refused
// there is a computer that drops out later.
func TestDeviceNameRuleIsTheServersOwn(t *testing.T) {
	src, err := os.ReadFile("../../../server/appd/lib/devices.js")
	if err != nil {
		t.Skip("no server beside the core here")
	}
	m := regexp.MustCompile(`const NAME_RE = /(.+)/;`).FindSubmatch(src)
	if m == nil || string(m[1]) != deviceNameRE.String() {
		t.Fatalf("the server's rule is %q, here it is %q", m, deviceNameRE)
	}
}

func TestSafeDeviceName(t *testing.T) {
	for in, want := range map[string]string{
		"box": "box", " my box ": "my box", "a/b & <c>": "a-b-c", "": "computer", "日本": "computer-cf2abf",
		"büro": "b-ro-2616f0", strings.Repeat("x", 38) + "é": strings.Repeat("x", 33) + "-e1b69a",
		"_x": "x", "Alex's MacBook Pro": "Alex-s MacBook Pro", strings.Repeat("é", 90): "computer-8177f0",
		strings.Repeat("x", 60): strings.Repeat("x", 40), "x\n": "x", "a--b/": "a-b",
	} {
		got := SafeDeviceName(in)
		if got != want || !DeviceNameOK(got) {
			t.Errorf("%q: %q, want %q", in, got, want)
		}
	}
}
