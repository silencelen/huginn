//go:build linux

package main

import (
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"strconv"
	"strings"
	"syscall"
	"testing"
	"time"
)

// aloneMachine puts this very program at the core's place of a made-up
// person's folder, and starts it with no service. It returns the pids of the
// cores that run from there.
func aloneMachine(t *testing.T) (cores func() []int, run string) {
	t.Helper()
	exe := filepath.Join(t.TempDir(), "built")
	goTool, err := exec.LookPath("go")
	if err != nil {
		t.Skip("no go here")
	}
	if out, err := exec.Command(goTool, "build", "-o", exe, ".").CombinedOutput(); err != nil {
		t.Fatalf("%v: %s", err, out)
	}
	_, sock := scratchMachine(t)
	run = filepath.Dir(filepath.Dir(sock))
	at := filepath.Join(os.Getenv("HOME"), ".local", "share", "huginn", "versions", "9.9.9", "huginn")
	os.MkdirAll(filepath.Dir(at), 0o700)
	b, _ := os.ReadFile(exe)
	if err := os.WriteFile(at, b, 0o755); err != nil {
		t.Fatal(err)
	}
	os.Symlink("versions/9.9.9", filepath.Join(os.Getenv("HOME"), ".local", "share", "huginn", "current"))
	os.MkdirAll(filepath.Join(os.Getenv("HOME"), ".local", "bin"), 0o700)
	os.Symlink(filepath.Join(os.Getenv("HOME"), ".local", "share", "huginn", "current", "huginn"), filepath.Join(os.Getenv("HOME"), ".local", "bin", "huginn"))
	cores = func() []int {
		var pids []int
		ents, _ := os.ReadDir("/proc")
		for _, e := range ents {
			pid, err := strconv.Atoi(e.Name())
			if err != nil {
				continue
			}
			if p, err := os.Readlink(fmt.Sprintf("/proc/%d/exe", pid)); err == nil && strings.TrimSuffix(p, " (deleted)") == at {
				if st, _ := os.ReadFile(fmt.Sprintf("/proc/%d/stat", pid)); !strings.Contains(string(st), ") Z ") {
					pids = append(pids, pid)
				}
			}
		}
		return pids
	}
	t.Cleanup(func() {
		for _, p := range cores() {
			syscall.Kill(p, syscall.SIGKILL)
		}
	})
	if rc, out := startQuietly(t); rc != 0 {
		t.Fatalf("it did not start: %s", out)
	}
	if n := len(cores()); n != 1 {
		t.Fatalf("%d cores run", n)
	}
	return cores, run
}

func within(d time.Duration, ok func() bool) bool {
	for end := time.Now().Add(d); time.Now().Before(end); time.Sleep(50 * time.Millisecond) {
		if ok() {
			return true
		}
	}
	return ok()
}

// "is running until you sign out": signing out takes the runtime folder away,
// and on most systems no process. The next sign-in finds no socket and starts
// another core, and the first goes on taking work for this computer with the
// settings it had, where no switch reaches it.
func TestCoreWithNoServiceIsNotStillThereAfterSigningOutAndIn(t *testing.T) {
	cores, run := aloneMachine(t)
	first := cores()[0]
	os.RemoveAll(filepath.Join(run, "huginn"))
	if rc, out := startQuietly(t); rc != 0 {
		t.Fatalf("the second start: %s", out)
	}
	if !within(8*time.Second, func() bool { return len(cores()) == 1 }) {
		t.Fatalf("two cores serve this person: %v, the first of them is %d", cores(), first)
	}
}

// The way back from a core that nothing but this started.
func TestCoreUninstallStopsACoreWithNoService(t *testing.T) {
	cores, _ := aloneMachine(t)
	rep, err := coreUninstallReport()
	if err != nil {
		t.Fatal(err)
	}
	if !within(5*time.Second, func() bool { return len(cores()) == 0 }) {
		t.Fatalf("it says %q, and the core runs on: %v", rep.String(), cores())
	}
}

// The console's "restart", and an update's: with no service nobody starts it again.
func TestCoreWithNoServiceComesBackFromARestart(t *testing.T) {
	cores, _ := aloneMachine(t)
	first := cores()[0]
	if _, err := call("POST", "/core/restart", nil, nil); err != nil {
		t.Fatal(err)
	}
	if !within(8*time.Second, func() bool { c := cores(); return len(c) == 1 && c[0] != first }) {
		t.Fatalf("asked to restart, it is gone: %v", cores())
	}
}

// Taken away by hand, it is not brought back by the desktop app, which looks
// for this file: until somebody starts it, or installs it, again.
func TestCoreUninstallIsRememberedUntilItIsStartedByHand(t *testing.T) {
	aloneMachine(t)
	off := filepath.Join(os.Getenv("HOME"), ".config", "huginn", "core-off")
	if fileExists(off) {
		t.Fatal("it says so before anybody uninstalled it")
	}
	if _, err := coreUninstallReport(); err != nil {
		t.Fatal(err)
	}
	if !fileExists(off) {
		t.Fatal("nothing says that it was taken away")
	}
	if rc, out := startQuietly(t); rc != 0 {
		t.Fatal(out)
	}
	if fileExists(off) {
		t.Fatal("started by hand, and it still says that it was taken away")
	}
}

// Asked to restart three times at once, and once more by the one who waits for
// it: there is one core in the end, and it answers.
func TestCoreWithNoServiceRestartedTwiceAtOnceIsOneCore(t *testing.T) {
	cores, _ := aloneMachine(t)
	cur, _ := coreState(2 * time.Second)
	for i := 0; i < 3; i++ {
		go call("POST", "/core/restart", nil, nil)
	}
	time.Sleep(200 * time.Millisecond)
	startAndWait(cur)
	if !within(8*time.Second, func() bool { _, up := coreState(time.Second); return up && len(cores()) == 1 }) {
		t.Fatalf("cores: %v", cores())
	}
	if c := cores()[0]; c == cur.Pid {
		t.Fatal("it was never restarted")
	}
}
