package main

import (
	"errors"
	"flag"
	"fmt"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"time"

	"github.com/silencelen/huginn/core/internal/daemon"
	"github.com/silencelen/huginn/core/internal/policy"
	"github.com/silencelen/huginn/core/internal/runner"
)

// confirmWait is how long `device on` waits for huginn to confirm the change,
// and failWait how long an old failure may still be what the core reports.
var confirmWait, failWait = 10 * time.Second, 3 * time.Second

// deviceOn is `huginn device on [--scope look|work|own] [--root DIR]
// [--name N] [--act-while-locked|--no-act-while-locked] [--claude PATH]`.
func deviceOn(args []string) int {
	fs := flag.NewFlagSet("device on", flag.ContinueOnError)
	scope := fs.String("scope", "", "look, work or own")
	root := fs.String("root", "", "work root (scope work)")
	name := fs.String("name", "", "row name (default: hostname)")
	claude := fs.String("claude", "", "path to claude")
	awl := fs.Bool("act-while-locked", false, "keep act mode while the screen is locked")
	noAwl := fs.Bool("no-act-while-locked", false, "withdraw act mode while locked (default)")
	if err := fs.Parse(args); err != nil {
		return 2
	}
	on := true
	in := daemon.DeviceSettings{Enabled: &on}
	set := func(f string) bool {
		found := false
		fs.Visit(func(x *flag.Flag) { found = found || x.Name == f })
		return found
	}
	if set("scope") {
		in.Scope = scope
	}
	if set("root") {
		whole, err := wholeRoot(*root)
		if err != nil {
			fmt.Fprintln(os.Stderr, "huginn device on: "+err.Error()+". Nothing was changed.")
			return 2
		}
		in.Root = &whole
	}
	if set("name") {
		in.Name = name
	}
	if set("claude") {
		in.Claude = claude
	}
	if *awl && *noAwl {
		fmt.Fprintln(os.Stderr, "pick one of --act-while-locked / --no-act-while-locked")
		return 2
	}
	if *awl || *noAwl {
		v := *awl
		in.ActWhileLocked = &v
	}
	var v daemon.DeviceView
	if _, err := call(http.MethodPatch, "/core/device", in, &v); err != nil {
		fmt.Fprintln(os.Stderr, "huginn device on: "+err.Error())
		return 1
	}
	v = awaitConfirmed(v)
	printDevice(v)
	printConfirmed(v)
	return 0
}

// wholeRoot is --root as the core can use it: a whole path to a folder that is
// there, taken from the folder the person is in (the core has one of its own).
// "" takes the root away.
func wholeRoot(root string) (string, error) {
	r := strings.TrimSpace(root)
	if r == "" {
		return "", nil
	}
	// The shell does this one, but not in --root=~/x and not in quotes.
	if r == "~" || strings.HasPrefix(r, "~/") || strings.HasPrefix(r, "~"+string(filepath.Separator)) {
		home, err := os.UserHomeDir()
		if err != nil {
			return "", err
		}
		r = filepath.Join(home, r[1:])
	}
	whole, err := filepath.Abs(r)
	if err != nil {
		return "", fmt.Errorf("--root %q cannot be worked out, because the folder this terminal is in is gone; go to another one, or give the whole path", root)
	}
	switch fi, err := os.Stat(whole); {
	case errors.Is(err, os.ErrNotExist):
		return "", fmt.Errorf("--root: there is no folder %s", whole)
	case err != nil:
		return "", fmt.Errorf("--root: %w", err)
	case !fi.IsDir():
		return "", fmt.Errorf("--root: %s is not a folder", whole)
	}
	return whole, nil
}

// awaitConfirmed waits until huginn has confirmed the change, or the core says
// why it has not. What the core answers first is the moment before: it said
// "on (Off)" there. An older core does not say, and is not waited for.
func awaitConfirmed(v daemon.DeviceView) daemon.DeviceView {
	start := time.Now()
	for time.Since(start) < confirmWait && v.Confirmed != nil && !*v.Confirmed {
		failed := v.Status.RowError != "" || !v.Status.Enrolled && strings.HasPrefix(v.Status.Note, runner.NoteNotReached)
		if failed && time.Since(start) > failWait || strings.HasPrefix(v.Status.Note, daemon.NoteNotPaired) {
			break
		}
		time.Sleep(100 * time.Millisecond)
		var now daemon.DeviceView
		if _, err := call(http.MethodGet, "/core/device", nil, &now); err != nil {
			break
		}
		v = now
	}
	return v
}

// printConfirmed says what huginn holds for this computer now.
func printConfirmed(v daemon.DeviceView) {
	switch {
	case v.Confirmed == nil:
	case *v.Confirmed && v.Status.Row != nil:
		w := v.Status.Row
		root := ""
		if w.Root != "" && w.Scope == "work" {
			root = ", root " + w.Root
		}
		fmt.Printf("Huginn has it: %s, scope %s (%s)%s.\n", w.Name, w.Scope, scopeWords(w.Scope), root)
	case strings.HasPrefix(v.Status.Note, daemon.NoteNotPaired):
		fmt.Println("Saved here. Huginn hears of it once this computer is paired: huginn core pair --url https://HOST:8787")
	default:
		why := v.Status.RowError
		if why == "" {
			why = v.Status.Note
		}
		fmt.Printf("Saved here, but huginn has not confirmed it yet: %s. Huginn core sends it again by itself; look with: huginn device\n", strings.TrimRight(why, "."))
	}
}

// scopeWords is what a scope lets huginn do here.
func scopeWords(scope string) string {
	switch policy.ParseScope(scope) {
	case "look":
		return "read-only sessions"
	case "work":
		return "sessions that may change files"
	case "own":
		return "sessions that may do anything"
	}
	return "local AI models"
}

func deviceOff() int {
	off := false
	var v daemon.DeviceView
	if _, err := call(http.MethodPatch, "/core/device", daemon.DeviceSettings{Enabled: &off}, &v); err != nil {
		fmt.Fprintln(os.Stderr, "huginn device off: "+err.Error())
		return 1
	}
	fmt.Println("Turned off. This computer is taken off your server, as soon as the server can be reached.")
	printDevice(v)
	return 0
}

func deviceStatus() int {
	var v daemon.DeviceView
	if _, err := call(http.MethodGet, "/core/device", nil, &v); err != nil {
		fmt.Fprintln(os.Stderr, "huginn device: the core is not running ("+err.Error()+")")
		return 1
	}
	printDevice(v)
	return 0
}

// printDevice: ⚠ client/get.sh and get.ps1 read "device:  on" and "scope X"
// out of these lines.
func printDevice(v daemon.DeviceView) {
	s, c := v.Status, v.Settings
	str := func(p *string) string {
		if p == nil || *p == "" {
			return "-"
		}
		return *p
	}
	on := c.Enabled != nil && *c.Enabled
	fmt.Printf("  device:  %s  (%s)\n", map[bool]string{true: "on", false: "off"}[on], s.Note)
	if on || s.DeviceID != "" {
		fmt.Printf("           name %s · scope %s · root %s · act while locked %v\n", str(c.Name), str(c.Scope), str(c.Root),
			c.ActWhileLocked != nil && *c.ActWhileLocked)
		if s.DeviceID != "" {
			fmt.Printf("           id %s · enrolled %v · busy %v · %s\n", s.DeviceID, s.Enrolled, s.Busy, lockWords(s.Locked, s.LockKnown))
		}
		if s.RowError != "" {
			fmt.Printf("           the last change has not reached huginn: %s\n", s.RowError)
		}
		for _, w := range v.Warnings {
			fmt.Println("  NOTE:    " + w)
		}
	}
}

func lockWords(locked, known bool) string {
	switch {
	case !known:
		return "lock unknown (treated as locked)"
	case locked:
		return "locked"
	}
	return "unlocked"
}
