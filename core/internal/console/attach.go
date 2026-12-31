package console

import (
	"errors"
	"fmt"
	"io"
	"math/rand"
	"os"
	"os/exec"
	"os/signal"
	"regexp"
	"strings"
	"sync"
	"time"

	"github.com/charmbracelet/x/ansi"
)

// attach is `huginn attach <name>` in Go: the same `ssh -tt <host> cc <name>`
// the shell clients run, with their reconnect loop, so the console hands the
// real terminal to the session and takes it back when it ends (Bubble Tea
// suspends around it; see tea.Exec). Kept behaviourally identical to
// client/huginn.sh's _huginn_attach:
//   - reconnect on any non-zero exit (drops on Termux/Windows OpenSSH do not
//     reliably return 255), unless HUGINN_NO_RECONNECT;
//   - give up after three attempts that die in under 5 s (a remote error, not
//     a drop), saying so;
//   - never resurrect a session that was killed meanwhile; mirror when another
//     client is attached, else take it solo (evicts our own ghost);
//   - jittered backoff, 2 s doubling to 15 s;
//   - Ctrl-C while the link is down stops reconnecting;
//   - push the terminal title, set it to the session, pop it on the way out.
type attach struct {
	host, session string
	solo          bool
	stdin         io.Reader
	stdout        io.Writer
	stderr        io.Writer
}

var validName = regexp.MustCompile(`^[a-z0-9_][a-z0-9_-]{0,49}$`)

func newAttach(host, session string, solo bool) (*attach, error) {
	session = strings.ToLower(session)
	if !validName.MatchString(session) {
		return nil, fmt.Errorf("%q is not a session name", session)
	}
	return &attach{host: host, session: session, solo: solo}, nil
}

func (a *attach) SetStdin(r io.Reader)  { a.stdin = r }
func (a *attach) SetStdout(w io.Writer) { a.stdout = w }
func (a *attach) SetStderr(w io.Writer) { a.stderr = w }

func (a *attach) Run() error {
	if a.stdout == nil {
		a.stdout = os.Stdout
	}
	if a.stderr == nil {
		a.stderr = os.Stderr
	}
	title := os.Getenv("HUGINN_NO_TITLE") == ""
	if title {
		fmt.Fprintf(a.stdout, "\033[22;0t\033]0;%s\007", a.session)
		defer fmt.Fprint(a.stdout, "\033[23;0t")
	}
	remote := "cc " + a.session
	if a.solo {
		remote += " solo"
	}
	tgt := "=" + a.session
	// ⚠ Ctrl-C must stop the loop, as it stops the shell client's. The console
	// runs this inside tea.Exec, and Bubble Tea's own handler DROPS SIGINT while
	// a command has the terminal; Go gives every registered channel its own
	// copy of a signal, so this one still hears it.
	stop := make(chan os.Signal, 1)
	signal.Notify(stop, os.Interrupt)
	defer signal.Stop(stop)
	// ⚠ A LINK THAT NEVER WAS IS NOT A DROPPED ONE, and time decides which it was, as
	// in the shell client: ssh gives no sure sign of it, and an attempt that lasted a
	// minute was a session.
	delay, quick, lived := 2.0, 0, false
	for {
		t0 := time.Now()
		cmd := exec.Command("ssh", "-tt", "-o", "ConnectTimeout=10", "-o", "ServerAliveInterval=15", "-o", "ServerAliveCountMax=3", a.host, remote)
		said := &lastWords{}
		cmd.Stdin, cmd.Stdout, cmd.Stderr = a.stdin, a.stdout, io.MultiWriter(a.stderr, said)
		// A master connection ssh leaves behind (ControlPersist) keeps this
		// pipe open after the session has ended: it is not waited for.
		cmd.WaitDelay = time.Second
		err := cmd.Run()
		if errors.Is(err, exec.ErrWaitDelay) {
			err = nil
		}
		if err == nil || os.Getenv("HUGINN_NO_RECONNECT") != "" {
			if w := said.line(); err != nil && w != "" {
				return fmt.Errorf("%s: %s (%w)", a.host, w, err)
			}
			return err
		}
		ended, isExit := err.(*exec.ExitError)
		if !isExit {
			return fmt.Errorf("could not run ssh: %w (attaching needs the OpenSSH client and a 'Host %s' entry)", err, a.host)
		}
		// A Ctrl-C while ssh was still connecting went to ssh as well (the
		// terminal signals the whole foreground group): the person stopping, not
		// the host failing. Its copy here can land a moment after ssh died.
		select {
		case <-stop:
			return interrupted()
		case <-time.After(100 * time.Millisecond):
		}
		took := time.Since(t0)
		lived = lived || took >= aSession
		if !lived {
			if why := noSetup(a.host, said.line()); why != "" {
				return errors.New(why)
			}
		}
		if took < 5*time.Second || !lived && took < 15*time.Second {
			quick++
			if quick >= 3 {
				// The console draws over what ssh printed: its own words go along.
				why := said.line()
				if why == "" {
					why = fmt.Sprintf("ssh gave no reason (%v)", err)
				}
				return fmt.Errorf("cannot attach to %s: %s (tried %d times)", a.session, why, quick)
			}
		} else {
			quick = 0
		}
		what, then := fmt.Sprintf("no connection to %s", a.host), "trying again"
		if lived {
			what, then = fmt.Sprintf("link to %s dropped", a.host), "reconnecting"
		}
		fmt.Fprintf(a.stderr, "\r\nhuginn: %s (ssh exit %d) - %s in %.0fs (Ctrl-C to stop)...\r\n", what, ended.ExitCode(), then, delay)
		select {
		case <-stop:
			return interrupted()
		case <-time.After(time.Duration(delay * (0.75 + rand.Float64()*0.5) * float64(time.Second))):
		}
		// Asked after a try that never reached the server, it would call a session
		// that was not made yet gone.
		if took >= 15*time.Second {
			remote = "tmux has-session -t " + tgt + " 2>/dev/null || { echo 'huginn: session " + a.session + " no longer exists on " + a.host +
				"'; exit 0; }; if [ \"$(tmux list-clients -t " + tgt + " 2>/dev/null | wc -l)\" -ge 2 ]; then cc " + a.session + "; else cc " + a.session + " solo; fi"
		}
		if delay *= 2; delay > 15 {
			delay = 15
		}
	}
}

// lastWords keeps the end of what ssh writes to its error output.
type lastWords struct {
	mu  sync.Mutex
	end []byte
}

func (l *lastWords) Write(p []byte) (int, error) {
	l.mu.Lock()
	defer l.mu.Unlock()
	l.end = append(l.end, p...)
	if n := len(l.end) - 4096; n > 0 {
		l.end = append([]byte(nil), l.end[n:]...)
	}
	return len(p), nil
}

// line is the last line that says something. "Connection to x closed." only
// says that it is over, so it counts when there is nothing else.
func (l *lastWords) line() string {
	l.mu.Lock()
	defer l.mu.Unlock()
	lines, over := strings.FieldsFunc(string(l.end), func(r rune) bool { return r == '\n' || r == '\r' }), ""
	for i := len(lines) - 1; i >= 0; i-- {
		switch s := oneLine(clean(ansi.Strip(lines[i]))); {
		case s == "":
		case strings.Contains(s, "onnection to ") && strings.HasSuffix(s, " closed."):
			if over == "" {
				over = s
			}
		default:
			return s
		}
	}
	return over
}

// errStopped: the person pressed Ctrl-C while the link was down.
var errStopped = errors.New("stopped reconnecting")

// interrupted ends the loop on Ctrl-C. Bubble Tea heard the same signal, and
// drops its copy only while the terminal is released: it gets a moment to do
// so before the terminal goes back, or the copy would quit the console.
func interrupted() error {
	time.Sleep(100 * time.Millisecond)
	return errStopped
}

// sshHost is the alias the clients use: HUGINN_HOST, else `huginn`.
func sshHost() string {
	if h := os.Getenv("HUGINN_HOST"); h != "" {
		return h
	}
	return "huginn"
}

// hasSSHHost: a `Host <alias>` stanza exists, or the alias is an address.
func hasSSHHost(home, alias string) bool {
	if strings.ContainsAny(alias, ".:@") {
		return true
	}
	b, err := os.ReadFile(home + "/.ssh/config")
	if err != nil {
		return false
	}
	for _, line := range strings.Split(string(b), "\n") {
		f := strings.Fields(line)
		if len(f) >= 2 && strings.EqualFold(f[0], "host") {
			for _, h := range f[1:] {
				if h == alias {
					return true
				}
			}
		}
	}
	return false
}

// aSession is how long an attempt lasts that was a session, and no failure to connect.
var aSession = time.Minute

// noSetup is the sentence for a computer that has no ssh to the server, or "". It
// is told by what ssh said: it looked the alias itself up, so no `Host` names it.
func noSetup(host, said string) string {
	name := host[strings.LastIndex(host, "@")+1:]
	m := unresolved.FindStringSubmatch(said)
	if m == nil || !strings.EqualFold(m[1], name) || strings.ContainsAny(name, ".:") || strings.Contains(strings.ToLower(said), "temporary") {
		return ""
	}
	if host == "huginn" {
		return "SSH to the huginn host is not set up on this computer (~/.ssh/config does not know 'huginn'). Set it up: huginn setup ssh"
	}
	return "HUGINN_HOST is '" + clean(host) + "', and SSH to it is not set up on this computer (~/.ssh/config does not know it). Set it up: huginn setup ssh"
}

var unresolved = regexp.MustCompile(`(?i)could not resolve hostname (\S+?):`)
