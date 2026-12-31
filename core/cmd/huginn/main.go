// huginn — the core binary. P1 scope: `huginn core …` and `huginn device …`;
// the interactive front (attach, remote verbs) stays in huginn.sh / huginn.ps1
// until P3. See docs/design/core.md.
package main

import (
	"fmt"
	"os"

	"github.com/silencelen/huginn/core/internal/version"
)

func main() {
	if len(os.Args) < 2 {
		// Bare `huginn` in an interactive terminal is the console; piped, in a
		// script, TERM=dumb or HUGINN_CONSOLE=0 it stays what it always was
		// (the client attaches to main).
		if consoleWanted() {
			os.Exit(runConsole(nil))
		}
		if code, ok := forwardToClient(nil); ok {
			os.Exit(code)
		}
		usage()
		os.Exit(2)
	}
	os.Exit(run(os.Args[1:]))
}

// run is one verb with its words, and gives the exit code.
func run(args []string) int {
	if helpAsked(args) {
		printHelp(os.Stdout, args)
		return 0
	}
	if refuseWords(args) {
		return 2
	}
	switch args[0] {
	case "version", "--version":
		fmt.Printf("(o> huginn %s (core proto %s)\n", version.Version, version.Proto)
		return 0
	case "device":
		return device(args[1:])
	case "core":
		return core(args[1:])
	case "console":
		return runConsole(args[1:])
	case "uninstall":
		return uninstall(args[1:])
	case "setup":
		return setup(args[1:])
	case "doctor":
		return doctorCmd(args[1:])
	case "skills":
		return skillsCmd(args[1:])
	case "pair-phone":
		return pairPhone(args[1:], os.Stdout, os.Stderr)
	default:
		if code, ok := forwardToClient(args); ok {
			return code
		}
		usage()
		return 2
	}
}

func usage() {
	fmt.Fprintln(os.Stderr, `usage: huginn version
       huginn core run | install [--tray|--no-tray] [--logon s4u|password] | start | uninstall | status | pair --url URL | route [add|remove|pin|auto] | self-install
       huginn device on [--scope look|work|own] [--root DIR] [--name N] [--act-while-locked] | off | status
       huginn console                     the interactive console (plain "huginn" in a terminal opens it)
       huginn setup ssh [--host H] [--user U]   SSH to the huginn host, for attaching and the session verbs
       huginn doctor [--json]             a health report of this machine's huginn; exit 1 when a check fails
       huginn skills [status|install|remove]   the Huginn skills for Claude Code, in ~/.claude/skills
       huginn pair-phone [--json]         a QR that pairs the Huginn app on a phone with this core's server
       huginn uninstall [--all] [--yes]   the whole stack: desktop, local AI, device, core, CLI
Every other verb (sessions, attach, projects, usage, update) is the shell client's:
install it with the one-liner in the README, and the core hands those verbs to it.`)
}
