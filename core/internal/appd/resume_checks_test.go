package appd

// Hostile checks of TLS session resumption on the pinned channel. Each test
// attacks one claim of resume.go and its wiring in dialPinned, and watches the
// outcome from the server's side (ticketServer, resume_test.go) or on the wire.
// Several are guards: they hold today and are here so they keep holding.

import (
	"bytes"
	"context"
	"crypto/rand"
	"crypto/tls"
	"encoding/binary"
	"errors"
	"fmt"
	"go/ast"
	"go/parser"
	"go/token"
	"io"
	"io/fs"
	"net"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"sync"
	"testing"
	"time"
)

// More ClientHello extensions.
const (
	chkExtEMS               = 23 // RFC 7627: extended master secret
	chkExtEarlyData         = 42 // RFC 8446: 0-RTT data
	chkExtSupportedVersions = 43
	chkExtKeyShare          = 51
)

// Attack 1: somebody at the daemon's address presents the daemon's own
// certificate (it is public) without the daemon's key. The pin check passes on
// it and the handshake fails after that, at the server's signature. No request
// byte may reach it, nothing that connection yielded may be kept, and the next
// connection to it must again be a full, failing handshake: a session kept
// from it would "resume" there on the pinned leaf and carry the token. Then the
// same with a ticket of the real daemon cached.
func TestReplayedPinnedCertWithoutItsKeyKeepsNothing(t *testing.T) {
	for _, v := range tlsVersions {
		t.Run(v.name, func(t *testing.T) {
			a, other := mintCert(t, "daemon"), mintCert(t, "other")
			daemon := newIdentity(t, a, v.max)
			replayer := newIdentity(t, testCert{
				cert: tls.Certificate{Certificate: a.cert.Certificate, PrivateKey: other.cert.PrivateKey},
				fp:   a.fp,
			}, v.max)
			replayer.provable = false
			srv := newTicketServer(t, replayer)
			cl, _ := pinnedTo(t, srv, a.fp, func(c *Config) { c.ProbeTimeout = 2 * time.Second })
			tr := cl.pinnedTransport(testToken, []string{a.fp})

			attack := func(what string, wantOffered int) {
				t.Helper()
				n, mark := srv.count(), len(srv.plaintext())
				_, err := dialVia(tr, srv.addr)
				var pm *PinMismatchError
				if err == nil || errors.As(err, &pm) {
					t.Fatalf("%s: want a handshake that fails after the pin passed, got %v", what, err)
				}
				t.Logf("%s: %v", what, err)
				if h := srv.handshakes(t, n+1)[n]; wantOffered >= 0 && h.offered != wantOffered {
					t.Fatalf("%s: the attempt offered %d tickets, want %d: %+v", what, h.offered, wantOffered, h)
				}
				if _, err := cl.Do(context.Background(), "POST", "/v1/devices", map[string]string{"secret": "body-" + testToken}); err == nil {
					t.Fatalf("%s: a request went through a server without the pinned key", what)
				}
				for i, h := range srv.handshakes(t, n+2)[n:] {
					if h.resumed || h.accepted != 0 || h.err == nil || h.path != "" || h.auth != "" {
						t.Fatalf("%s: connection %d at the replayer: %+v", what, i, h)
					}
				}
				if got := srv.plaintext()[mark:]; got != "" {
					t.Fatalf("%s: application bytes reached the replayer:\n%s", what, got)
				}
			}
			attack("nothing cached", 0)
			attack("after a failed attempt", 0) // a ticket the replayer sealed was never kept

			srv.become(daemon)
			mustPing(t, cl)
			mustPing(t, cl)
			if hs := srv.handshakes(t, srv.count()); !hs[len(hs)-1].resumed {
				t.Fatalf("control: the daemon's ticket is not in use: %+v", hs[len(hs)-1])
			}
			srv.become(replayer)
			attack("a ticket of the daemon cached", 1)
			attack("after that", -1)
			srv.become(daemon)
			mustPing(t, cl)
		})
	}
}

// Attack 2: a re-pair while a connection of the old transport is still open.
// Its ticket arrives after the swap (a TLS 1.3 client takes tickets in on its
// first read) and must land in the old transport's cache, never in the new
// one: the new transport's first connection offers nothing.
func TestLateTicketOfTheOldTransportStaysThere(t *testing.T) {
	a, rotated := mintCert(t, "daemon"), mintCert(t, "rotated")
	srv := newTicketServer(t, newIdentity(t, a, tls.VersionTLS13))
	cl, _ := pinnedTo(t, srv, a.fp, nil)
	t2 := strings.Repeat("2", 64)
	for _, swap := range []struct {
		name string
		tok  string
		pins []string
	}{
		{"pin set", testToken, []string{a.fp, rotated.fp}},
		{"token", t2, []string{a.fp}},
	} {
		t.Run(swap.name, func(t *testing.T) {
			old := cl.pinnedTransport(testToken, []string{a.fp})
			inFlight, err := dialVia(old, srv.addr)
			if err != nil {
				t.Fatal(err)
			}
			fresh := cl.pinnedTransport(swap.tok, swap.pins)
			if fresh == old {
				t.Fatal("control: the swap kept the old transport")
			}
			exchangeOnce(t, inFlight) // the old connection takes its ticket in now
			n := srv.count()
			conn, err := dialVia(fresh, srv.addr)
			if err != nil {
				t.Fatal(err)
			}
			exchangeOnce(t, conn)
			if h := srv.handshakes(t, n+1)[n]; h.offered != 0 || h.resumed {
				t.Fatalf("the old transport's late ticket reached the new cache: %+v", h)
			}
			n = srv.count()
			if conn, err = dialVia(old, srv.addr); err != nil {
				t.Fatal(err)
			}
			exchangeOnce(t, conn)
			if h := srv.handshakes(t, n+1)[n]; !h.resumed {
				t.Fatalf("control: the late ticket was never taken in, so nothing above is tested: %+v", h)
			}
		})
	}
}

// Attack 2: two pairings alive at once against one address, two clients with
// two tokens: one's ticket is never offered by the other, and each resumes its
// own.
func TestTwoPairingsNeverShareATicket(t *testing.T) {
	a := mintCert(t, "daemon")
	srv := newTicketServer(t, newIdentity(t, a, tls.VersionTLS13))
	one, _ := pinnedTo(t, srv, a.fp, nil)
	t2 := strings.Repeat("2", 64)
	store := &MemoryPinStore{}
	_ = store.SavePins(PinSet{}.With(t2, a.fp))
	two := newTestClient(t, srv.url(), store, func(c *Config) { c.Tokens = StaticToken(t2) })
	mustPing(t, one)
	mustPing(t, one)
	mustPing(t, two)
	mustPing(t, two)
	mustPing(t, one)
	hs := srv.handshakes(t, 5)
	if !hs[1].resumed {
		t.Fatalf("control: the first pairing did not resume: %+v", hs[1])
	}
	if h := hs[2]; h.offered != 0 || h.resumed || h.auth != "Bearer "+t2 {
		t.Fatalf("the second pairing's first connection took the first one's ticket: %+v", h)
	}
	if !hs[3].resumed || hs[3].auth != "Bearer "+t2 || !hs[4].resumed || hs[4].auth != "Bearer "+testToken {
		t.Fatalf("each pairing must resume its own ticket: %+v", hs[3:])
	}
}

// Attack 3: one daemon on IPv4 and IPv6 loopback at one port, sharing a ticket
// key (so either COULD resume the other's ticket). By address, and by one name
// that resolves to both, a ticket goes back only to the address that issued it.
func TestTicketStaysWithItsAddressFamily(t *testing.T) {
	a := mintCert(t, "daemon")
	id := newIdentity(t, a, tls.VersionTLS13)
	ctx := context.Background()
	t.Run("by address", func(t *testing.T) {
		v4, v6, _, _ := chkDualLoopback(t, id)
		cl, _ := pinnedTo(t, v4, "", nil)
		dial := cl.dialPinned([]string{a.fp}, newSessionCache())
		via := func(s *ticketServer) handshake {
			t.Helper()
			n := s.count()
			conn, err := dial(ctx, "tcp", s.addr)
			if err != nil {
				t.Fatal(err)
			}
			exchangeOnce(t, conn)
			return s.handshakes(t, n+1)[n]
		}
		via(v4)
		if h := via(v6); h.offered != 0 || h.resumed {
			t.Fatalf("the IPv4 ticket was offered at IPv6: %+v", h)
		}
		if h := via(v6); !h.resumed {
			t.Fatalf("control: IPv6 did not resume its own: %+v", h)
		}
		if h := via(v4); !h.resumed {
			t.Fatalf("control: IPv4 did not resume its own: %+v", h)
		}
	})
	t.Run("one name, both addresses", func(t *testing.T) {
		names, err := net.DefaultResolver.LookupHost(ctx, "localhost")
		if err != nil || !slices.Contains(names, "127.0.0.1") || !slices.Contains(names, "::1") {
			t.Skipf("localhost resolves to %v here (%v), not to both loopbacks", names, err)
		}
		v4, v6, ln4, ln6 := chkDualLoopback(t, id)
		cl, _ := pinnedTo(t, v4, "", nil)
		dial := cl.dialPinned([]string{a.fp}, newSessionCache())
		_, port, _ := net.SplitHostPort(v4.addr)
		name := net.JoinHostPort("localhost", port)
		conn, err := dial(ctx, "tcp", name)
		if err != nil {
			t.Fatal(err)
		}
		reached, down, rest := conn.RemoteAddr().String(), ln4, v6
		if reached == v6.addr {
			down, rest = ln6, v4
		}
		exchangeOnce(t, conn)
		down.Close()
		if conn, err = dial(ctx, "tcp", name); err != nil {
			t.Fatal(err)
		}
		if got := conn.RemoteAddr().String(); got != rest.addr {
			t.Fatalf("control: the name reached %s, want %s", got, rest.addr)
		}
		exchangeOnce(t, conn)
		if h := rest.handshakes(t, 1)[0]; h.offered != 0 || h.resumed {
			t.Fatalf("the ticket of %s was offered to %s, reached by the same name: %+v", reached, rest.addr, h)
		}
	})
}

// Attack 3: a long run over many addresses keeps at most maxSessionAddrs
// sessions.
func TestSessionCacheStaysBounded(t *testing.T) {
	sessions := newSessionCache()
	for i := 0; i < 20*maxSessionAddrs; i++ {
		v := sessions.at(net.JoinHostPort(fmt.Sprintf("192.0.2.%d", 1+i%254), fmt.Sprint(1024+i)))
		v.passed(false)
		v.Put("", &tls.ClientSessionState{})
		sessions.mu.Lock()
		n := len(sessions.by)
		sessions.mu.Unlock()
		if n > maxSessionAddrs {
			t.Fatalf("after %d addresses the cache holds %d sessions, bound %d", i+1, n, maxSessionAddrs)
		}
	}
}

// Attack 4: the client never sends early data, and resumes only with a fresh
// key exchange. The ClientHello of a resumption (it carries the ticket) has no
// early_data extension, asks for psk_dhe_ke alone and carries a key share; and
// every hello still offers TLS 1.3 and 1.2 only (MinVersion unchanged).
func TestResumptionNeverOffersEarlyData(t *testing.T) {
	a := mintCert(t, "daemon")
	srv := newTicketServer(t, newIdentity(t, a, tls.VersionTLS13))
	var mu sync.Mutex
	var hellos [][]byte
	addr := chkFront(t, func(_ int, c net.Conn) {
		chkRelay(c, srv.addr, func(h []byte) {
			mu.Lock()
			defer mu.Unlock()
			hellos = append(hellos, h)
		})
	})
	cl, _ := pinnedTo(t, srv, "", nil)
	dial := cl.dialPinned([]string{a.fp}, newSessionCache())
	for i := 0; i < 2; i++ {
		conn, err := dial(context.Background(), "tcp", addr)
		if err != nil {
			t.Fatal(err)
		}
		resumed := conn.(*tls.Conn).ConnectionState().DidResume
		exchangeOnce(t, conn)
		if resumed != (i == 1) {
			t.Fatalf("control: connection %d resumed=%v", i, resumed)
		}
	}
	mu.Lock()
	defer mu.Unlock()
	if len(hellos) != 2 {
		t.Fatalf("recorded %d hellos, want 2", len(hellos))
	}
	for i, h := range hellos {
		_, ext, err := chkParseHello(h)
		if err != nil {
			t.Fatal(err)
		}
		if v := ext[chkExtSupportedVersions]; !bytes.Equal(v, []byte{4, 3, 4, 3, 3}) {
			t.Fatalf("hello %d offers versions % x, want TLS 1.3 and 1.2 only (04 03 04 03 03)", i, v)
		}
		if i == 0 {
			continue
		}
		if _, ok := ext[extPreSharedKey]; !ok {
			t.Fatal("control: the resuming hello carried no ticket")
		}
		if _, ok := ext[chkExtEarlyData]; ok {
			t.Fatal("the client offered early data (0-RTT)")
		}
		if m := ext[extPSKModes]; !bytes.Equal(m, []byte{1, 1}) {
			t.Fatalf("psk_key_exchange_modes % x, want psk_dhe_ke alone (01 01)", m)
		}
		if _, ok := ext[chkExtKeyShare]; !ok {
			t.Fatal("a resuming hello without a key share: no fresh key exchange")
		}
	}
}

// Attack 4: on TLS 1.2 crypto/tls keeps no lifetime of its own for a ticket,
// so sessionWindow is the only bound there. A server that keeps its ticket key
// and changes its certificate resumes on the old leaf inside the window only;
// the first connection after it judges the live leaf.
func TestSessionWindowBoundsTLS12Too(t *testing.T) {
	a, b := mintCert(t, "daemon"), mintCert(t, "renewed")
	keeps := newIdentity(t, a, tls.VersionTLS12)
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
			t.Fatalf("control: connection %d inside the window did not resume", i)
		}
		exchangeOnce(t, conn)
	}
	now = now.Add(2 * time.Second)
	n := srv.count()
	_, err = dial(ctx, "tcp", srv.addr)
	var pm *PinMismatchError
	if !errors.As(err, &pm) || pm.FP != b.fp {
		t.Fatalf("want the live leaf %s judged and refused, got %v", b.fp, err)
	}
	if h := srv.handshakes(t, n+1)[n]; h.offered != 0 || h.resumed {
		t.Fatalf("a TLS 1.2 session past its window was offered: %+v", h)
	}
}

// Attack 4, TLS 1.2: "resumed" is said by the server echoing the ClientHello's
// session ID. Somebody at the address who echoes it without the session's
// secret must get neither a resumed connection (which would skip the
// certificate) nor one byte of application data: the client derives its keys
// from the cached secret and the forged Finished fails under them.
func TestTLS12EchoedSessionIDWithoutTheSecretFails(t *testing.T) {
	a := mintCert(t, "daemon")
	srv := newTicketServer(t, newIdentity(t, a, tls.VersionTLS12))
	var (
		mu        sync.Mutex
		suite     uint16
		sawTicket bool
		after     []byte // the record types the forger got after the hello
	)
	addr := chkFront(t, func(i int, c net.Conn) {
		if i == 0 {
			chkRelay(c, srv.addr, nil)
			return
		}
		defer c.Close()
		_ = c.SetDeadline(time.Now().Add(5 * time.Second))
		hdr, hello, err := chkReadRecord(c)
		if err != nil || hdr[0] != 22 {
			return
		}
		sid, ext, err := chkParseHello(hello)
		if err != nil {
			return
		}
		mu.Lock()
		sawTicket = len(ext[extSessionTicket]) > 0
		s := suite
		mu.Unlock()
		random := make([]byte, 32)
		_, _ = rand.Read(random)
		body := append([]byte{3, 3}, random...)
		body = append(body, byte(len(sid)))
		body = append(body, sid...)
		body = append(body, byte(s>>8), byte(s), 0)   // the session's suite, no compression
		body = append(body, 0, 4, 0, chkExtEMS, 0, 0) // extended master secret, as the session had
		msg := append([]byte{2, 0, byte(len(body) >> 8), byte(len(body))}, body...)
		forged := make([]byte, 40)
		_, _ = rand.Read(forged)
		out := chkAppendRecord(nil, 22, msg)
		out = chkAppendRecord(out, 20, []byte{1})
		out = chkAppendRecord(out, 22, forged)
		if _, err := c.Write(out); err != nil {
			return
		}
		for {
			hdr, _, err := chkReadRecord(c)
			if err != nil {
				return
			}
			mu.Lock()
			after = append(after, hdr[0])
			mu.Unlock()
		}
	})
	cl, _ := pinnedTo(t, srv, "", nil)
	sessions := newSessionCache()
	dial := cl.dialPinned([]string{a.fp}, sessions)
	ctx := context.Background()
	conn, err := dial(ctx, "tcp", addr)
	if err != nil {
		t.Fatal(err)
	}
	mu.Lock()
	suite = conn.(*tls.Conn).ConnectionState().CipherSuite
	mu.Unlock()
	exchangeOnce(t, conn)
	sessions.mu.Lock()
	_, held := sessions.by[addr]
	sessions.mu.Unlock()
	if !held {
		t.Fatal("control: no TLS 1.2 session was kept from the real daemon")
	}
	if _, err = dial(ctx, "tcp", addr); err == nil {
		t.Fatal("a forger echoing the session ID completed a pinned handshake")
	}
	if !strings.Contains(err.Error(), "bad record MAC") {
		t.Fatalf("want the forged Finished refused under the session's keys (bad record MAC), got: %v", err)
	}
	for deadline := time.Now().Add(2 * time.Second); time.Now().Before(deadline); time.Sleep(10 * time.Millisecond) {
		mu.Lock()
		got := len(after)
		mu.Unlock()
		if got > 0 {
			break
		}
	}
	mu.Lock()
	defer mu.Unlock()
	if !sawTicket {
		t.Fatal("control: the client offered the forger no ticket, so nothing above is tested")
	}
	if slices.Contains(after, 23) {
		t.Fatalf("application data reached the forger: record types %v", after)
	}
}

// Attack 5: TryPreferred judges the live leaf with a full handshake even while
// the transport holds a ticket the preferred address would honour.
func TestTryPreferredNeverResumes(t *testing.T) {
	a := mintCert(t, "daemon")
	id := newIdentity(t, a, tls.VersionTLS13)
	lnP, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	pref, away := chkTicketServerOn(t, lnP, id), newTicketServer(t, id)
	store := &MemoryPinStore{}
	_ = store.SavePins(PinSet{}.With(testToken, a.fp))
	cl := newTestClient(t, pref.url(), store, func(c *Config) { c.Routes = []string{away.url()} })
	tr := cl.pinnedTransport(testToken, []string{a.fp})
	conn, err := dialVia(tr, pref.addr)
	if err != nil {
		t.Fatal(err)
	}
	exchangeOnce(t, conn) // the transport now holds a ticket for the preferred address
	lnP.Close()
	mustPing(t, cl) // the preferred address is down: the request moves away
	ln2, err := net.Listen("tcp", pref.addr)
	if err != nil {
		t.Skipf("the port was taken in between: %v", err)
	}
	back := chkTicketServerOn(t, ln2, id) // the same keys: it would honour that ticket
	if !cl.TryPreferred(t.Context()) {
		t.Fatal("control: did not move back to the preferred address")
	}
	if h := back.handshakes(t, 1)[0]; h.offered != 0 || h.resumed || h.path != "" {
		t.Fatalf("TryPreferred offered a ticket or sent a request: %+v", h)
	}
	if conn, err = dialVia(tr, back.addr); err != nil {
		t.Fatal(err)
	}
	defer conn.Close()
	if !conn.ConnectionState().DidResume {
		t.Fatal("control: the transport's ticket was not honoured there, so nothing above is tested")
	}
}

// Attack 5: no dialer in core/ but the pinned one has a session cache, and
// every pinned dial gets one of its own. Every ClientSessionCache in the
// module's code is the one in dialPinned, nothing builds an LRU cache or sets
// the field by assignment, and both calls of dialPinned pass a fresh
// newSessionCache(), never a shared one. A guard: it holds today.
func TestOnlyThePinnedDialerHoldsSessions(t *testing.T) {
	root := filepath.Join("..", "..")
	if _, err := os.Stat(filepath.Join(root, "go.mod")); err != nil {
		t.Fatalf("not inside the core module: %v", err)
	}
	var caches, dials []string
	fset := token.NewFileSet()
	err := filepath.WalkDir(root, func(path string, d fs.DirEntry, err error) error {
		if err != nil {
			return err
		}
		if d.IsDir() {
			if path != root && (d.Name() == "testdata" || d.Name() == "vendor" || strings.HasPrefix(d.Name(), ".")) {
				return filepath.SkipDir
			}
			return nil
		}
		if !strings.HasSuffix(path, ".go") || strings.HasSuffix(path, "_test.go") {
			return nil
		}
		f, err := parser.ParseFile(fset, path, nil, parser.SkipObjectResolution)
		if err != nil {
			return err
		}
		rel, _ := filepath.Rel(root, path)
		for _, decl := range f.Decls {
			where := filepath.ToSlash(rel) + ":"
			if fd, ok := decl.(*ast.FuncDecl); ok {
				where += fd.Name.Name
			}
			ast.Inspect(decl, func(n ast.Node) bool {
				switch n := n.(type) {
				case *ast.KeyValueExpr:
					if id, ok := n.Key.(*ast.Ident); ok && id.Name == "ClientSessionCache" {
						caches = append(caches, where)
					}
				case *ast.SelectorExpr:
					if n.Sel.Name == "ClientSessionCache" || n.Sel.Name == "NewLRUClientSessionCache" {
						caches = append(caches, where+" ."+n.Sel.Name)
					}
				case *ast.CallExpr:
					if chkCallName(n.Fun) == "dialPinned" {
						arg := "a cache that is not a fresh newSessionCache()"
						if len(n.Args) == 2 {
							if c, ok := n.Args[1].(*ast.CallExpr); ok && chkCallName(c.Fun) == "newSessionCache" && len(c.Args) == 0 {
								arg = "newSessionCache()"
							}
						}
						dials = append(dials, where+" "+arg)
					}
				}
				return true
			})
		}
		return nil
	})
	if err != nil {
		t.Fatal(err)
	}
	slices.Sort(caches)
	slices.Sort(dials)
	if want := []string{"internal/appd/client.go:dialPinned"}; !slices.Equal(caches, want) {
		t.Errorf("session caches in core: %q, want only %q", caches, want)
	}
	if want := []string{
		"internal/appd/client.go:pinnedTransport newSessionCache()",
		"internal/appd/routes.go:TryPreferred newSessionCache()",
	}; !slices.Equal(dials, want) {
		t.Errorf("pinned dials in core: %q, want %q", dials, want)
	}
}

func chkCallName(e ast.Expr) string {
	switch f := e.(type) {
	case *ast.Ident:
		return f.Name
	case *ast.SelectorExpr:
		return f.Sel.Name
	}
	return ""
}

// chkTicketServerOn is a ticketServer on a listener the test holds, so it can
// take the address down.
func chkTicketServerOn(t testing.TB, ln net.Listener, id identity) *ticketServer {
	t.Helper()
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

// chkDualLoopback is one identity on IPv4 and IPv6 loopback at one port.
func chkDualLoopback(t *testing.T, id identity) (v4, v6 *ticketServer, ln4, ln6 net.Listener) {
	t.Helper()
	ln4, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	_, port, _ := net.SplitHostPort(ln4.Addr().String())
	ln6, err = net.Listen("tcp", net.JoinHostPort("::1", port))
	if err != nil {
		ln4.Close()
		t.Skipf("no IPv6 loopback at port %s here: %v", port, err)
	}
	return chkTicketServerOn(t, ln4, id), chkTicketServerOn(t, ln6, id), ln4, ln6
}

// chkFront listens on loopback and hands each connection, numbered from 0, to
// handle.
func chkFront(t testing.TB, handle func(i int, c net.Conn)) string {
	t.Helper()
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	go func() {
		for i := 0; ; i++ {
			c, err := ln.Accept()
			if err != nil {
				return
			}
			go handle(i, c)
		}
	}()
	t.Cleanup(func() { ln.Close() })
	return ln.Addr().String()
}

// chkRelay passes c through to upstream, showing hello the client's first
// record (its ClientHello) on the way.
func chkRelay(c net.Conn, upstream string, hello func([]byte)) {
	defer c.Close()
	hdr, body, err := chkReadRecord(c)
	if err != nil {
		return
	}
	if hello != nil {
		hello(body)
	}
	up, err := net.Dial("tcp", upstream)
	if err != nil {
		return
	}
	defer up.Close()
	if _, err := up.Write(append(hdr[:], body...)); err != nil {
		return
	}
	go func() { _, _ = io.Copy(up, c) }()
	_, _ = io.Copy(c, up)
}

func chkReadRecord(r io.Reader) (hdr [5]byte, body []byte, err error) {
	if _, err = io.ReadFull(r, hdr[:]); err != nil {
		return hdr, nil, err
	}
	body = make([]byte, binary.BigEndian.Uint16(hdr[3:]))
	_, err = io.ReadFull(r, body)
	return hdr, body, err
}

func chkAppendRecord(b []byte, typ byte, body []byte) []byte {
	return append(append(b, typ, 3, 3, byte(len(body)>>8), byte(len(body))), body...)
}

// chkParseHello reads a ClientHello handshake message: its legacy session ID
// and its extensions by type.
func chkParseHello(msg []byte) (sid []byte, ext map[uint16][]byte, err error) {
	if len(msg) < 4 || msg[0] != 1 {
		return nil, nil, fmt.Errorf("not a ClientHello: % x", msg[:min(len(msg), 8)])
	}
	short := errors.New("a short ClientHello")
	p := msg[4:]
	vec := func(width int) ([]byte, bool) {
		if len(p) < width {
			return nil, false
		}
		n := 0
		for _, b := range p[:width] {
			n = n<<8 | int(b)
		}
		p = p[width:]
		if len(p) < n {
			return nil, false
		}
		v := p[:n]
		p = p[n:]
		return v, true
	}
	if len(p) < 34 {
		return nil, nil, short
	}
	p = p[34:] // legacy_version, random
	var ok bool
	if sid, ok = vec(1); !ok {
		return nil, nil, short
	}
	if _, ok = vec(2); !ok { // cipher suites
		return nil, nil, short
	}
	if _, ok = vec(1); !ok { // compression methods
		return nil, nil, short
	}
	all, ok := vec(2)
	if !ok {
		return nil, nil, short
	}
	ext = map[uint16][]byte{}
	for p = all; len(p) > 0; {
		if len(p) < 2 {
			return nil, nil, short
		}
		typ := binary.BigEndian.Uint16(p)
		p = p[2:]
		v, ok := vec(2)
		if !ok {
			return nil, nil, short
		}
		ext[typ] = v
	}
	return sid, ext, nil
}
