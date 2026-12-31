package appd

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"net"
	"net/http"
	"net/url"
	"os"
	"slices"
	"strings"
	"syscall"

	"github.com/silencelen/huginn/core/internal/pairlink"
)

// QR pairing, the core's half (the pairing contract; docs/dev/protocol-tls.md
// for the redeem side): the core asks the daemon it is paired with for a
// one-time code, and the desktop or `huginn pair-phone` shows the link as a QR
// for a phone to scan. The code is not the token: the phone redeems it once,
// within 10 minutes, over a connection pinned to the fingerprint in the link.

// PairMinVersion is the first huginn-appd that mints pairing codes.
const PairMinVersion = "3.22.0"

// PairCode is POST /v1/pair/code's answer after MintPairCode checked it, with
// the hosts of its link for showing. Exactly these fields: whatever else a
// daemon sends is dropped here.
type PairCode struct {
	Code      string   `json:"code"`      // 24 Crockford base32, uppercase, no dashes
	ExpiresAt int64    `json:"expiresAt"` // epoch seconds
	FP        string   `json:"fp"`        // sha256 of the daemon's leaf certificate, lowercase hex
	Link      string   `json:"link"`      // the QR payload, huginn://pair?…
	Hosts     []string `json:"hosts"`     // the link's addresses without https://
}

// PairRoutes is the addresses of in that a pairing link may carry, in order:
// https only, not loopback (a phone's 127.0.0.1 is the phone), each as
// pairlink.ValidRoute accepts it, without repeats, at most pairlink.MaxURLs.
func PairRoutes(in []string) []string {
	out := []string{}
	for _, r := range in {
		r = strings.TrimSuffix(strings.TrimSpace(r), "/")
		if pairlink.ValidRoute(r) != nil || slices.Contains(out, r) {
			continue
		}
		if u, err := url.Parse(r); err != nil || IsLoopbackHost(u.Hostname()) {
			continue
		}
		out = append(out, r)
		if len(out) == pairlink.MaxURLs {
			break
		}
	}
	return out
}

// pairError is a refusal with the token taken out of its text, keeping the
// cause for errors.Is/As (Classify, ErrIntercepted).
type pairError struct {
	msg   string
	cause error
}

func (e *pairError) Error() string { return e.msg }
func (e *pairError) Unwrap() error { return e.cause }

// MintPairCode asks the daemon for a pairing code whose link carries
// PairRoutes(routes) — the caller passes every address it knows for this
// daemon. When none of them is one a phone could use (a core on the server
// itself knows only loopback), the request carries no routes and appd puts
// its own addresses in the link. The answer is checked before it is returned: the code's shape, a
// link that parses and names the same code, and a fingerprint that is one
// this client proved for the daemon (a phone pins it; a wrong one would send
// the phone away, or to whoever made it up). Errors are sentences for a
// person, and never hold the token.
func (c *Client) MintPairCode(ctx context.Context, routes []string) (PairCode, error) {
	body := map[string]any{}
	if rs := PairRoutes(routes); len(rs) > 0 {
		body["routes"] = rs
	}
	if c.cur().Scheme != "https" {
		return PairCode{}, fmt.Errorf("this core reaches the server in plain http (%s=local): a phone pairs only with a server that speaks TLS", PlaintextEnv)
	}
	tok, _ := ResolveToken(c.tokens) // for scrubbing only: Do resolves it again and says why when it cannot
	scrub := func(err error, msg string) error {
		if tok != "" {
			msg = strings.ReplaceAll(msg, tok, "[token]")
		}
		return &pairError{msg: msg, cause: err}
	}
	resp, err := c.Do(ctx, http.MethodPost, "/v1/pair/code", body)
	if err != nil {
		return PairCode{}, scrub(err, c.mintFailure(err))
	}
	var in struct {
		Code      string `json:"code"`
		ExpiresAt int64  `json:"expiresAt"`
		FP        string `json:"fp"`
		Link      string `json:"link"`
	}
	if err := json.Unmarshal(resp.Body, &in); err != nil {
		return PairCode{}, scrub(nil, "the server's answer to a pairing code request is not JSON")
	}
	bad := func(what string) (PairCode, error) {
		return PairCode{}, scrub(nil, "the server's pairing answer is not usable: "+what)
	}
	code, ok := pairlink.NormalizeCode(in.Code)
	if !ok {
		return bad("the code is not 24 characters of Crockford base32")
	}
	if in.ExpiresAt <= 0 {
		return bad("no expiresAt")
	}
	l, err := pairlink.Parse(in.Link)
	switch {
	case errors.Is(err, pairlink.ErrVersion):
		return bad("its pairing link is of a newer kind than this core reads: update huginn on this computer")
	case err != nil:
		return bad("its pairing link does not read (" + strings.TrimPrefix(err.Error(), pairlink.ErrInvalid.Error()+": ") + ")")
	}
	if l.Code != code || l.FP != in.FP {
		return bad("the link does not match the code and fingerprint beside it")
	}
	if !slices.Contains(c.loadPins(tok), in.FP) {
		return bad("its fingerprint is not the certificate this core proved for the server, so a phone would refuse it")
	}
	return PairCode{Code: code, ExpiresAt: in.ExpiresAt, FP: in.FP, Link: in.Link, Hosts: l.Hosts()}, nil
}

// mintFailure says what a failed mint means to the person running it.
func (c *Client) mintFailure(err error) string {
	var se *StatusError
	if errors.As(err, &se) {
		switch se.Status {
		case http.StatusUnauthorized:
			return "this core's token was refused by the server: pair this computer again (huginn core pair --url <https://host:8787>)"
		case http.StatusNotFound:
			return "the server's huginn-appd is older than " + PairMinVersion + " and cannot make pairing codes: update huginn-appd on the server"
		case http.StatusTooManyRequests:
			return "the server is refusing more pairing codes for now: wait a minute and try again"
		}
		return fmt.Sprintf("the server could not make a pairing code (%d %s)", se.Status, se.Body)
	}
	var nt *NoTokenError
	if errors.As(err, &nt) || errors.Is(err, ErrIntercepted) || errors.Is(err, ErrOldDaemon) || errors.Is(err, ErrProofVersion) {
		return err.Error() // already a sentence, and the one those cases are known by
	}
	if why := netReason(err); why != "" {
		return "could not reach the server at " + c.URL() + ": " + why + ". Check that it is on and that this computer can reach it"
	}
	return Printable(err.Error(), 300)
}

// netReason is a network failure in a few plain words, or "" when err is not one.
func netReason(err error) string {
	var dns *net.DNSError
	var op *net.OpError
	var ne net.Error
	switch {
	// The numbers are Windows' own: Go gives its names to others there.
	case errors.Is(err, syscall.ECONNREFUSED), errors.Is(err, syscall.Errno(10061)):
		return "nothing answers on that port"
	case errors.Is(err, syscall.ENETUNREACH), errors.Is(err, syscall.EHOSTUNREACH), errors.Is(err, syscall.Errno(10051)), errors.Is(err, syscall.Errno(10065)):
		return "this computer has no route to it"
	case errors.As(err, &dns):
		return "its name does not resolve"
	case errors.Is(err, context.DeadlineExceeded), errors.Is(err, os.ErrDeadlineExceeded), errors.As(err, &ne) && ne.Timeout(), errors.Is(err, syscall.Errno(10060)):
		return "it did not answer in time"
	case strings.Contains(err.Error(), "did not finish within"), strings.Contains(err.Error(), "did not answer within"):
		return "it did not answer in time"
	case errors.Is(err, syscall.ECONNRESET), errors.Is(err, net.ErrClosed), errors.Is(err, syscall.Errno(10054)):
		return "the connection was cut"
	case errors.As(err, &op):
		return "the network refused the connection"
	}
	return ""
}
