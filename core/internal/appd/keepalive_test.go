package appd

import (
	"context"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"
)

// appd runs with Node's default keep-alive: it closes a connection idle for
// 5 s. A core that kept its idle connections for 30 s sent the first request
// after a pause (the first POST after pairing, while the person scanned a
// code) down a connection appd had already closed, and a POST that dies
// there is not replayable by net/http: "write: broken pipe", a 502 to the
// desktop.

// staleProxy sits between the core and a daemon and behaves like a link whose
// close notice is late (a mesh hop, a NAT): after the daemon side has idled
// for idleAfter it closes the daemon's half but tells the core NOTHING, and
// the next bytes the core writes on that connection are answered with a reset.
type staleProxy struct {
	ln        net.Listener
	upstream  string
	idleAfter time.Duration
	mu        sync.Mutex
	conns     []*staleConn
	opened    atomic.Int32
}

type staleConn struct {
	client, up net.Conn
	zombie     atomic.Bool
	timer      *time.Timer
}

func newStaleProxy(t *testing.T, upstream string, idleAfter time.Duration) *staleProxy {
	t.Helper()
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	p := &staleProxy{ln: ln, upstream: upstream, idleAfter: idleAfter}
	t.Cleanup(func() { ln.Close() })
	go func() {
		for {
			cc, err := ln.Accept()
			if err != nil {
				return
			}
			up, err := net.Dial("tcp", upstream)
			if err != nil {
				cc.Close()
				continue
			}
			p.opened.Add(1)
			sc := &staleConn{client: cc, up: up}
			p.mu.Lock()
			p.conns = append(p.conns, sc)
			p.mu.Unlock()
			if idleAfter > 0 {
				sc.timer = time.AfterFunc(idleAfter, sc.die)
			}
			go p.pump(sc)
			go func() {
				buf := make([]byte, 32<<10)
				for {
					n, err := up.Read(buf)
					if n > 0 {
						if sc.timer != nil {
							sc.timer.Reset(idleAfter)
						}
						cc.Write(buf[:n])
					}
					if err != nil {
						if !sc.zombie.Load() {
							cc.Close()
						}
						return
					}
				}
			}()
		}
	}()
	return p
}

// die: the daemon side closes; the core is not told.
func (sc *staleConn) die() {
	sc.zombie.Store(true)
	sc.up.Close()
}

func (p *staleProxy) pump(sc *staleConn) {
	buf := make([]byte, 32<<10)
	for {
		n, err := sc.client.Read(buf)
		if n > 0 {
			if sc.zombie.Load() {
				if tc, ok := sc.client.(*net.TCPConn); ok {
					tc.SetLinger(0)
				}
				sc.client.Close()
				return
			}
			if sc.timer != nil {
				sc.timer.Reset(p.idleAfter)
			}
			sc.up.Write(buf[:n])
		}
		if err != nil {
			sc.up.Close()
			return
		}
	}
}

// poison makes every connection opened so far stale at once.
func (p *staleProxy) poison() {
	p.mu.Lock()
	defer p.mu.Unlock()
	for _, sc := range p.conns {
		sc.die()
	}
}

func TestPoolIdleStaysUnderAppdKeepAlive(t *testing.T) {
	const appdKeepAlive = 5 * time.Second
	c := newTestClient(t, "https://127.0.0.1:1", &MemoryPinStore{}, nil)
	if got := c.pinnedTransport(testToken, []string{"x"}).IdleConnTimeout; got <= 0 || got >= appdKeepAlive {
		t.Fatalf("pinned transport keeps idle connections %v; want under appd's %v", got, appdKeepAlive)
	}
	if got := c.plainTransport().IdleConnTimeout; got <= 0 || got >= appdKeepAlive {
		t.Fatalf("plain transport keeps idle connections %v; want under appd's %v", got, appdKeepAlive)
	}
}

// The first POST after a pause longer than appd's keep-alive.
func TestFirstPostAfterAPauseAppdClosedItsConnection(t *testing.T) {
	if testing.Short() {
		t.Skip("waits out appd's 5 s keep-alive")
	}
	c := mintCert(t, "ka")
	f := fakeDaemon(t, certCfg(c), goodAnswer(testToken, c))
	p := newStaleProxy(t, f.srv.Listener.Addr().String(), 5*time.Second)
	cl := newTestClient(t, "https://"+p.ln.Addr().String(), &MemoryPinStore{}, nil)
	ctx := context.Background()
	if _, err := cl.Do(ctx, http.MethodGet, "/v1/sessions", nil); err != nil {
		t.Fatal(err)
	}
	before := p.opened.Load()
	time.Sleep(5500 * time.Millisecond)
	if _, err := cl.Do(ctx, http.MethodPost, "/v1/pair/code", map[string]any{"a": 1}); err != nil {
		t.Fatalf("the first POST after the pause: %v", err)
	}
	if n := p.opened.Load() - before; n != 1 {
		t.Fatalf("%d new connections for the POST; want 1 (the old one dropped before appd's 5 s)", n)
	}
}

// A POST on a pooled connection that turns out dead is NOT sent again: a
// reset after the write does not prove appd never read it. A GET is retried.
func TestHeldBodyPostIsNotRetriedOnADeadPooledConnectionButAGetIs(t *testing.T) {
	c := mintCert(t, "ka")
	var posts atomic.Int32
	f := fakeDaemon(t, certCfg(c), goodAnswer(testToken, c), func(f *fake) {
		f.other = func(w http.ResponseWriter, r *http.Request) {
			if r.Method == http.MethodPost {
				posts.Add(1)
			}
			io.WriteString(w, `{"ok":true}`)
		}
	})
	p := newStaleProxy(t, f.srv.Listener.Addr().String(), 0)
	cl := newTestClient(t, "https://"+p.ln.Addr().String(), &MemoryPinStore{}, nil)
	ctx := context.Background()
	if _, err := cl.Do(ctx, http.MethodPost, "/v1/x", map[string]any{"a": 1}); err != nil {
		t.Fatal(err)
	}
	p.poison()
	before := p.opened.Load()
	if _, err := cl.Do(ctx, http.MethodPost, "/v1/x", map[string]any{"a": 2}); err == nil {
		t.Fatalf("a POST on a dead pooled connection succeeded; it must have been sent once and failed")
	}
	if posts.Load() != 1 || p.opened.Load() != before {
		t.Fatalf("daemon saw %d POSTs, %d new connections; want 1 and 0 (no second attempt)", posts.Load(), p.opened.Load()-before)
	}
	if _, err := cl.Do(ctx, http.MethodGet, "/v1/y", nil); err != nil {
		t.Fatal(err)
	}
	p.poison()
	if _, err := cl.Do(ctx, http.MethodGet, "/v1/y", nil); err != nil {
		t.Fatalf("a GET on a dead pooled connection was not retried: %v", err)
	}
}

// A frame upload (a streamed body) is never sent twice by the core.
func TestStreamedUploadIsNeverReSent(t *testing.T) {
	c := mintCert(t, "ka")
	var posts atomic.Int32
	f := fakeDaemon(t, certCfg(c), goodAnswer(testToken, c), func(f *fake) {
		f.other = func(w http.ResponseWriter, r *http.Request) {
			if r.Method == http.MethodPost {
				posts.Add(1)
				io.Copy(io.Discard, r.Body)
			}
			io.WriteString(w, `{"ok":true}`)
		}
	})
	p := newStaleProxy(t, f.srv.Listener.Addr().String(), 0)
	cl := newTestClient(t, "https://"+p.ln.Addr().String(), &MemoryPinStore{}, nil)
	ctx := context.Background()
	get := func() {
		res, err := cl.Forward(ctx, http.MethodGet, "/v1/sessions", http.Header{}, nil)
		if err != nil {
			t.Fatal(err)
		}
		io.Copy(io.Discard, res.Body)
		res.Body.Close()
	}
	get()
	p.poison()
	res, err := cl.Forward(ctx, http.MethodPost, "/v1/frames", http.Header{"Content-Type": {"application/octet-stream"}}, strings.NewReader("frame-bytes"))
	if err == nil {
		res.Body.Close()
	}
	// The dead connection fails the upload (the desktop re-sends it). The
	// first attempt never reached the daemon, so ANY upload the daemon sees
	// is the core sending the frame a second time.
	if err == nil {
		t.Fatalf("the upload on a dead connection reported success")
	}
	if posts.Load() != 0 {
		t.Fatalf("daemon saw %d uploads; the core re-sent a frame", posts.Load())
	}
}

// A forwarded GET is retried once on a dead pooled connection; a bodiless
// forwarded POST is not (appd may have acted on it before the connection died).
func TestForwardedGetIsRetriedOnceOnADeadPooledConnection(t *testing.T) {
	c := mintCert(t, "ka")
	var posts atomic.Int32
	f := fakeDaemon(t, certCfg(c), goodAnswer(testToken, c), func(f *fake) {
		f.other = func(w http.ResponseWriter, r *http.Request) {
			if r.Method == http.MethodPost {
				posts.Add(1)
			}
			io.WriteString(w, `{"ok":true}`)
		}
	})
	p := newStaleProxy(t, f.srv.Listener.Addr().String(), 0)
	cl := newTestClient(t, "https://"+p.ln.Addr().String(), &MemoryPinStore{}, nil)
	for i := 0; i < 2; i++ {
		res, err := cl.Forward(context.Background(), http.MethodGet, "/v1/x", http.Header{}, nil)
		if err != nil {
			t.Fatalf("round %d: %v", i, err)
		}
		io.Copy(io.Discard, res.Body)
		res.Body.Close()
		p.poison()
	}
}

func TestForwardedBodilessPostIsNotRetriedOnADeadPooledConnection(t *testing.T) {
	c := mintCert(t, "ka")
	var posts atomic.Int32
	f := fakeDaemon(t, certCfg(c), goodAnswer(testToken, c), func(f *fake) {
		f.other = func(w http.ResponseWriter, r *http.Request) {
			if r.Method == http.MethodPost {
				posts.Add(1)
			}
			io.WriteString(w, `{"ok":true}`)
		}
	})
	p := newStaleProxy(t, f.srv.Listener.Addr().String(), 0)
	cl := newTestClient(t, "https://"+p.ln.Addr().String(), &MemoryPinStore{}, nil)
	res, err := cl.Forward(context.Background(), http.MethodGet, "/v1/x", http.Header{}, nil)
	if err != nil {
		t.Fatal(err)
	}
	io.Copy(io.Discard, res.Body)
	res.Body.Close()
	p.poison()
	before := p.opened.Load()
	res, err = cl.Forward(context.Background(), http.MethodPost, "/v1/shares/s1/stop", http.Header{}, nil)
	if err == nil {
		res.Body.Close()
		t.Fatalf("a bodiless POST on a dead pooled connection succeeded; it must not be re-sent")
	}
	if posts.Load() != 0 || p.opened.Load() != before {
		t.Fatalf("daemon saw %d POSTs, %d new connections; the core re-sent the POST", posts.Load(), p.opened.Load()-before)
	}
}

// Plain loopback transport: same retry.
func TestPlainLoopbackDoesNotRetryAPostButRetriesAGet(t *testing.T) {
	t.Setenv(PlaintextEnv, "local")
	var posts atomic.Int32
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Method == http.MethodPost {
			posts.Add(1)
		}
		io.WriteString(w, `{"ok":true}`)
	}))
	t.Cleanup(srv.Close)
	p := newStaleProxy(t, srv.Listener.Addr().String(), 0)
	cl := newTestClient(t, "http://"+p.ln.Addr().String(), &MemoryPinStore{}, nil)
	t.Setenv(PlaintextEnv, "local")
	ctx := context.Background()
	if _, err := cl.Do(ctx, http.MethodPost, "/v1/x", map[string]any{"a": 1}); err != nil {
		t.Fatal(err)
	}
	p.poison()
	if _, err := cl.Do(ctx, http.MethodPost, "/v1/x", map[string]any{"a": 2}); err == nil {
		t.Fatalf("plain: a POST on a dead pooled connection succeeded; it must not be re-sent")
	}
	if posts.Load() != 1 {
		t.Fatalf("plain: daemon saw %d POSTs; want 1", posts.Load())
	}
	if _, err := cl.Do(ctx, http.MethodGet, "/v1/y", nil); err != nil {
		t.Fatal(err)
	}
	p.poison()
	if _, err := cl.Do(ctx, http.MethodGet, "/v1/y", nil); err != nil {
		t.Fatalf("plain: a GET was not retried: %v", err)
	}
}
