//go:build !windows

package proc

import (
	"os"
	"os/exec"
	"path/filepath"
	"syscall"
	"time"
)

func detach(cmd *exec.Cmd) { cmd.SysProcAttr = &syscall.SysProcAttr{Setsid: true} }

func plain(*exec.Cmd) *exec.Cmd { return nil }

func hidden(cmd *exec.Cmd, _ bool) { detach(cmd) }

// InteractiveSession: this process belongs to a graphical login, where a tray
// can be drawn (an ssh shell or a service has neither variable).
func InteractiveSession() bool {
	return os.Getenv("DISPLAY") != "" || os.Getenv("WAYLAND_DISPLAY") != ""
}

func quiet(*exec.Cmd) {}

// Elevated: running as root, where a tray must not be started from.
func Elevated() bool { return os.Geteuid() == 0 }

// Stop asks this user's process pid to exit (SIGTERM: the core shuts down cleanly).
func Stop(pid int) error { return syscall.Kill(pid, syscall.SIGTERM) }

// WaitExit waits up to timeout for pid to be gone; false if it is still there.
func WaitExit(pid int, timeout time.Duration) bool {
	deadline := time.Now().Add(timeout)
	for syscall.Kill(pid, 0) == nil {
		if time.Now().After(deadline) {
			return false
		}
		time.Sleep(100 * time.Millisecond)
	}
	return true
}

// StartLogged is StartIndependent with what bin writes kept in the file at
// path, written anew. The channel tells how bin ended, for as long as this
// process is there to see it.
func StartLogged(path, bin string, args ...string) (<-chan error, error) {
	if err := os.MkdirAll(filepath.Dir(path), 0o700); err != nil {
		return nil, err
	}
	f, err := os.OpenFile(path, os.O_CREATE|os.O_WRONLY|os.O_TRUNC, 0o600)
	if err != nil {
		return nil, err
	}
	defer f.Close()
	cmd := exec.Command(bin, args...)
	cmd.Stdout, cmd.Stderr = f, f
	detach(cmd)
	if err := cmd.Start(); err != nil {
		return nil, err
	}
	ended := make(chan error, 1)
	go func() { ended <- cmd.Wait() }()
	return ended, nil
}

// StartIndependent starts bin detached (its own session). Windows needs more
// than that (see proc_windows.go); here a new session is already independent.
func StartIndependent(bin string, args ...string) error { return StartDetached(bin, args...) }
