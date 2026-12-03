package appd

// Hostile checks for D8 (core keep-alive and replay). The daemon READS THE
// WHOLE REQUEST, counts it (it has acted on it: typed the text, stopped the
// share), and only then does the connection break, before the answer reaches
// the core. Whatever the core then does, appd must have acted ONCE: a request
// that reached appd is not the core's to send again (net/http's own rule:
// after a byte is written, only an idempotent method or an Idempotency-Key is
// retried, transport.go shouldRetryRequest).

import (
	"context"
	"crypto/tls"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync/atomic"
	"testing"
)

// breakAfterReading: the request is read whole (appd has it), then the
// connection breaks. partial: the start of an answer goes out first, then a
// close; otherwise a reset before any answer byte.
func breakAfterReading(t *testing.T, w http.ResponseWriter, r *http.Request, partial bool) {
	io.Copy(io.Discard, r.Body)
	conn, _, err := w.(http.Hijacker).Hijack()
	if err != nil {
		t.Errorf("hijack: %v", err)
		return
	}
	if partial {
		conn.Write([]byte("HTTP/1.1 200 OK\r\nContent-Type: appl"))
		conn.Close()
		return
	}
	raw := conn
	if tc, ok := conn.(*tls.Conn); ok {
		raw = tc.NetConn()
	}
	if tcp, ok := raw.(*net.TCPConn); ok {
		tcp.SetLinger(0)
	}
	raw.Close()
}

// onceThenOK counts the POSTs to path; the first is read whole and then its
// connection breaks, every later one is answered.
func onceThenOK(t *testing.T, path string, partial bool, n *atomic.Int32) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		if r.Method == http.MethodPost && r.URL.Path == path {
			if n.Add(1) == 1 {
				breakAfterReading(t, w, r, partial)
				return
			}
		}
		w.Header().Set("Content-Type", "application/json")
		io.WriteString(w, `{"ok":true}`)
	}
}

func pinnedDaemonBreakingOnce(t *testing.T, path string, partial bool, n *atomic.Int32) *Client {
	c := mintCert(t, "d8")
	f := fakeDaemon(t, certCfg(c), goodAnswer(testToken, c), func(f *fake) { f.other = onceThenOK(t, path, partial, n) })
	return newTestClient(t, f.url(), &MemoryPinStore{}, nil)
}

// Typing into a session: a POST with a JSON body, sent by Do on a pooled
// connection; appd took it, the answer was lost.
func TestNonIdempotentHeldBodyPostAppdProcessedIsNotSentTwice(t *testing.T) {
	var n atomic.Int32
	cl := pinnedDaemonBreakingOnce(t, "/v1/sessions/main/keys", false, &n)
	ctx := context.Background()
	if _, err := cl.Do(ctx, http.MethodGet, "/v1/sessions", nil); err != nil {
		t.Fatal(err)
	}
	_, err := cl.Do(ctx, http.MethodPost, "/v1/sessions/main/keys", map[string]any{"text": "hello"})
	if got := n.Load(); got != 1 {
		t.Fatalf("appd acted on the POST %d times (err after the core was done: %v); a request appd had read whole was sent again", got, err)
	}
}

// Accepting or stopping a share through the /appd proxy: a POST without a
// body, forwarded with body == nil, which forwardOnce calls replayable.
func TestNonIdempotentForwardedBodilessPostAppdProcessedIsNotSentTwice(t *testing.T) {
	var n atomic.Int32
	cl := pinnedDaemonBreakingOnce(t, "/v1/shares/s1/stop", false, &n)
	ctx := context.Background()
	res, err := cl.Forward(ctx, http.MethodGet, "/v1/sessions", http.Header{}, nil)
	if err != nil {
		t.Fatal(err)
	}
	io.Copy(io.Discard, res.Body)
	res.Body.Close()
	res, err = cl.Forward(ctx, http.MethodPost, "/v1/shares/s1/stop", http.Header{}, nil)
	if err == nil {
		io.Copy(io.Discard, res.Body)
		res.Body.Close()
	}
	if got := n.Load(); got != 1 {
		t.Fatalf("appd acted on the forwarded POST %d times (err: %v); a request appd had read whole was sent again", got, err)
	}
}

// appd had already begun to ANSWER (a status line went out) when the
// connection died: past "before any byte of an answer" by any reading.
func TestNonIdempotentPostWithAPartialAnswerIsNotSentTwice(t *testing.T) {
	var n atomic.Int32
	cl := pinnedDaemonBreakingOnce(t, "/v1/pair/code", true, &n)
	ctx := context.Background()
	if _, err := cl.Do(ctx, http.MethodGet, "/v1/sessions", nil); err != nil {
		t.Fatal(err)
	}
	_, err := cl.Do(ctx, http.MethodPost, "/v1/pair/code", map[string]any{"a": 1})
	if got := n.Load(); got != 1 {
		t.Fatalf("appd had started answering, and still saw the POST %d times (err: %v)", got, err)
	}
}

func plainDaemonBreakingOnce(t *testing.T, path string, n *atomic.Int32) (*Client, *httptest.Server) {
	t.Setenv(PlaintextEnv, "local")
	srv := httptest.NewServer(onceThenOK(t, path, false, n))
	t.Cleanup(srv.Close)
	return newTestClient(t, "http://"+srv.Listener.Addr().String(), &MemoryPinStore{}, nil), srv
}

// The plain loopback transport, same failure.
func TestNonIdempotentPlainLoopbackPostAppdProcessedIsNotSentTwice(t *testing.T) {
	var n atomic.Int32
	cl, _ := plainDaemonBreakingOnce(t, "/v1/sessions/main/keys", &n)
	ctx := context.Background()
	if _, err := cl.Do(ctx, http.MethodGet, "/v1/sessions", nil); err != nil {
		t.Fatal(err)
	}
	_, err := cl.Do(ctx, http.MethodPost, "/v1/sessions/main/keys", map[string]any{"text": "hello"})
	if got := n.Load(); got != 1 {
		t.Fatalf("appd acted on the POST %d times (err: %v)", got, err)
	}
}

// CONTROL (green): net/http alone, on the same transport and the same
// failure, sends the POST once and reports the error.
func TestReplayControlNetHTTPAloneSendsThePostOnce(t *testing.T) {
	var n atomic.Int32
	cl, srv := plainDaemonBreakingOnce(t, "/v1/sessions/main/keys", &n)
	hc := &http.Client{Transport: cl.plainTransport()}
	res, err := hc.Get(srv.URL + "/v1/sessions")
	if err != nil {
		t.Fatal(err)
	}
	io.Copy(io.Discard, res.Body)
	res.Body.Close()
	req, _ := http.NewRequest(http.MethodPost, srv.URL+"/v1/sessions/main/keys", strings.NewReader(`{"text":"hello"}`))
	if res, err = hc.Do(req); err == nil {
		res.Body.Close()
		t.Fatalf("no error from a connection reset after the request")
	}
	if got := n.Load(); got != 1 {
		t.Fatalf("net/http alone sent the POST %d times", got)
	}
}

// CONTROL (green): a GET on a pooled connection the stale proxy killed is
// retried by net/http ITSELF (an idempotent method), without doReplayable;
// a GET passing on that proxy is no evidence for the core's retry.
func TestReplayControlNetHTTPRetriesAGetItself(t *testing.T) {
	t.Setenv(PlaintextEnv, "local")
	var gets atomic.Int32
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		gets.Add(1)
		io.WriteString(w, `{"ok":true}`)
	}))
	t.Cleanup(srv.Close)
	p := newStaleProxy(t, srv.Listener.Addr().String(), 0)
	cl := newTestClient(t, "http://"+p.ln.Addr().String(), &MemoryPinStore{}, nil)
	hc := &http.Client{Transport: cl.plainTransport()}
	for i := 0; i < 2; i++ {
		res, err := hc.Get("http://" + p.ln.Addr().String() + "/v1/y")
		if err != nil {
			t.Fatalf("round %d: net/http did not retry the GET itself: %v", i, err)
		}
		io.Copy(io.Discard, res.Body)
		res.Body.Close()
		p.poison()
	}
	if p.opened.Load() != 2 {
		t.Fatalf("%d connections; want 2 (the second GET re-dialled after the dead pooled one)", p.opened.Load())
	}
}
