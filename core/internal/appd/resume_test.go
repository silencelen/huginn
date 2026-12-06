package appd

// TLS session resumption on the pinned channel. The core resumes its TLS
// sessions to the daemon, and every guarantee of the pinned channel holds on a
// resumed connection too: the leaf is judged (the one restored from the
// session), a ticket never crosses a pin set or a token, the trust-anything
// probe takes no part, and a server whose certificate changed is judged on that
// certificate rather than let through on an old ticket. Every test watches the
// tickets from the server's side, so "it resumed" and "nothing was offered" are
// seen, not assumed.

import (
	"bufio"
	"bytes"
	"context"
	"crypto/rand"
	"crypto/tls"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"slices"
	"strings"
	"sync"
	"testing"
	"time"
)

// ClientHello extensions that carry or ask for tickets.
const (
	extSessionTicket = 35 // RFC 5077: TLS 1.2 tickets (empty when only asked for)
	extPreSharedKey  = 41 // RFC 8446: a TLS 1.3 ticket offered
	extPSKModes      = 45 // RFC 8446: TLS 1.3 tickets wanted
)

var tlsVersions = []struct {
	name string
	max  uint16
}{{"TLS1.2", tls.VersionTLS12}, {"TLS1.3", tls.VersionTLS13}}

// identity is whoever answers at a ticketServer's address: its certificate,
// the key its tickets are sealed with, and whether it can prove the token.
type identity struct {
	cert       testCert
	ticketKey  [32]byte
	maxVersion uint16
	noTickets  bool
	provable   bool
}

func newIdentity(t testing.TB, c testCert, maxVersion uint16) identity {
	t.Helper()
	id := identity{cert: c, maxVersion: maxVersion, provable: true}
	if _, err := rand.Read(id.ticketKey[:]); err != nil {
		t.Fatal(err)
	}
	return id
}

// handshake is what the server saw of one connection.
type handshake struct {
	exts     []uint16 // the ClientHello's extensions
	offered  int      // tickets the client offered
	accepted int      // offered tickets this server could open
	issued   int      // tickets this server sealed for the client
	resumed  bool
	version  uint16
	err      error  // the server's side of the handshake
	path     string // the request the connection carried, if any
	auth     string
}

func (h handshake) asksForTickets() bool {
	return slices.Contains(h.exts, extSessionTicket) || slices.Contains(h.exts, extPreSharedKey) ||
		slices.Contains(h.exts, extPSKModes)
}

// ticketServer is a daemon on loopback that answers one request per
// connection, so every request is a handshake, and records each handshake and
// every application byte that reached it.
type ticketServer struct {
	addr string
	mu   sync.Mutex
	id   identity
	seen []handshake
	got  bytes.Buffer
}

func newTicketServer(t testing.TB, id identity) *ticketServer {
	t.Helper()
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	s := &ticketServer{addr: ln.Addr().String(), id: id}
	go func() {
		for {
			raw, err := ln.Accept()
			if err != nil {
				return
			}
			go s.serve(raw)
		}
	}()
	t.Cleanup(func() { ln.Close() })
	return s
}

func (s *ticketServer) url() string { return "https://" + s.addr }

// become puts somebody else at this address for the connections to come.
func (s *ticketServer) become(id identity) {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.id = id
}

func (s *ticketServer) count() int {
	s.mu.Lock()
	defer s.mu.Unlock()
	return len(s.seen)
}

func (s *ticketServer) plaintext() string {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.got.String()
}

// Write takes in the application bytes a connection delivered.
func (s *ticketServer) Write(p []byte) (int, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.got.Write(p)
}

func (s *ticketServer) record(h handshake) {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.seen = append(s.seen, h)
}

// handshakes waits until at least n connections are recorded (a refused one
// is recorded when the server reads the client's alert) and returns them.
func (s *ticketServer) handshakes(t testing.TB, n int) []handshake {
	t.Helper()
	for deadline := time.Now().Add(5 * time.Second); ; time.Sleep(5 * time.Millisecond) {
		s.mu.Lock()
		seen := slices.Clone(s.seen)
		s.mu.Unlock()
		if len(seen) >= n {
			return seen
		}
		if time.Now().After(deadline) {
			t.Fatalf("the server recorded %d connections, want %d", len(seen), n)
		}
	}
}

func (s *ticketServer) serve(raw net.Conn) {
	s.mu.Lock()
	id := s.id
	s.mu.Unlock()
	var h handshake
	cfg := &tls.Config{
		Certificates:           []tls.Certificate{id.cert.cert},
		MaxVersion:             id.maxVersion,
		SessionTicketsDisabled: id.noTickets,
		NextProtos:             []string{"http/1.1"},
	}
	cfg.SetSessionTicketKeys([][32]byte{id.ticketKey})
	cfg.GetConfigForClient = func(hello *tls.ClientHelloInfo) (*tls.Config, error) {
		h.exts = slices.Clone(hello.Extensions)
		return nil, nil
	}
	cfg.UnwrapSession = func(label []byte, cs tls.ConnectionState) (*tls.SessionState, error) {
		if len(label) == 0 {
			return nil, nil
		}
		h.offered++
		ss, err := cfg.DecryptTicket(label, cs)
		if ss != nil {
			h.accepted++
		}
		return ss, err
	}
	cfg.WrapSession = func(cs tls.ConnectionState, ss *tls.SessionState) ([]byte, error) {
		h.issued++
		return cfg.EncryptTicket(cs, ss)
	}
	tc := tls.Server(raw, cfg)
	defer tc.Close()
	_ = tc.SetDeadline(time.Now().Add(5 * time.Second))
	err := tc.Handshake()
	st := tc.ConnectionState()
	h.resumed, h.version, h.err = st.DidResume, st.Version, err
	if err != nil {
		s.record(h)
		return
	}
	req, err := http.ReadRequest(bufio.NewReader(io.TeeReader(tc, s)))
	if err != nil {
		s.record(h)
		return
	}
	_, _ = io.Copy(io.Discard, req.Body)
	h.path, h.auth = req.URL.Path, req.Header.Get("Authorization")
	s.record(h) // before the answer: a client holding the answer finds it recorded
	status, body := http.StatusOK, `{"ok":true}`
	if h.path == "/v1/challenge" {
		if id.provable {
			b, _ := json.Marshal(goodAnswer(testToken, id.cert)(req.URL.Query().Get("nonce")))
			body = string(b)
		} else {
			status, body = http.StatusNotFound, `{"error":"no such route"}`
		}
	}
	fmt.Fprintf(tc, "HTTP/1.1 %d %s\r\nContent-Type: application/json\r\nContent-Length: %d\r\nConnection: close\r\n\r\n%s",
		status, http.StatusText(status), len(body), body)
}

// exchangeOnce sends one request on a dialled connection and reads the
// answer, which is when a TLS 1.3 client takes in the server's tickets.
func exchangeOnce(t testing.TB, conn net.Conn) {
	t.Helper()
	defer conn.Close()
	_ = conn.SetDeadline(time.Now().Add(5 * time.Second))
	if _, err := io.WriteString(conn, "GET /v1/ping HTTP/1.1\r\nHost: daemon\r\nConnection: close\r\n\r\n"); err != nil {
		t.Fatal(err)
	}
	if _, err := io.ReadAll(conn); err != nil {
		t.Fatal(err)
	}
}

// dialVia opens one connection exactly as tr opens it for a request.
func dialVia(tr *http.Transport, addr string) (*tls.Conn, error) {
	conn, err := tr.DialTLSContext(context.Background(), "tcp", addr)
	if err != nil {
		return nil, err
	}
	return conn.(*tls.Conn), nil
}

func mustPing(t *testing.T, cl *Client) {
	t.Helper()
	if _, err := cl.Do(context.Background(), "GET", "/v1/ping", nil); err != nil {
		t.Fatal(err)
	}
}

func pinnedTo(t *testing.T, srv *ticketServer, fp string, mod func(*Config)) (*Client, *MemoryPinStore) {
	t.Helper()
	store := &MemoryPinStore{}
	if fp != "" {
		_ = store.SavePins(PinSet{}.With(testToken, fp))
	}
	return newTestClient(t, srv.url(), store, mod), store
}

// Attacks 1 and 6: a second connection to the same daemon resumes, on TLS 1.2
// and on 1.3, through the transport the requests use; it carries the leaf it
// was judged on, and requests over it carry the token as before.
func TestPinnedConnectionsResume(t *testing.T) {
	for _, v := range tlsVersions {
		t.Run(v.name, func(t *testing.T) {
			a := mintCert(t, "daemon")
			srv := newTicketServer(t, newIdentity(t, a, v.max))
			cl, _ := pinnedTo(t, srv, a.fp, nil)
			tr := cl.pinnedTransport(testToken, []string{a.fp})

			first, err := dialVia(tr, srv.addr)
			if err != nil {
				t.Fatal(err)
			}
			if first.ConnectionState().DidResume {
				t.Fatal("the first connection resumed a session nobody had")
			}
			exchangeOnce(t, first)
			second, err := dialVia(tr, srv.addr)
			if err != nil {
				t.Fatal(err)
			}
			cs := second.ConnectionState()
			exchangeOnce(t, second)
			if !cs.DidResume || cs.Version != v.max {
				t.Fatalf("second connection: resumed=%v version=%x, want a resumed %s", cs.DidResume, cs.Version, v.name)
			}
			if len(cs.PeerCertificates) == 0 || Fingerprint(cs.PeerCertificates[0].Raw) != a.fp {
				t.Fatal("a resumed connection must carry the leaf it was judged on")
			}
			if h := srv.handshakes(t, 2)[1]; h.offered != 1 || h.accepted != 1 || !h.resumed {
				t.Fatalf("the server's view of the second connection: %+v", h)
			}

			// The requests' own path: the server closes every connection, so
			// each request is a handshake, and each one resumes.
			n := srv.count()
			mustPing(t, cl)
			mustPing(t, cl)
			for i, h := range srv.handshakes(t, n+2)[n:] {
				if !h.resumed || h.auth != "Bearer "+testToken {
					t.Fatalf("request %d: %+v", i, h)
				}
			}
		})
	}
}

// Attack 2: the daemon's address starts answering with a certificate that is
// not pinned while a ticket from the pinned one is cached: a restarted daemon,
// or somebody else at the address; either way it does not hold the ticket key.
// The ticket is offered and goes nowhere: the handshake is a full one, the new
// leaf is refused with PinMismatchError, and no request byte reaches it.
func TestCertChangeWhileTicketCachedIsRefused(t *testing.T) {
	for _, v := range tlsVersions {
		t.Run(v.name, func(t *testing.T) {
			a, b := mintCert(t, "daemon"), mintCert(t, "impostor")
			daemon, impostor := newIdentity(t, a, v.max), newIdentity(t, b, v.max)
			impostor.provable = false
			srv := newTicketServer(t, daemon)
			cl, _ := pinnedTo(t, srv, a.fp, func(c *Config) { c.ProbeTimeout = 2 * time.Second })

			mustPing(t, cl)
			mustPing(t, cl)
			if h := srv.handshakes(t, 2)[1]; !h.resumed {
				t.Fatalf("control: the second request did not resume, so nothing below is tested: %+v", h)
			}

			// A request: refused in the handshake, then a re-proof the
			// impostor cannot answer. Only the tokenless challenge reaches it.
			srv.become(impostor)
			n, mark := srv.count(), len(srv.plaintext())
			if _, err := cl.Do(context.Background(), "POST", "/v1/devices", map[string]string{"secret": "body-" + testToken}); err == nil {
				t.Fatal("a server with an unpinned certificate was accepted")
			}
			var refused int
			for _, h := range srv.handshakes(t, n+2)[n:] {
				if h.auth != "" || (h.path != "" && h.path != "/v1/challenge") {
					t.Fatalf("a request reached the impostor: %+v", h)
				}
				if h.path == "" {
					refused++
					if h.offered != 1 || h.resumed || h.err == nil {
						t.Fatalf("the pinned attempt must offer the cached ticket and still be refused: %+v", h)
					}
				}
			}
			if refused != 1 {
				t.Fatalf("want one refused pinned attempt, saw %d", refused)
			}
			if got := srv.plaintext()[mark:]; strings.Contains(got, testToken) ||
				strings.Contains(strings.ToLower(got), "authorization") || strings.Contains(got, "/v1/devices") {
				t.Fatalf("request bytes reached an unpinned server:\n%s", got)
			}

			// The transport's own dial, a ticket cached again: the error is
			// PinMismatchError naming the new leaf.
			srv.become(daemon)
			mustPing(t, cl)
			srv.become(impostor)
			n = srv.count()
			_, err := dialVia(cl.pinnedTransport(testToken, []string{a.fp}), srv.addr)
			var pm *PinMismatchError
			if !errors.As(err, &pm) || pm.FP != b.fp {
				t.Fatalf("want PinMismatchError for %s, got %v", b.fp, err)
			}
			if h := srv.handshakes(t, n+1)[n]; h.offered != 1 || h.resumed || h.path != "" {
				t.Fatalf("the ticket must be offered and the handshake still a full, refused one: %+v", h)
			}
		})
	}
}

// Attack 3: a pin-set change and a token change each start an empty cache, so
// no connection after either one resumes a ticket from before it.
func TestPinSetOrTokenChangeStartsAnEmptyCache(t *testing.T) {
	a, rotated := mintCert(t, "daemon"), mintCert(t, "rotated")
	srv := newTicketServer(t, newIdentity(t, a, tls.VersionTLS13))
	cl, store := pinnedTo(t, srv, a.fp, nil)
	mustPing(t, cl)
	mustPing(t, cl)
	if h := srv.handshakes(t, 2)[1]; !h.resumed {
		t.Fatalf("control: the second request did not resume: %+v", h)
	}
	fresh := func(what, wantAuth string) {
		t.Helper()
		n := srv.count()
		mustPing(t, cl)
		mustPing(t, cl)
		hs := srv.handshakes(t, n+2)[n:]
		if hs[0].offered != 0 || hs[0].resumed || hs[0].auth != wantAuth {
			t.Fatalf("after %s the first connection offered an old ticket: %+v", what, hs[0])
		}
		if !hs[1].resumed {
			t.Fatalf("after %s the new cache did not resume: %+v", what, hs[1])
		}
	}
	// A rotation added a leaf; the one serving is still pinned.
	set, _ := store.LoadPins()
	_ = store.SavePins(set.With(testToken, rotated.fp))
	fresh("a pin-set change", "Bearer "+testToken)
	// The same pins under another token, as if that token had proved them.
	t2 := strings.Repeat("2", 64)
	set, _ = store.LoadPins()
	_ = store.SavePins(set.With(t2, a.fp))
	cl.tokens = StaticToken(t2)
	fresh("a token change", "Bearer "+t2)
}

// Attack 4: the trust-anything probe never offers, asks for or stores a
// ticket. The server seals one for anybody who asks; the probes never ask, and
// the pinned session survives them.
func TestProbeNeverOffersOrStoresATicket(t *testing.T) {
	for _, v := range tlsVersions {
		t.Run(v.name, func(t *testing.T) {
			a := mintCert(t, "daemon")
			srv := newTicketServer(t, newIdentity(t, a, v.max))
			cl, _ := pinnedTo(t, srv, "", nil)
			mustPing(t, cl) // no pin yet: a probe, then the request
			mustPing(t, cl)
			if _, err := cl.Prove(context.Background()); err != nil {
				t.Fatal(err)
			}
			mustPing(t, cl)
			hs := srv.handshakes(t, 5)
			if hs[0].path != "/v1/challenge" || hs[3].path != "/v1/challenge" {
				t.Fatalf("want probes at connections 0 and 3: %+v", hs)
			}
			for _, i := range []int{0, 3} {
				if h := hs[i]; h.asksForTickets() || h.offered != 0 || h.issued != 0 || h.resumed {
					t.Fatalf("probe connection %d took part in resumption: %+v", i, h)
				}
			}
			if !hs[1].asksForTickets() || hs[1].issued == 0 {
				t.Fatalf("control: the first pinned connection was not given a ticket: %+v", hs[1])
			}
			if !hs[2].resumed || !hs[4].resumed {
				t.Fatalf("the pinned connections around the probe must resume: %+v", hs)
			}
		})
	}
}

// Attack 5: a server that never resumes costs a full handshake and nothing
// else, also when it stops honouring a ticket the client holds.
func TestServerWithoutTicketsGetsFullHandshakes(t *testing.T) {
	for _, v := range tlsVersions {
		t.Run(v.name, func(t *testing.T) {
			a := mintCert(t, "daemon")
			off := newIdentity(t, a, v.max)
			off.noTickets = true
			srv := newTicketServer(t, off)
			cl, _ := pinnedTo(t, srv, a.fp, nil)
			for i := 0; i < 3; i++ {
				mustPing(t, cl)
			}
			for i, h := range srv.handshakes(t, 3) {
				if h.resumed || h.issued != 0 || h.err != nil {
					t.Fatalf("connection %d: %+v", i, h)
				}
			}
			on := off
			on.noTickets = false
			srv.become(on)
			mustPing(t, cl) // a ticket now cached
			srv.become(off)
			n := srv.count()
			mustPing(t, cl)
			h := srv.handshakes(t, n+1)[n]
			if h.resumed || h.err != nil {
				t.Fatalf("a refused ticket must cost a full handshake and nothing else: %+v", h)
			}
			if v.max == tls.VersionTLS13 && !slices.Contains(h.exts, extPreSharedKey) {
				t.Fatalf("control: the client held no ticket to offer: %+v", h)
			}
		})
	}
}

// Order step 2, proved rather than read in the docs: on a resumed connection
// crypto/tls restores PeerCertificates from the session and still calls
// VerifyConnection. One session is offered under a pin set that does not hold
// its leaf; the server accepts it (it holds the key) and the client refuses,
// naming the restored leaf, before any request: the check ran, on that leaf.
// The refused session is dropped, never offered again.
func TestResumedConnectionJudgesTheRestoredLeaf(t *testing.T) {
	for _, v := range tlsVersions {
		t.Run(v.name, func(t *testing.T) {
			a := mintCert(t, "daemon")
			srv := newTicketServer(t, newIdentity(t, a, v.max))
			cl, _ := pinnedTo(t, srv, "", nil)
			sessions := newSessionCache()
			ctx := context.Background()
			conn, err := cl.dialPinned([]string{a.fp}, sessions)(ctx, "tcp", srv.addr)
			if err != nil {
				t.Fatal(err)
			}
			exchangeOnce(t, conn)
			_, err = cl.dialPinned([]string{strings.Repeat("e", 64)}, sessions)(ctx, "tcp", srv.addr)
			var pm *PinMismatchError
			if !errors.As(err, &pm) || pm.FP != a.fp {
				t.Fatalf("want the restored leaf %s refused, got %v", a.fp, err)
			}
			if h := srv.handshakes(t, 2)[1]; !h.resumed || h.accepted != 1 || h.path != "" {
				t.Fatalf("the refusal must come on a resumed handshake, before any request: %+v", h)
			}
			if got := srv.plaintext(); strings.Count(got, "GET /v1/ping") != 1 {
				t.Fatalf("only the first connection's request may have arrived:\n%s", got)
			}
			conn, err = cl.dialPinned([]string{a.fp}, sessions)(ctx, "tcp", srv.addr)
			if err != nil {
				t.Fatal(err)
			}
			conn.Close()
			if h := srv.handshakes(t, 3)[2]; h.offered != 0 || h.resumed {
				t.Fatalf("a refused session was offered again: %+v", h)
			}
		})
	}
}

// sessionWindow, both ways it must hold. A server that keeps its ticket key
// and changes its certificate (only the daemon itself can) resumes on the leaf
// judged at the full handshake inside the window and only there: resumed
// connections pass their tickets on without extending it, and the first
// connection after it is a full handshake that judges the live leaf.
func TestSessionWindowBoundsResumption(t *testing.T) {
	a, b := mintCert(t, "daemon"), mintCert(t, "renewed")
	keeps := newIdentity(t, a, tls.VersionTLS13)
	srv := newTicketServer(t, keeps)
	cl, _ := pinnedTo(t, srv, "", nil)
	sessions := newSessionCache()
	now := time.Now()
	sessions.now = func() time.Time { return now }
	dial := cl.dialPinned([]string{a.fp}, sessions)
	ctx := context.Background()
	conn, err := dial(ctx, "tcp", srv.addr)
	if err != nil {
		t.Fatal(err)
	}
	exchangeOnce(t, conn)
	renewed := keeps
	renewed.cert = b
	srv.become(renewed)
	for i := 0; i < 2; i++ {
		now = now.Add(sessionWindow/2 - time.Second)
		conn, err := dial(ctx, "tcp", srv.addr)
		if err != nil {
			t.Fatalf("resumption %d inside the window: %v", i, err)
		}
		if !conn.(*tls.Conn).ConnectionState().DidResume {
			t.Fatalf("connection %d inside the window did not resume", i)
		}
		exchangeOnce(t, conn) // takes in the ticket this resumption was given
	}
	now = now.Add(2 * time.Second) // past the full handshake's window, not the last ticket's
	n := srv.count()
	_, err = dial(ctx, "tcp", srv.addr)
	var pm *PinMismatchError
	if !errors.As(err, &pm) || pm.FP != b.fp {
		t.Fatalf("want the live leaf %s judged and refused, got %v", b.fp, err)
	}
	if h := srv.handshakes(t, n+1)[n]; h.offered != 0 || h.resumed {
		t.Fatalf("a session past its window was offered: %+v", h)
	}
}

// A ticket goes back only to the address that issued it. Two servers sharing
// a ticket key (two addresses of one daemon), both reached by one name, the
// key crypto/tls would file a ticket under: the first one's ticket is not
// offered to the second, and is still offered to the first.
func TestTicketOfferedOnlyWhereItWasIssued(t *testing.T) {
	a := mintCert(t, "daemon")
	id := newIdentity(t, a, tls.VersionTLS13)
	one, two := newTicketServer(t, id), newTicketServer(t, id)
	cl, _ := pinnedTo(t, one, "", nil)
	dial := cl.dialPinned([]string{a.fp}, newSessionCache())
	ctx := context.Background()
	byName := func(s *ticketServer) string {
		_, port, _ := net.SplitHostPort(s.addr)
		return net.JoinHostPort("localhost", port)
	}
	conn, err := dial(ctx, "tcp", byName(one))
	if err != nil {
		t.Fatal(err)
	}
	exchangeOnce(t, conn)
	if conn, err = dial(ctx, "tcp", byName(two)); err != nil {
		t.Fatal(err)
	}
	exchangeOnce(t, conn)
	if h := two.handshakes(t, 1)[0]; h.offered != 0 || h.resumed {
		t.Fatalf("a ticket from one address was offered to another: %+v", h)
	}
	if conn, err = dial(ctx, "tcp", byName(one)); err != nil {
		t.Fatal(err)
	}
	defer conn.Close()
	if !conn.(*tls.Conn).ConnectionState().DidResume {
		t.Fatal("control: the first address's own ticket was not offered back to it")
	}
}

// A session is kept only from a connection whose leaf passed the pin check,
// is offered only at its own address, and a nil Put drops it.
func TestSessionStoredOnlyAfterThePinPassed(t *testing.T) {
	sessions := newSessionCache()
	const here, there = "192.0.2.1:8787", "192.0.2.2:8787"
	sessions.at(here).Put("", &tls.ClientSessionState{})
	if _, ok := sessions.at(here).Get(""); ok {
		t.Fatal("a session from a connection whose leaf was never judged was kept")
	}
	judged := sessions.at(here)
	judged.passed(false)
	judged.Put("", &tls.ClientSessionState{})
	if _, ok := sessions.at(here).Get(""); !ok {
		t.Fatal("control: a judged connection's session was not kept")
	}
	if _, ok := sessions.at(there).Get(""); ok {
		t.Fatal("a session was offered at another address")
	}
	sessions.at(here).Put("", nil)
	if _, ok := sessions.at(here).Get(""); ok {
		t.Fatal("a nil Put must drop the session")
	}
}

// The measurement behind sessionCache, a pinned handshake full against
// resumed, against a Go server on loopback (TestE2ERealAppd logs the same two
// against appd itself):
//
//	go test -run '^$' -bench PinnedHandshake ./internal/appd/
func BenchmarkPinnedHandshake(b *testing.B) {
	for _, v := range tlsVersions {
		for _, resume := range []bool{false, true} {
			name := v.name + "/full"
			if resume {
				name = v.name + "/resumed"
			}
			b.Run(name, func(b *testing.B) {
				a := mintCert(b, "daemon")
				srv := newTicketServer(b, newIdentity(b, a, v.max))
				cl, err := New(Config{URL: srv.url(), Tokens: StaticToken(testToken), Pins: &MemoryPinStore{}})
				if err != nil {
					b.Fatal(err)
				}
				defer cl.Close()
				ctx, pins, warm := context.Background(), []string{a.fp}, newSessionCache()
				conn, err := cl.dialPinned(pins, warm)(ctx, "tcp", srv.addr)
				if err != nil {
					b.Fatal(err)
				}
				exchangeOnce(b, conn)
				for b.Loop() {
					sessions := warm
					if !resume {
						sessions = newSessionCache()
					}
					conn, err := cl.dialPinned(pins, sessions)(ctx, "tcp", srv.addr)
					if err != nil {
						b.Fatal(err)
					}
					if conn.(*tls.Conn).ConnectionState().DidResume != resume {
						b.Fatalf("resumed = %v, want %v", !resume, resume)
					}
					conn.Close()
				}
			})
		}
	}
}
