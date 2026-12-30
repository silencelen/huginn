package clientkit

import (
	"os"
	"path/filepath"
	"runtime"
	"testing"
)

// Startup files that live in a repository, with a link in the home: the link
// stays, and the file it leads to is the one that changes.
func TestRemoveWritesThroughALink(t *testing.T) {
	if runtime.GOOS == "windows" {
		t.Skip("links need a right there")
	}
	home, repo := t.TempDir(), t.TempDir()
	for name, line := range map[string]string{".bashrc": RCLine, ".zshrc": RCLine, ".profile": ProfileLine} {
		file := filepath.Join(repo, "dot"+name)
		if err := os.WriteFile(file, []byte("alias ll='ls -l'\n"+line+"\n# the end\n"), 0o640); err != nil {
			t.Fatal(err)
		}
		if err := os.Symlink(file, filepath.Join(home, name)); err != nil {
			t.Fatal(err)
		}
	}
	removed, left := Remove(Env{Home: home, GOOS: "linux"})
	if len(removed) != 3 || len(left) != 0 {
		t.Fatalf("removed %q, left %q", removed, left)
	}
	for _, name := range []string{".bashrc", ".zshrc", ".profile"} {
		file := filepath.Join(repo, "dot"+name)
		if to, err := os.Readlink(filepath.Join(home, name)); err != nil || to != file {
			t.Errorf("%s is no link to %s any more: %q %v", name, file, to, err)
		}
		if b, _ := os.ReadFile(file); string(b) != "alias ll='ls -l'\n# the end\n" {
			t.Errorf("%s: %q", file, b)
		}
		if fi, _ := os.Stat(file); fi.Mode().Perm() != 0o640 {
			t.Errorf("%s: mode %v", file, fi.Mode())
		}
	}
	if all, _ := os.ReadDir(repo); len(all) != 3 {
		t.Errorf("something is left beside them: %v", all)
	}
}

// The line in UTF-16 is the one case where an install rewrites the whole file.
func TestInstallWritesThroughALink(t *testing.T) {
	if runtime.GOOS == "windows" {
		t.Skip("links need a right there")
	}
	home, repo := t.TempDir(), t.TempDir()
	file, link := filepath.Join(repo, "profile.ps1"), filepath.Join(home, "profile.ps1")
	if err := os.WriteFile(file, []byte("old"), 0o600); err != nil {
		t.Fatal(err)
	}
	if err := os.Symlink(file, link); err != nil {
		t.Fatal(err)
	}
	if err := replaceFile(link, []byte("new")); err != nil {
		t.Fatal(err)
	}
	b, _ := os.ReadFile(file)
	if to, err := os.Readlink(link); err != nil || to != file || string(b) != "new" {
		t.Fatalf("link %q (%v), file %q", to, err, b)
	}
}
