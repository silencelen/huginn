package main

import (
	"flag"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"runtime"
	"strings"
	"sync/atomic"
	"testing"
)

// asked is a core that counts what reaches it.
func asked(t *testing.T) *atomic.Int32 {
	t.Helper()
	if runtime.GOOS == "windows" {
		t.Skip("the fake core listens on a unix socket path")
	}
	home := t.TempDir()
	for _, v := range []string{"HOME", "XDG_CONFIG_HOME", "XDG_DATA_HOME", "XDG_STATE_HOME", "XDG_CACHE_HOME", "PATH"} {
		t.Setenv(v, home)
	}
	var n atomic.Int32
	fakeCore(t, http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		n.Add(1)
		w.Header().Set("Content-Type", "application/json")
		io.WriteString(w, `{"status":{},"settings":{}}`)
	}))
	return &n
}

// ⚠ What installs, starts or removes is asked of the pure check only, and never run
// here: a fault in the check would otherwise do it to the computer the test runs on.
func TestAWordTooManyIsFound(t *testing.T) {
	for line, want := range map[string]string{
		"device off x": "x", "device status x": "x", "device on work": "work", "device enrol work": "work",
		"device on --name n own --scope own": "own", "device on --scope=work own": "own", "device on -scope work own": "own",
		"device on --act-while-locked own": "own", "device on -- own": "own",
		"core status x": "x", "core start x": "x", "core update x": "x", "core uninstall x": "x", "core uninstall --yes": "--yes",
		"core install x": "x", "core install --tray x": "x", "core install --logon s4u x": "x",
		"core pair --url https://192.0.2.5:8787 x": "x", "core tray show x": "x",
		"core route list x": "x", "core route add https://192.0.2.5:8787 x": "x", "core route add a --name n x": "x",
		"core route remove a x": "x", "core route pin none x": "x", "core route auto on x": "x",
		"setup ssh x": "x", "setup ssh --host 192.0.2.5 x": "x", "skills remove x": "x", "console x": "x",
		// And what is right stays right.
		"device off": "", "device on --scope work --root /a --name n --act-while-locked": "", "core route add a --name n --kind lan": "",
		"core install --tray --logon s4u --report /a": "", "core tray --at-login": "", "core run": "", "core run x": "", "console --probe": "",
		"device": "", "core": "", "device print-argv a b c": "",
	} {
		word, usage, found := tooMany(strings.Fields(line))
		if word != want || found != (want != "") || found && !strings.HasPrefix(usage, strings.Fields(line)[0]) {
			t.Errorf("%s: %q, usage %q, want %q", line, word, usage, want)
		}
	}
	if word, _, found := tooMany([]string{"device", "off", ""}); word != "" || !found {
		t.Error("an empty word is a word too")
	}
}

func TestAWordTooManyIsRefusedBeforeTheCoreIsAsked(t *testing.T) {
	n := asked(t)
	for word, line := range map[string][]string{
		"x": {"device", "off", "x"}, "work": {"device", "on", "work"}, "y": {"device", "status", "y"}, "": {"device", "off", ""},
		"z": {"core", "status", "z"}, "own": {"core", "route", "auto", "on", "own"}, "a [2Jb": {"device", "off", "a\x1b[2Jb"},
	} {
		out, code := printed(t, func() int { return run(line) })
		if code != 2 || !strings.Contains(out, "'"+word+"' is one word too many") || !strings.Contains(out, "usage: huginn "+line[0]) {
			t.Errorf("%q: exit %d, said %q", line, code, out)
		}
	}
	if n.Load() != 0 {
		t.Errorf("the core was asked %d times", n.Load())
	}
	if out, code := printed(t, func() int { return run([]string{"device", "off"}) }); code != 0 || n.Load() != 1 {
		t.Errorf("device off: exit %d, %d requests, said %q", code, n.Load(), out)
	}
}

func TestAWrongOptionIsSaidInWords(t *testing.T) {
	for line, want := range map[string]string{
		"--scpoe work": "there is no option --scpoe", "--scope": "--scope needs a value", "--tray=maybe": "--tray does not take that value",
	} {
		out, _ := printed(t, func() int {
			fs := flag.NewFlagSet("core install", flag.ContinueOnError)
			fs.String("scope", "", "")
			fs.Bool("tray", false, "")
			if parseFlags(fs, strings.Fields(line), "core install [options]") {
				t.Errorf("%s was taken", line)
			}
			return 0
		})
		if !strings.Contains(out, "huginn core install: "+want+"\n") || !strings.Contains(out, "usage: huginn core install") || strings.Contains(out, "Usage of") {
			t.Errorf("%s: said %q", line, out)
		}
	}
	n := asked(t)
	if out, code := printed(t, func() int { return run([]string{"device", "on", "--scpoe", "work"}) }); code != 2 || n.Load() != 0 || !strings.Contains(out, "there is no option --scpoe") {
		t.Errorf("device on --scpoe: exit %d, %d requests, said %q", code, n.Load(), out)
	}
}

func TestHelpBehindASubVerbIsItsRows(t *testing.T) {
	n := asked(t)
	for line, want := range map[string][2]string{
		"core pair --help":          {"huginn core pair --url URL", "huginn core start"},
		"core pair -h":              {"huginn core pair --url URL", "huginn core start"},
		"core pair --url x --help":  {"huginn core pair --url URL", "huginn core start"},
		"core --help":               {"huginn core start", "huginn device"},
		"device on --help":          {"--act-while-locked", "huginn device off"},
		"device status --help":      {"huginn device [status]", "huginn device off"},
		"device --help":             {"huginn device off", "huginn core"},
		"device enrol --help":       {"--act-while-locked", "huginn device off"},
		"setup ssh --help":          {"huginn setup ssh", "huginn core"},
		"doctor --help":             {"huginn doctor [--json]", "huginn core"},
		"uninstall --all --help":    {"huginn uninstall", "huginn core install"},
		"skills --help":             {"huginn skills", "huginn core install"},
		"core route add x --help":   {"huginn core route", "huginn core start"},
		"core no-such-thing --help": {"huginn core start", "huginn device"},
		"core update --help":        {"huginn core update", "huginn core start"},
		"console --help":            {"huginn console", "huginn core"},
	} {
		// Asked first and printed alone: these lines never reach their verbs here.
		if !helpAsked(strings.Fields(line)) {
			t.Errorf("%s: not seen as a question", line)
			continue
		}
		var b strings.Builder
		printHelp(&b, strings.Fields(line))
		out := b.String()
		if !strings.Contains(out, want[0]) || strings.Contains(out, want[1]) || strings.Contains(out, "Usage of") {
			t.Errorf("%s: said %q", line, out)
		}
	}
	if out, code := printed(t, func() int { return run([]string{"device", "on", "--help"}) }); code != 0 || n.Load() != 0 || !strings.Contains(out, "--act-while-locked") {
		t.Errorf("device on --help: exit %d, %d requests, said %q", code, n.Load(), out)
	}
	if helpAsked([]string{"device", "print-argv", "--help"}) || helpAsked([]string{"ls", "--help"}) {
		t.Error("another program's words are not a question to the core")
	}
}

func TestClaudeHasToBeAProgramThatCanBeRun(t *testing.T) {
	if runtime.GOOS == "windows" {
		t.Skip("what can be run is told by the name there")
	}
	dir := t.TempDir()
	good := filepath.Join(dir, "a claude")
	os.WriteFile(good, []byte("#!/bin/sh\n"), 0o755)
	os.WriteFile(filepath.Join(dir, "text"), []byte("x"), 0o644)
	os.Symlink(filepath.Join(dir, "gone"), filepath.Join(dir, "dangling"))
	t.Chdir(dir)
	n := asked(t)
	t.Setenv("HOME", dir)
	t.Setenv("PATH", dir)
	for _, p := range []string{"/no/such/claude", dir, "text", "./text", "dangling", "claude", "~/claude", "./a claude/"} {
		out, code := printed(t, func() int { return run([]string{"device", "on", "--claude", p}) })
		if code != 2 || !strings.Contains(out, "--claude") || !strings.Contains(out, "Nothing was changed.") {
			t.Errorf("%q: exit %d, said %q", p, code, out)
		}
	}
	if n.Load() != 0 {
		t.Errorf("the core was asked %d times", n.Load())
	}
	for _, p := range []string{good, "./a claude", "a claude", "~/a claude"} {
		if got, err := wholeClaude(p); err != nil || got != good {
			t.Errorf("%q: %q, %v", p, got, err)
		}
	}
	if got, err := wholeClaude("  "); err != nil || got != "" {
		t.Errorf("nothing takes the setting away: %q, %v", got, err)
	}
}
