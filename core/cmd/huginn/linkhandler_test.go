package main

import (
	"os"
	"path/filepath"
	"testing"
)

// Uninstalling takes exactly our own name out of the list of what opens which link.
func TestTheLinkHandlerGoesAndNothingElse(t *testing.T) {
	const ours = "huginn-desktop-kt.desktop"
	for name, c := range map[string]struct{ was, is string }{
		"ours alone":    {"[Default Applications]\nx-scheme-handler/huginn=" + ours + "\ntext/html=firefox.desktop\n", "[Default Applications]\ntext/html=firefox.desktop\n"},
		"with a ;":      {"[Default Applications]\nx-scheme-handler/huginn=" + ours + ";\n", "[Default Applications]\n"},
		"with others":   {"x-scheme-handler/huginn=a.desktop;" + ours + ";b.desktop\n", "x-scheme-handler/huginn=a.desktop;b.desktop;\n"},
		"two sections":  {"[Default Applications]\nx-scheme-handler/huginn=" + ours + "\n\n[Added Associations]\nx-scheme-handler/huginn=" + ours + ";\n# mine\n", "[Default Applications]\n\n[Added Associations]\n# mine\n"},
		"not ours":      {"x-scheme-handler/huginn=other.desktop\nx-scheme-handler/huginn2=" + ours + "\n#x-scheme-handler/huginn=" + ours + "\n", ""},
		"a longer name": {"x-scheme-handler/huginn=my-" + ours + ";" + ours + ".bak\n", ""},
		"line ends":     {"[A]\r\nx-scheme-handler/huginn=" + ours + "\r\nb=c", "[A]\r\nb=c"},
		"spaces":        {"x-scheme-handler/huginn = " + ours + " ;\nb=c\n", "b=c\n"},
		"empty":         {"", ""},
	} {
		dir := t.TempDir()
		p := filepath.Join(dir, "mimeapps.list")
		os.WriteFile(p, []byte(c.was), 0o640)
		want, hits := c.is, true
		if want == "" {
			want, hits = c.was, false
		}
		hit, err := dropLinkHandler(p)
		b, rerr := os.ReadFile(p)
		if hit != hits || err != nil || rerr != nil || string(b) != want {
			t.Errorf("%s: %v %v %v, now %q", name, hit, err, rerr, b)
		}
		if fi, _ := os.Stat(p); fi != nil && fi.Mode().Perm() != 0o640 {
			t.Errorf("%s: its mode is %v", name, fi.Mode())
		}
		if l, _ := os.ReadDir(dir); len(l) != 1 {
			t.Errorf("%s: %d files are left", name, len(l))
		}
	}
	dir := t.TempDir()
	alone, link := filepath.Join(dir, "alone"), filepath.Join(dir, "link")
	os.WriteFile(alone, []byte("x-scheme-handler/huginn="+ours+"\n"), 0o600)
	os.Symlink(alone, link)
	if hit, err := dropLinkHandler(link); hit || err != nil {
		t.Errorf("a link was written through: %v %v", hit, err)
	}
	if hit, err := dropLinkHandler(alone); !hit || err != nil {
		t.Errorf("alone: %v %v", hit, err)
	}
	if _, err := os.Lstat(alone); !os.IsNotExist(err) {
		t.Error("a file with nothing left in it stays")
	}
	if hit, err := dropLinkHandler(filepath.Join(dir, "none")); hit || err != nil {
		t.Errorf("no file: %v %v", hit, err)
	}
}
