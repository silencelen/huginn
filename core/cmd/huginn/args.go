package main

import (
	"context"
	"errors"
	"flag"
	"fmt"
	"io"
	"io/fs"
	"net"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"syscall"

	"github.com/silencelen/huginn/core/internal/appd"
	"github.com/silencelen/huginn/core/internal/clientkit"
)

// form is what a verb takes. bare are its options without a value; every other
// option takes the next word.
type form struct {
	usage string
	words int // how many words that belong to no option
	bare  string
}

const (
	deviceOnUse = "device on [options]   (they are in: huginn device on --help)"
	installUse  = "core install [options]   (they are in: huginn core install --help)"
	routeUse    = "core route [list] | add <url> [--name N] [--kind K] | remove <url> | pin <url>|none | auto on|off"
	pairUse     = "core pair --url <https://host:8787>"
	setupUse    = "setup ssh [--host HOST] [--user USER]"
	// noOptions: then an option is a word too many as well.
	noOptions   = "-"
	lockOptions = " act-while-locked no-act-while-locked "
)

// forms are the verbs that take a known number of words. A verb that is not here
// looks at its words itself.
var forms = map[string]form{
	"device on":         {deviceOnUse, 0, lockOptions},
	"device enrol":      {deviceOnUse, 0, lockOptions},
	"device enroll":     {deviceOnUse, 0, lockOptions},
	"device off":        {"device off", 0, noOptions},
	"device status":     {"device [status]", 0, noOptions},
	"core status":       {"core status", 0, noOptions},
	"core start":        {"core start", 0, noOptions},
	"core update":       {"core update", 0, noOptions},
	"core uninstall":    {"core uninstall", 0, noOptions},
	"core install":      {installUse, 0, " tray no-tray force "},
	"core pair":         {pairUse, 0, ""},
	"core tray show":    {"core tray show", 0, noOptions},
	"core route list":   {routeUse, 0, noOptions},
	"core route ls":     {routeUse, 0, noOptions},
	"core route add":    {routeUse, 1, ""},
	"core route remove": {routeUse, 1, noOptions},
	"core route rm":     {routeUse, 1, noOptions},
	"core route pin":    {routeUse, 1, noOptions},
	"core route auto":   {routeUse, 1, noOptions},
	"setup ssh":         {setupUse, 0, ""},
	"skills status":     {"skills [status|install|remove]", 0, noOptions},
	"skills install":    {"skills [status|install|remove]", 0, noOptions},
	"skills remove":     {"skills [status|install|remove]", 0, noOptions},
	"console":           {"console", 0, " probe "},
}

// tooMany is the first word that the verb does not take, and the verb's usage.
// Pure: a word too many is refused before anything is started or changed.
func tooMany(args []string) (word, usage string, found bool) {
	for n := min(3, len(args)); n > 0; n-- {
		f, ok := forms[strings.Join(args[:n], " ")]
		if !ok {
			continue
		}
		left, rest := f.words, args[n:]
		for len(rest) > 0 {
			w := rest[0]
			rest = rest[1:]
			if w == "--" && f.bare != noOptions {
				if len(rest) > left {
					return rest[left], f.usage, true
				}
				return "", "", false
			}
			if f.bare != noOptions && len(w) > 1 && w[0] == '-' {
				name := strings.TrimPrefix(strings.TrimPrefix(w, "-"), "-")
				if !strings.Contains(w, "=") && !strings.Contains(f.bare, " "+name+" ") && len(rest) > 0 {
					rest = rest[1:]
				}
				continue
			}
			if left == 0 {
				return w, f.usage, true
			}
			left--
		}
		return "", "", false
	}
	return "", "", false
}

// refuseWords says so as the shell clients do.
func refuseWords(args []string) bool {
	word, usage, found := tooMany(args)
	if found {
		fmt.Fprintf(os.Stderr, "huginn: '%s' is one word too many\n        usage: huginn %s\n", appd.Printable(word, 200), usage)
	}
	return found
}

// helpAsked: --help stands somewhere behind the verb. What `device print-argv`
// is given are the words of another program.
func helpAsked(args []string) bool {
	if len(args) < 2 || args[1] == "print-argv" {
		return false
	}
	switch args[0] {
	case "device", "core", "setup", "skills", "doctor", "console", "uninstall", "pair-phone":
	default:
		return false
	}
	for _, a := range args[1:] {
		switch a {
		case "--":
			return false
		case "-h", "-help", "--help":
			return true
		}
	}
	return false
}

// printHelp writes the rows of a sub-verb, or of the whole verb when it has none:
// the same lines as `huginn <verb> --help` in the shell clients.
func printHelp(w io.Writer, args []string) {
	verb, sub := args[0], args[1]
	if sub == "enrol" || sub == "enroll" {
		sub = "on"
	}
	var all, own []string
	keep, mine := false, false
	for _, l := range strings.Split(clientkit.HelpBody(), "\n") {
		f := strings.Fields(l)
		switch {
		case len(f) == 0, len(l) > 2 && strings.HasPrefix(l, "  ") && l[2] != ' ' && f[0] != "huginn":
			keep = false
		case strings.HasPrefix(l, "  huginn"):
			keep = len(f) > 1 && f[1] == verb
			mine = keep && len(f) > 2 && strings.Trim(f[2], "[]") == sub
		}
		if keep {
			all = append(all, l)
			if mine {
				own = append(own, l)
			}
		}
	}
	if len(own) == 0 {
		own = all
	}
	fmt.Fprintf(w, "%s\n\n  (huginn help for everything else)\n", strings.Join(own, "\n"))
}

// parseFlags reads a verb's options. A wrong one is said in a sentence; the flag
// package would print its own list of them.
func parseFlags(fs *flag.FlagSet, args []string, usage string) bool {
	fs.SetOutput(io.Discard)
	err := fs.Parse(args)
	if err == nil {
		return true
	}
	why := err.Error()
	if name, ok := strings.CutPrefix(why, "flag provided but not defined: -"); ok {
		why = "there is no option --" + name
	} else if name, ok := strings.CutPrefix(why, "flag needs an argument: -"); ok {
		why = "--" + name + " needs a value"
	} else if i := strings.LastIndex(why, " for -"); i > 0 {
		name, _, _ := strings.Cut(why[i+len(" for -"):], ":")
		why = "--" + name + " does not take that value"
	}
	fmt.Fprintf(os.Stderr, "huginn %s: %s\n        usage: huginn %s\n", fs.Name(), appd.Printable(why, 200), usage)
	return false
}

// ownPath is a path as a person typed it, made whole: ~ is this person's home, and
// the rest starts in the folder of the terminal (the core has a folder of its own).
func ownPath(p string) (string, error) {
	// The shell does this one, but not in --root=~/x and not in quotes.
	if p == "~" || strings.HasPrefix(p, "~/") || strings.HasPrefix(p, "~"+string(filepath.Separator)) {
		home, err := os.UserHomeDir()
		if err != nil {
			return "", err
		}
		p = filepath.Join(home, p[1:])
	}
	return filepath.Abs(p)
}

// wholeClaude is --claude as the core can use it: the whole path of a program that
// can be run. A path that is none was taken, and then every job failed. "" takes
// the setting away.
func wholeClaude(claude string) (string, error) {
	c := strings.TrimSpace(claude)
	if c == "" {
		return "", nil
	}
	if !strings.ContainsAny(c, `/\`) {
		// A name alone is looked up as the terminal does; else it is a file here.
		if p, err := exec.LookPath(c); err == nil {
			return filepath.Abs(p)
		}
	}
	whole, err := ownPath(c)
	if err != nil {
		return "", fmt.Errorf("--claude %q cannot be worked out: give the whole path", claude)
	}
	if strings.HasSuffix(c, "/") {
		return "", fmt.Errorf("--claude: %s is not a program", whole)
	}
	p, err := exec.LookPath(whole)
	if err == nil {
		return p, nil
	}
	switch fi, serr := os.Stat(whole); {
	case errors.Is(serr, os.ErrNotExist):
		return "", fmt.Errorf("--claude: there is no program %s", whole)
	case serr == nil && fi.IsDir():
		return "", fmt.Errorf("--claude: %s is a folder, not a program", whole)
	}
	return "", fmt.Errorf("--claude: %s is not a program that can be run", whole)
}

const startIt = ": start it with huginn core start"

// coreSays is why a call to the core failed: its own sentence, or that it is not
// running, without the socket's address and Go's words for it.
func coreSays(err error) string {
	var op *net.OpError
	switch {
	case errors.Is(err, context.DeadlineExceeded):
		return "huginn core did not answer in time. Look with: huginn doctor"
	case errors.Is(err, fs.ErrNotExist), errors.Is(err, syscall.ECONNREFUSED), errors.As(err, &op) && op.Op == "dial" && !errors.Is(err, fs.ErrPermission):
		return "huginn core is not running" + startIt
	}
	return err.Error()
}
