package appd

import "testing"

// Two computers whose names huginn does not take must not both become the same
// one: the apps show rows by name and fold rows of one computer name into one
// device, so the person cannot tell which of the two gets the work.
func TestTwoNamesHuginnDoesNotTakeStandInApart(t *testing.T) {
	for _, p := range [][2]string{{"ПК-АННА", "ПК-ИВАН"}, {"日本", "東京"}, {"büro", "böro"}} {
		if a, b := SafeDeviceName(p[0]), SafeDeviceName(p[1]); a == b {
			t.Errorf("%q and %q are both %q", p[0], p[1], a)
		}
	}
}
