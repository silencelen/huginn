// Package appdtest is a fake huginn-appd for the tests of packages that drive
// the appd client (the device runner, the core's /appd proxy, pairing): HTTPS
// on httptest's own certificate, with /v1/challenge answered by the
// channel-bound proof of docs/dev/protocol-tls.md for one token, the way appd
// 3.11 and later answer it.
//
// ⚠ WHY NOT httptest.NewServer. Those suites used a plain-http fake on
// loopback, because the client used to send the token to a loopback http://
// address without asking who was there. It no longer does (any account can hold a loopback port while appd restarts), so a fake has to
// prove itself exactly as appd does, and the suites now run on the proved,
// pinned path every real request takes.
//
// Imported by tests only; nothing in a shipped binary links it.
package appdtest

import (
	"crypto/rand"
	"crypto/subtle"
	"encoding/base32"
	"encoding/json"
	"io"
	"net/http"
	"net/http/httptest"
	"sync"
	"testing"
	"time"

	"github.com/silencelen/huginn/core/internal/appd"
	"github.com/silencelen/huginn/core/internal/pairlink"
)

// Version is the appd version the fake reports: the first that speaks TLS.
const Version = "3.11.0"

// NewServer serves h over TLS at https://127.0.0.1:<port>. GET /v1/challenge
// is answered here, with the bound proof under token over the server's own
// certificate; every other request goes to h. Closed when t ends.
func NewServer(t testing.TB, token string, h http.Handler) *httptest.Server {
	t.Helper()
	var srv *httptest.Server
	srv = httptest.NewUnstartedServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Method == http.MethodGet && r.URL.Path == "/v1/challenge" {
			fp := appd.Fingerprint(srv.Certificate().Raw)
			nonce := r.URL.Query().Get("nonce")
			w.Header().Set("Content-Type", "application/json")
			_ = json.NewEncoder(w).Encode(map[string]any{
				"version": Version,
				"tls":     map[string]any{"v": appd.ProofVersion, "fp": fp, "proof": appd.BoundProof(token, nonce, fp)},
			})
			return
		}
		h.ServeHTTP(w, r)
	}))
	srv.StartTLS()
	t.Cleanup(srv.Close)
	return srv
}

// Pairing is the fake's side of QR pairing (POST /v1/pair/code and
// /v1/pair/redeem, docs/dev/protocol-tls.md), in the shape the contract gives
// appd 3.22.0: a mint needs the token and takes up to 4 https routes; a
// redeem needs no token, only TLS, and answers the token once per code. Codes
// live 600 s, at most 3 at a time (a 4th mint drops the oldest).
type Pairing struct {
	mu      sync.Mutex
	token   string
	fp      string
	self    string
	codes   []pairCode
	mints   [][]string
	redeems int
	// Now is the fake's clock; time.Now when nil.
	Now func() time.Time
}

type pairCode struct {
	code    string
	expires int64
}

// NewPairServer is NewServer with the two pairing routes answered too;
// every other request goes to h (which may be nil: then 404).
func NewPairServer(t testing.TB, token string, h http.Handler) (*httptest.Server, *Pairing) {
	t.Helper()
	p := &Pairing{token: token}
	if h == nil {
		h = http.NotFoundHandler()
	}
	srv := NewServer(t, token, http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch {
		case r.Method == http.MethodPost && r.URL.Path == "/v1/pair/code":
			p.mint(w, r)
		case r.Method == http.MethodPost && r.URL.Path == "/v1/pair/redeem":
			p.redeem(w, r)
		default:
			h.ServeHTTP(w, r)
		}
	}))
	p.mu.Lock()
	p.fp, p.self = appd.Fingerprint(srv.Certificate().Raw), srv.URL
	p.mu.Unlock()
	return srv, p
}

// Mints is the routes of every mint request, in order.
func (p *Pairing) Mints() [][]string {
	p.mu.Lock()
	defer p.mu.Unlock()
	out := make([][]string, len(p.mints))
	for i, m := range p.mints {
		out[i] = append([]string(nil), m...)
	}
	return out
}

// Outstanding is how many codes could still be redeemed.
func (p *Pairing) Outstanding() int {
	p.mu.Lock()
	defer p.mu.Unlock()
	now := p.now()
	n := 0
	for _, c := range p.codes {
		if c.expires > now {
			n++
		}
	}
	return n
}

func (p *Pairing) now() int64 {
	if p.Now != nil {
		return p.Now().Unix()
	}
	return time.Now().Unix()
}

func writeJSON(w http.ResponseWriter, status int, v any) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(v)
}

func (p *Pairing) mint(w http.ResponseWriter, r *http.Request) {
	if r.Header.Get("Authorization") != "Bearer "+p.token {
		writeJSON(w, 401, map[string]string{"error": "unauthorized"})
		return
	}
	var in struct {
		Routes []string `json:"routes"`
	}
	if err := json.NewDecoder(io.LimitReader(r.Body, 64<<10)).Decode(&in); err != nil {
		writeJSON(w, 400, map[string]string{"error": "body is not JSON"})
		return
	}
	if len(in.Routes) > pairlink.MaxURLs {
		writeJSON(w, 400, map[string]string{"error": "at most 4 routes"})
		return
	}
	for _, u := range in.Routes {
		if err := pairlink.ValidRoute(u); err != nil {
			writeJSON(w, 400, map[string]string{"error": "bad route"})
			return
		}
	}
	b := make([]byte, 15) // 120 bits
	if _, err := rand.Read(b); err != nil {
		writeJSON(w, 500, map[string]string{"error": err.Error()})
		return
	}
	code := base32.NewEncoding("0123456789ABCDEFGHJKMNPQRSTVWXYZ").WithPadding(base32.NoPadding).EncodeToString(b)
	p.mu.Lock()
	defer p.mu.Unlock()
	p.mints = append(p.mints, append([]string(nil), in.Routes...))
	urls := in.Routes
	if len(urls) == 0 {
		urls = []string{p.self}
	}
	link, err := pairlink.Build(pairlink.Link{Code: code, FP: p.fp, URLs: urls})
	if err != nil {
		writeJSON(w, 400, map[string]string{"error": err.Error()})
		return
	}
	exp := p.now() + 600
	p.codes = append(p.codes, pairCode{code: code, expires: exp})
	if len(p.codes) > 3 {
		p.codes = p.codes[len(p.codes)-3:]
	}
	writeJSON(w, 200, map[string]any{"code": code, "expiresAt": exp, "fp": p.fp, "link": link})
}

func (p *Pairing) redeem(w http.ResponseWriter, r *http.Request) {
	if r.TLS == nil {
		writeJSON(w, 403, map[string]string{"error": "tls_required"})
		return
	}
	var in struct {
		Code string `json:"code"`
	}
	_ = json.NewDecoder(io.LimitReader(r.Body, 4<<10)).Decode(&in)
	code, ok := pairlink.NormalizeCode(in.Code)
	p.mu.Lock()
	defer p.mu.Unlock()
	p.redeems++
	now := p.now()
	for i, c := range p.codes {
		if ok && c.expires > now && subtle.ConstantTimeCompare([]byte(c.code), []byte(code)) == 1 {
			p.codes = append(p.codes[:i], p.codes[i+1:]...)
			writeJSON(w, 200, map[string]string{"token": p.token, "fp": p.fp})
			return
		}
	}
	writeJSON(w, 404, map[string]string{"error": "invalid_code"})
}
