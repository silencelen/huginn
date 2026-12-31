package appd

import (
	"context"
	"errors"
	"fmt"
	"net"
	"os"
	"strings"
	"syscall"
	"testing"
)

// What a person reads about a server that is away names no request and none of
// Go's words; what already is a sentence stays one.
func TestPlain(t *testing.T) {
	dial := func(e error) error {
		return fmt.Errorf("GET /v1/watch: %w", &net.OpError{Op: "dial", Net: "tcp", Addr: &net.TCPAddr{IP: net.IPv4(192, 0, 2, 5), Port: 8787}, Err: os.NewSyscallError("connect", e)})
	}
	for want, err := range map[string]error{
		"nothing answers on that port":                     dial(syscall.ECONNREFUSED),
		"this computer has no route to it":                 dial(syscall.EHOSTUNREACH),
		"it did not answer in time":                        dial(syscall.ETIMEDOUT),
		"it did not answer in time ":                       fmt.Errorf("GET /v1/watch: %w", context.DeadlineExceeded),
		"the connection was cut":                           dial(syscall.ECONNRESET),
		"its name does not resolve":                        fmt.Errorf("GET /v1/watch: %w", &net.OpError{Op: "dial", Err: &net.DNSError{Err: "no such host", Name: "x"}}),
		"nothing answers on that port ":                    dial(syscall.Errno(10061)), // as Windows numbers it
		"the server does not accept this computer's token": &StatusError{Method: "GET", Path: "/v1/watch", Status: 401, Body: "unauthorized"},
		"the server answered 502 Bad Gateway":              &StatusError{Method: "GET", Path: "/v1/watch", Status: 502, Body: "Bad Gateway"},
		"a sentence":                                       errors.New("PUT /v1/devices/x: a sentence"),
		"another one":                                      errors.New("another\n\x1b one"),
	} {
		if got := Plain(err); got != strings.TrimSpace(want) {
			t.Errorf("%v: %q, want %q", err, got, want)
		}
	}
	for _, e := range []error{ErrIntercepted, ErrOldDaemon} {
		if got := Plain(fmt.Errorf("GET /v1/watch: https://192.0.2.5:8787: %w", e)); !strings.Contains(got, e.Error()) || strings.Contains(got, "/v1/") {
			t.Errorf("%v became %q", e, got)
		}
	}
	if got := Plain(nil); got != "" {
		t.Errorf("no error is %q", got)
	}
	if got := Plain(errors.New(strings.Repeat("x", 5000))); len(got) > 310 {
		t.Errorf("%d bytes", len(got))
	}
}

func TestPlainText(t *testing.T) {
	for was, want := range map[string]string{
		"reaching huginn: dial tcp 192.0.2.7:8787: connect: connection refused":                                           "reaching huginn: nothing answers on that port",
		"Not reaching huginn: GET /v1/watch: dial tcp [2001:db8::1]:8787: i/o timeout":                                    "Not reaching huginn: it did not answer in time",
		"dial tcp: lookup box.example.net: no such host":                                                                  "its name does not resolve",
		"dial tcp 192.0.2.7:8787: connectex: No connection could be made because the target machine actively refused it.": "nothing answers on that port",
		"nothing answers on that port":                                                                                    "nothing answers on that port",
		"Not reaching huginn: 502":                                                                                        "Not reaching huginn: 502",
		"dial tcp 192.0.2.7:8787: odd thing":                                                                              "dial tcp 192.0.2.7:8787: odd thing",
		"reaching huginn: " + InterceptedText:                                                                             "reaching huginn: " + InterceptedText,
		"":                                                                                                                "",
	} {
		if got := PlainText(was); got != want {
			t.Errorf("%q: %q, want %q", was, got, want)
		}
	}
}
