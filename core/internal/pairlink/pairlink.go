// Package pairlink is the QR pairing link a phone scans:
//
//	huginn://pair?v=1&c=<code>&fp=<64 hex>&u=<urlencoded https url>[&u=…]
//
// The code is one-time and short-lived (appd mints it, POST /v1/pair/code);
// fp is the sha256 of the daemon's leaf certificate, which the phone pins for
// the redeem request, so whoever holds an address in between never sees the
// code. Parse and Build are held to shared/pair-link-vectors.json, the same
// cases the appd (JS) and Kotlin parsers run: a link one side builds must be
// a link every side reads. Pure: no I/O.
package pairlink

import (
	"errors"
	"fmt"
	"net"
	"net/url"
	"strconv"
	"strings"
)

const (
	// Prefix is the only way a pairing link starts (case-sensitive).
	Prefix = "huginn://pair?"
	// MaxLength bounds the whole link, so its QR stays easy to scan.
	MaxLength = 400
	// MaxURLs and MaxURLLength are the contract's bounds on the addresses.
	MaxURLs      = 4
	MaxURLLength = 200
	// CodeLength is the code in Crockford base32, without dashes.
	CodeLength = 24
	// Version is the only link version this package reads.
	Version = "1"
)

// crockford is the Crockford base32 alphabet (no I, L, O, U).
const crockford = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"

var (
	// ErrVersion: a link of a version this Huginn cannot read. A newer client
	// can; the person is told to update rather than that the link is bad.
	ErrVersion = errors.New("this pairing code was made by a newer Huginn: update Huginn to use this code")
	// ErrInvalid wraps every other refusal.
	ErrInvalid = errors.New("not a Huginn pairing link")
)

func invalid(format string, args ...any) error {
	return fmt.Errorf("%w: %s", ErrInvalid, fmt.Sprintf(format, args...))
}

// Link is a parsed pairing link: Code uppercase without dashes, FP lowercase
// hex, URLs in the order given (the phone tries them in that order).
type Link struct {
	Code string
	FP   string
	URLs []string
}

// Hosts is each address without its scheme (host or host:port), for showing.
func (l Link) Hosts() []string {
	out := make([]string, 0, len(l.URLs))
	for _, u := range l.URLs {
		out = append(out, strings.TrimSuffix(strings.TrimPrefix(u, "https://"), "/"))
	}
	return out
}

// NormalizeCode is c without dashes, in uppercase, when that is a code.
func NormalizeCode(c string) (string, bool) {
	c = strings.ToUpper(strings.ReplaceAll(c, "-", ""))
	if len(c) != CodeLength {
		return "", false
	}
	for i := 0; i < len(c); i++ {
		if strings.IndexByte(crockford, c[i]) < 0 {
			return "", false
		}
	}
	return c, true
}

// GroupCode is the code as people read it: XXXX-XXXX-…; c unchanged when it is
// not a code.
func GroupCode(c string) string {
	n, ok := NormalizeCode(c)
	if !ok {
		return c
	}
	var b strings.Builder
	for i := 0; i < len(n); i += 4 {
		if i > 0 {
			b.WriteByte('-')
		}
		b.WriteString(n[i : i+4])
	}
	return b.String()
}

func validFP(fp string) bool {
	if len(fp) != 64 {
		return false
	}
	for i := 0; i < len(fp); i++ {
		if c := fp[i]; !(c >= '0' && c <= '9' || c >= 'a' && c <= 'f') {
			return false
		}
	}
	return true
}

// ValidRoute says why u is not an address a link may carry, or nil:
// exactly https://host[:port] with at most one trailing "/", host an IPv4
// address, a bracketed IPv6 address or a DNS name, port 1-65535, no user,
// path, query or fragment, at most MaxURLLength characters.
func ValidRoute(u string) error {
	if len(u) > MaxURLLength {
		return invalid("an address is longer than %d characters", MaxURLLength)
	}
	rest, ok := strings.CutPrefix(u, "https://")
	if !ok {
		return invalid("%q is not an https:// address", u)
	}
	rest = strings.TrimSuffix(rest, "/")
	host, port := rest, ""
	if strings.HasPrefix(rest, "[") {
		end := strings.IndexByte(rest, ']')
		if end < 0 {
			return invalid("%q: an unclosed [", u)
		}
		host, rest = rest[1:end], rest[end+1:]
		ip := net.ParseIP(host)
		if ip == nil || !strings.Contains(host, ":") {
			return invalid("%q: [%s] is not an IPv6 address", u, host)
		}
		if rest != "" {
			p, ok := strings.CutPrefix(rest, ":")
			if !ok {
				return invalid("%q: only a port may follow the host", u)
			}
			port = p
			if port == "" {
				return invalid("%q: an empty port", u)
			}
		}
	} else {
		if i := strings.LastIndexByte(rest, ':'); i >= 0 {
			host, port = rest[:i], rest[i+1:]
			if port == "" {
				return invalid("%q: an empty port", u)
			}
		}
		if !validHost(host) {
			return invalid("%q: %q is not an IP address or a host name", u, host)
		}
	}
	if port != "" {
		if len(port) > 5 || strings.Trim(port, "0123456789") != "" {
			return invalid("%q: the port is not a number", u)
		}
		if n, _ := strconv.Atoi(port); n < 1 || n > 65535 {
			return invalid("%q: port %s is out of range", u, port)
		}
	}
	return nil
}

// validHost: a dotted IPv4 address, or a DNS name whose labels are letters,
// digits and inner hyphens and whose last label is not all digits (that is
// an IPv4 address that failed to parse, such as 300.0.2.10).
func validHost(h string) bool {
	if h == "" || len(h) > 253 {
		return false
	}
	if ip := net.ParseIP(h); ip != nil {
		return ip.To4() != nil && !strings.Contains(h, ":")
	}
	labels := strings.Split(h, ".")
	for _, l := range labels {
		if l == "" || len(l) > 63 || l[0] == '-' || l[len(l)-1] == '-' {
			return false
		}
		for i := 0; i < len(l); i++ {
			c := l[i]
			if !(c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9' || c == '-') {
				return false
			}
		}
	}
	return strings.Trim(labels[len(labels)-1], "0123456789") != ""
}

// Parse reads a pairing link, exactly as given (a caller trims pasted text).
// A link whose v is present and not 1 is ErrVersion whatever else it holds,
// checked before anything else; every other refusal wraps ErrInvalid. Unknown
// parameters are ignored; v, c and fp given twice are refused; a link holding
// a fragment ('#') is refused.
func Parse(text string) (Link, error) {
	q, ok := strings.CutPrefix(text, Prefix)
	if !ok {
		return Link{}, invalid("it does not start with %s", Prefix)
	}
	vals := map[string][]string{}
	var bad error
	for _, piece := range strings.Split(q, "&") {
		if piece == "" {
			continue
		}
		k, v, _ := strings.Cut(piece, "=")
		switch k {
		case "v", "c", "fp", "u":
		default:
			continue
		}
		dv, err := url.PathUnescape(v)
		if err != nil {
			if bad == nil {
				bad = invalid("parameter %s is not percent-encoded properly", k)
			}
			continue
		}
		vals[k] = append(vals[k], dv)
	}
	// The version first: a later version may be shaped differently throughout.
	if v := vals["v"]; len(v) == 1 && v[0] != "" && v[0] != Version {
		return Link{}, ErrVersion
	}
	if bad != nil {
		return Link{}, bad
	}
	if len(text) > MaxLength {
		return Link{}, invalid("longer than %d characters", MaxLength)
	}
	if strings.Contains(text, "#") {
		return Link{}, invalid("a fragment (#) after the link")
	}
	one := func(k string) (string, error) {
		switch v := vals[k]; len(v) {
		case 0:
			return "", invalid("no %s", k)
		case 1:
			if v[0] == "" {
				return "", invalid("an empty %s", k)
			}
			return v[0], nil
		default:
			return "", invalid("%s given %d times", k, len(v))
		}
	}
	if _, err := one("v"); err != nil {
		return Link{}, err
	}
	raw, err := one("c")
	if err != nil {
		return Link{}, err
	}
	code, ok := NormalizeCode(raw)
	if !ok {
		return Link{}, invalid("the code is not %d characters of Crockford base32", CodeLength)
	}
	fp, err := one("fp")
	if err != nil {
		return Link{}, err
	}
	if !validFP(fp) {
		return Link{}, invalid("the fingerprint is not 64 lowercase hex characters")
	}
	us := vals["u"]
	if len(us) == 0 || len(us) > MaxURLs {
		return Link{}, invalid("%d addresses, not 1 to %d", len(us), MaxURLs)
	}
	for _, u := range us {
		if err := ValidRoute(u); err != nil {
			return Link{}, err
		}
	}
	return Link{Code: code, FP: fp, URLs: us}, nil
}

// Build writes l as a link in the canonical form (v, c, fp, then each u
// percent-encoded), refusing anything Parse would refuse, a link longer than
// MaxLength included.
func Build(l Link) (string, error) {
	code, ok := NormalizeCode(l.Code)
	if !ok {
		return "", invalid("the code is not %d characters of Crockford base32", CodeLength)
	}
	if !validFP(l.FP) {
		return "", invalid("the fingerprint is not 64 lowercase hex characters")
	}
	if len(l.URLs) == 0 || len(l.URLs) > MaxURLs {
		return "", invalid("%d addresses, not 1 to %d", len(l.URLs), MaxURLs)
	}
	var b strings.Builder
	b.WriteString(Prefix + "v=" + Version + "&c=" + code + "&fp=" + l.FP)
	for _, u := range l.URLs {
		if err := ValidRoute(u); err != nil {
			return "", err
		}
		b.WriteString("&u=" + url.QueryEscape(u))
	}
	s := b.String()
	if len(s) > MaxLength {
		return "", invalid("the link would be %d characters, more than %d: fewer or shorter addresses", len(s), MaxLength)
	}
	if _, err := Parse(s); err != nil {
		return "", err
	}
	return s, nil
}
