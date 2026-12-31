package console

import (
	"io"
	"strings"
	"testing"
	"time"
)

func TestAFailedAttachSaysWhatSSHSaid(t *testing.T) {
	fakeSSH(t, "echo 'Warning: Permanently added 192.0.2.7' >&2; printf 'alex@192.0.2.7: Permission denied (publickey).\\r\\n' >&2; echo 'Connection to 192.0.2.7 closed.' >&2; exit 255")
	for _, once := range []string{"1", ""} {
		t.Setenv("HUGINN_NO_RECONNECT", once)
		a, err := newAttach("huginn", "main", false)
		if err != nil {
			t.Fatal(err)
		}
		a.SetStdin(strings.NewReader(""))
		a.SetStdout(io.Discard)
		a.SetStderr(io.Discard)
		err = a.Run()
		if err == nil || !strings.Contains(err.Error(), "alex@192.0.2.7: Permission denied (publickey).") || strings.Contains(err.Error(), "above") {
			t.Errorf("it says %v", err)
		}
	}
}

// Three tries that never reached the server: no link was there, so none dropped,
// in the words of the shell client.
func TestALinkThatNeverWasIsNoDroppedOne(t *testing.T) {
	fakeSSH(t, "echo 'ssh: connect to host 192.0.2.7 port 22: Connection refused' >&2; exit 255")
	t.Setenv("HUGINN_NO_RECONNECT", "")
	a, err := newAttach("huginn", "main", false)
	if err != nil {
		t.Fatal(err)
	}
	var said strings.Builder
	a.SetStdin(strings.NewReader(""))
	a.SetStdout(io.Discard)
	a.SetStderr(&said)
	err = a.Run()
	if err == nil || !strings.Contains(err.Error(), "Connection refused") {
		t.Errorf("the end says %v", err)
	}
	if s := said.String(); strings.Contains(s, "dropped") || strings.Contains(s, "reconnecting") ||
		strings.Count(s, "huginn: no connection to huginn (ssh exit 255) - trying again in ") != 2 {
		t.Errorf("it says %q", s)
	}
}

// Without ssh set up there is nothing to try again: what is wrong and what to do, at once.
func TestAttachWithoutSSHSetUpSaysSoAtOnce(t *testing.T) {
	for host, want := range map[string]string{
		"huginn": "SSH to the huginn host is not set up on this computer (~/.ssh/config does not know 'huginn'). Set it up: huginn setup ssh",
		"box":    "HUGINN_HOST is 'box', and SSH to it is not set up on this computer (~/.ssh/config does not know it). Set it up: huginn setup ssh",
	} {
		fakeSSH(t, "echo 'ssh: Could not resolve hostname "+host+": Name or service not known' >&2; exit 255")
		t.Setenv("HUGINN_NO_RECONNECT", "")
		a, err := newAttach(host, "main", false)
		if err != nil {
			t.Fatal(err)
		}
		var said strings.Builder
		a.SetStdin(strings.NewReader(""))
		a.SetStdout(io.Discard)
		a.SetStderr(&said)
		if err = a.Run(); err == nil || err.Error() != want || strings.Contains(said.String(), "trying again") {
			t.Errorf("%s: %v, on the way %q", host, err, said.String())
		}
	}
	// A name that the network cannot look up just now, and a stanza whose own address
	// is not found, are no missing setup.
	for _, s := range []string{"ssh: Could not resolve hostname huginn: Temporary failure in name resolution", "ssh: Could not resolve hostname host.example.net: Name or service not known"} {
		if got := noSetup("huginn", s); got != "" {
			t.Errorf("%s: %q", s, got)
		}
	}
}

func TestALinkThatWasThereIsADroppedOne(t *testing.T) {
	was := aSession
	aSession = 300 * time.Millisecond
	t.Cleanup(func() { aSession = was })
	// The first one lasts; then the name is not found, as with the network gone.
	fakeSSH(t, "[ -e \"$HOME/was\" ] || { : > \"$HOME/was\"; sleep 0.6; exit 1; }; echo 'ssh: Could not resolve hostname huginn: Name or service not known' >&2; exit 255")
	t.Setenv("HOME", t.TempDir())
	t.Setenv("HUGINN_NO_RECONNECT", "")
	a, err := newAttach("huginn", "main", false)
	if err != nil {
		t.Fatal(err)
	}
	var said strings.Builder
	a.SetStdin(strings.NewReader(""))
	a.SetStdout(io.Discard)
	a.SetStderr(&said)
	if err = a.Run(); err == nil || strings.Contains(err.Error(), "not set up") {
		t.Errorf("the end says %v", err)
	}
	if s := said.String(); !strings.Contains(s, "huginn: link to huginn dropped (ssh exit 1) - reconnecting in ") || strings.Contains(s, "no connection") {
		t.Errorf("it says %q", s)
	}
}
