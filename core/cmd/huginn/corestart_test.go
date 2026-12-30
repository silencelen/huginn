//go:build linux

package main

import (
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"testing"
	"time"

	"github.com/silencelen/huginn/core/internal/service"
)

// startQuietly runs `huginn core start` with its output caught.
func startQuietly(t *testing.T) (int, string) {
	t.Helper()
	f, err := os.CreateTemp(t.TempDir(), "out")
	if err != nil {
		t.Fatal(err)
	}
	defer f.Close()
	stdout, stderr := os.Stdout, os.Stderr
	os.Stdout, os.Stderr = f, f
	rc := coreStart()
	os.Stdout, os.Stderr = stdout, stderr
	b, _ := os.ReadFile(f.Name())
	return rc, string(b)
}

// standInCore puts a program at the core's place that notes how it was
// started; run says what else it does. It returns the note's path.
func standInCore(t *testing.T, run string) string {
	t.Helper()
	bin := filepath.Join(os.Getenv("HOME"), ".local", "bin")
	os.MkdirAll(bin, 0o700)
	note := filepath.Join(os.Getenv("HOME"), "started")
	if err := os.WriteFile(filepath.Join(bin, "huginn"), []byte("#!/bin/sh\necho \"$*\" >> '"+note+"'\n"+run+"\n"), 0o755); err != nil {
		t.Fatal(err)
	}
	return note
}

// answersOnce the program at the core's place has been started, a core is on its socket.
func answersOnce(t *testing.T, note, sock string) {
	go func() {
		for i := 0; i < 600; i++ {
			if fileExists(note) {
				(&runningCore{}).serve(t, sock)
				return
			}
			time.Sleep(50 * time.Millisecond)
		}
	}()
}

// The desktop app's package brings a core and no boot service, and `huginn core
// start` is the command people are sent to: it said "not set up to start at
// boot" and started nothing.
func TestCoreStartWithNoServiceStartsIt(t *testing.T) {
	systemctl, sock := scratchMachine(t)
	note := standInCore(t, "")
	answersOnce(t, note, sock)
	rc, out := startQuietly(t)
	if rc != 0 {
		t.Fatalf("core start exited %d:\n%s", rc, out)
	}
	if b, _ := os.ReadFile(note); string(b) != "core run\n" {
		t.Fatalf("the core was started as %q, want once as \"core run\"", b)
	}
	if systemctl() != "" {
		t.Fatalf("there is no service, and systemd was asked: %s", systemctl())
	}
	if !strings.Contains(out, "huginn core install") {
		t.Fatalf("it does not say how the core starts with the computer:\n%s", out)
	}
}

// A service is written down and no user manager runs it (no systemd, a plain
// ssh shell): the core is started all the same.
func TestCoreStartWithNoUserManager(t *testing.T) {
	_, sock := scratchMachine(t)
	path := strings.Split(os.Getenv("PATH"), ":")[0]
	os.WriteFile(filepath.Join(path, "systemctl"), []byte("#!/bin/sh\necho 'Failed to connect to bus: No medium found' >&2\nexit 1\n"), 0o755)
	unit := filepath.Join(os.Getenv("XDG_CONFIG_HOME"), "systemd", "user", service.UnitName)
	os.MkdirAll(filepath.Dir(unit), 0o700)
	os.WriteFile(unit, []byte("[Unit]\n"), 0o600)
	note := standInCore(t, "")
	answersOnce(t, note, sock)
	if rc, out := startQuietly(t); rc != 0 {
		t.Fatalf("core start exited %d:\n%s", rc, out)
	}
}

// The core is started without its service only where nobody here runs services:
// a unit that failed is not that, and a second way to start it would hide why.
// The old code started nothing in any of these cases.
func TestCoreStartSaysWhyTheServiceFailed(t *testing.T) {
	n := 0
	for said, itself := range map[string]bool{
		"Failed to connect to bus: No medium found":                                        true,
		"Failed to connect to user scope bus via local transport: No such file":            true,
		"System has not been booted with systemd as init system (PID 1). Can't operate.":   true,
		"Job for huginn-core.service failed because the control process exited with error": false,
		"Failed to start huginn-core.service: Unit huginn-core.service is masked.":         false,
	} {
		// A short name: the socket's path has it in it, and has to fit 108 bytes.
		n++
		t.Run(strconv.Itoa(n), func(t *testing.T) {
			_, sock := scratchMachine(t)
			path := strings.Split(os.Getenv("PATH"), ":")[0]
			os.WriteFile(filepath.Join(path, "systemctl"), []byte("#!/bin/sh\necho \""+said+"\" >&2\nexit 1\n"), 0o755)
			unit := filepath.Join(os.Getenv("XDG_CONFIG_HOME"), "systemd", "user", service.UnitName)
			os.MkdirAll(filepath.Dir(unit), 0o700)
			os.WriteFile(unit, []byte("[Unit]\n"), 0o600)
			note := standInCore(t, "")
			if itself {
				answersOnce(t, note, sock)
			}
			rc, out := startQuietly(t)
			if itself && (rc != 0 || !fileExists(note)) {
				t.Fatalf("exit %d, started: %v\n%s", rc, fileExists(note), out)
			}
			if !itself && (rc == 0 || !strings.Contains(out, said) || fileExists(note)) {
				t.Fatalf("exit %d, started beside it: %v\n%s", rc, fileExists(note), out)
			}
		})
	}
}

// One that ends at once says why, and nobody waits for it.
func TestCoreStartSaysWhyItEnded(t *testing.T) {
	scratchMachine(t)
	standInCore(t, "echo 'huginn core: mkdir /run/user/1000: permission denied' >&2; exit 1")
	began := time.Now()
	rc, out := startQuietly(t)
	if rc == 0 || !strings.Contains(out, "permission denied") {
		t.Fatalf("exit %d:\n%s", rc, out)
	}
	if took := time.Since(began); took > 5*time.Second {
		t.Fatalf("it had ended at once, and %s went by", took)
	}
}
