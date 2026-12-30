package main

import (
	"encoding/json"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"runtime"
	"strings"
	"sync/atomic"
	"testing"
	"time"
)

// printed runs f and returns what it wrote on stdout and stderr.
func printed(t *testing.T, f func() int) (string, int) {
	t.Helper()
	r, w, err := os.Pipe()
	if err != nil {
		t.Fatal(err)
	}
	out, errOut := os.Stdout, os.Stderr
	os.Stdout, os.Stderr = w, w
	code := f()
	os.Stdout, os.Stderr = out, errOut
	w.Close()
	b, _ := io.ReadAll(r)
	return string(b), code
}

func TestWholeRoot(t *testing.T) {
	if runtime.GOOS == "windows" {
		t.Skip("POSIX paths")
	}
	base, _ := filepath.EvalSymlinks(t.TempDir())
	t.Setenv("HOME", base)
	odd := filepath.Join(base, `My "work" für alle's`)
	for _, d := range []string{odd, filepath.Join(base, "proj", "sub")} {
		if err := os.MkdirAll(d, 0o755); err != nil {
			t.Fatal(err)
		}
	}
	link := filepath.Join(base, "link")
	file := filepath.Join(base, "file")
	os.Symlink(odd, link)
	os.Symlink(filepath.Join(base, "nowhere"), filepath.Join(base, "dangling"))
	os.WriteFile(file, nil, 0o600)
	t.Chdir(filepath.Join(base, "proj"))
	for in, want := range map[string]string{
		".": filepath.Join(base, "proj"), "sub/": filepath.Join(base, "proj", "sub"), "..": base,
		"~": base, "~/proj": filepath.Join(base, "proj"), odd: odd, link + "/": link, "": "", "  ": "", "/": "/",
	} {
		if got, err := wholeRoot(in); err != nil || got != want {
			t.Errorf("--root %q: %q %v, want %q", in, got, err, want)
		}
	}
	for _, bad := range []string{file, "/nonexistent", "sub/x", filepath.Join(base, "dangling"), "~nobody", "a\x00b"} {
		if got, err := wholeRoot(bad); err == nil {
			t.Errorf("--root %q was taken as %q", bad, got)
		}
	}
	// From a folder that is gone, only a whole path means anything.
	gone := filepath.Join(base, "gone")
	os.Mkdir(gone, 0o755)
	t.Chdir(gone)
	os.Remove(gone)
	if got, err := wholeRoot("."); err == nil || !strings.Contains(err.Error(), "gone") {
		t.Errorf("in a deleted folder --root . was %q, %v", got, err)
	}
	if got, err := wholeRoot(odd); err != nil || got != odd {
		t.Errorf("in a deleted folder a whole path was %q, %v", got, err)
	}
}

// deviceCore answers as the core does: first the moment before, then `then`.
func deviceCore(t *testing.T, first, then string) *atomic.Value {
	t.Helper()
	if runtime.GOOS == "windows" {
		t.Skip("the fake core listens on a unix socket path")
	}
	var sent atomic.Value
	var gets atomic.Int32
	fakeCore(t, http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		if r.Method == http.MethodPatch {
			b, _ := io.ReadAll(r.Body)
			sent.Store(string(b))
			io.WriteString(w, first)
			return
		}
		if gets.Add(1) < 3 {
			io.WriteString(w, first)
			return
		}
		io.WriteString(w, then)
	}))
	oc, of := confirmWait, failWait
	confirmWait, failWait = 5*time.Second, 10*time.Millisecond
	t.Cleanup(func() { confirmWait, failWait = oc, of })
	return &sent
}

const settingsWork = `"settings":{"enabled":true,"name":"box","scope":"work","root":"/srv"}`

// `huginn device on` ends with what huginn confirmed, not with the moment
// before ("on (Off)") or with what was typed.
func TestDeviceOnSaysWhatHuginnConfirmed(t *testing.T) {
	sent := deviceCore(t, `{"status":{"note":"Turning on"},"confirmed":false,`+settingsWork+`}`,
		`{"status":{"enabled":true,"enrolled":true,"deviceId":"d1","note":"Waiting for work","row":{"name":"box","scope":"work","root":"/srv"}},"confirmed":true,`+settingsWork+`}`)
	root := t.TempDir()
	t.Chdir(root)
	out, code := printed(t, func() int { return deviceOn([]string{"--name", "box", "--root", "."}) })
	if code != 0 || !strings.Contains(out, "Huginn has it: box, scope work") || !strings.Contains(out, "root /srv") || strings.Contains(out, "Turning on") {
		t.Fatalf("%d %s", code, out)
	}
	var in struct{ Root string }
	json.Unmarshal([]byte(sent.Load().(string)), &in)
	if !filepath.IsAbs(in.Root) || filepath.Base(in.Root) != filepath.Base(root) {
		t.Fatalf("the core was sent the root %q", in.Root)
	}
}

func TestDeviceOnSaysWhenHuginnHasNotConfirmed(t *testing.T) {
	deviceCore(t, `{"status":{"note":"Turning on"},"confirmed":false,`+settingsWork+`}`,
		`{"status":{"enabled":true,"note":"Not reaching huginn: connection refused"},"confirmed":false,`+settingsWork+`}`)
	out, code := printed(t, func() int { return deviceOn(nil) })
	if code != 0 || !strings.Contains(out, "has not confirmed it yet: Not reaching huginn: connection refused.") || strings.Contains(out, "Huginn has it") {
		t.Fatalf("%d %s", code, out)
	}
}

// A core older than this says nothing of it: no wait, and no claim.
func TestDeviceOnWithAnOlderCore(t *testing.T) {
	old := `{"status":{"enabled":true,"enrolled":true,"deviceId":"d1","note":"Waiting for work"},` + settingsWork + `}`
	deviceCore(t, old, `not asked for`)
	out, code := printed(t, func() int { return deviceOn(nil) })
	if code != 0 || !strings.Contains(out, "scope work") || strings.Contains(out, "confirm") || strings.Contains(out, "Huginn has it") {
		t.Fatalf("%d %s", code, out)
	}
}

func TestDeviceOnRefusesARootThatIsNoFolder(t *testing.T) {
	sent := deviceCore(t, `{}`, `{}`)
	out, code := printed(t, func() int { return deviceOn([]string{"--root", "/nonexistent"}) })
	if code == 0 || !strings.Contains(out, "no folder /nonexistent") || !strings.Contains(out, "Nothing was changed") || sent.Load() != nil {
		t.Fatalf("%d %s", code, out)
	}
}

func TestDeviceSaysTheCoresWarnings(t *testing.T) {
	deviceCore(t, `{"status":{},`+settingsWork+`,"warnings":["huginn does not take the name \"a/b\""]}`, `{}`)
	if out, _ := printed(t, deviceStatus); !strings.Contains(out, `does not take the name "a/b"`) {
		t.Fatal(out)
	}
}
