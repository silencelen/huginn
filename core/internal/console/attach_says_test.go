package console

import (
	"io"
	"strings"
	"testing"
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
