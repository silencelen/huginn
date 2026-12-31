package appd

import (
	"errors"
	"fmt"
	"net/http"
	"regexp"
	"strings"
)

// request is what this package puts in front of an error: which request it was.
var request = regexp.MustCompile(`^(GET|HEAD|POST|PUT|PATCH|DELETE) /\S*: `)

// Plain is err for a person: why the server cannot be reached, in a few plain
// words, without the request or Go's own text ("GET /v1/watch: dial tcp ...:
// connect: connection refused"). The log keeps the whole of it.
func Plain(err error) string {
	if err == nil {
		return ""
	}
	var se *StatusError
	if errors.As(err, &se) {
		if se.Status == http.StatusUnauthorized {
			return "the server does not accept this computer's token"
		}
		return Printable(fmt.Sprintf("the server answered %d %s", se.Status, se.Body), 300)
	}
	if errors.Is(err, ErrIntercepted) || errors.Is(err, ErrOldDaemon) || errors.Is(err, ErrProofVersion) {
		return Printable(request.ReplaceAllString(err.Error(), ""), 1000)
	}
	if why := netReason(err); why != "" {
		return why
	}
	return Printable(request.ReplaceAllString(err.Error(), ""), 300)
}

// dialled is where Go's words about a connection begin.
var dialled = regexp.MustCompile(`((GET|HEAD|POST|PUT|PATCH|DELETE) /\S*: )?(dial|read|write) (tcp|udp)`)

// PlainText is the same for what only arrives as text: what the core hands on from
// its link (the apps know those words, so they stay), and what a core from before
// Plain tells of its addresses. Text without Go's words comes back as it is.
func PlainText(s string) string {
	at := dialled.FindStringIndex(s)
	if at == nil {
		return s
	}
	rest := strings.ToLower(s[at[0]:])
	for _, w := range [][2]string{
		{"connection refused", "nothing answers on that port"},
		{"actively refused", "nothing answers on that port"},
		{"no route to host", "this computer has no route to it"},
		{"unreachable", "this computer has no route to it"},
		{"no such host", "its name does not resolve"},
		{"name resolution", "its name does not resolve"},
		{"timeout", "it did not answer in time"},
		{"timed out", "it did not answer in time"},
		{"deadline exceeded", "it did not answer in time"},
		{"reset by peer", "the connection was cut"},
		{"forcibly closed", "the connection was cut"},
	} {
		if strings.Contains(rest, w[0]) {
			return s[:at[0]] + w[1]
		}
	}
	return s
}
