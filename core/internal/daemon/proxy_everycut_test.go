package daemon

import (
	"fmt"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"net/url"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"

	"github.com/silencelen/huginn/core/internal/appd"
	"github.com/silencelen/huginn/core/internal/appd/appdtest"
)

// cutter is a plain relay in front of the stand-in server. Once armed, it lets
// so many bytes through in one direction and then resets both ends, or (stall)
// lets nothing more through and says nothing.
type cutter struct {
	ln    net.Listener
	to    string
	up    atomic.Int64 // bytes still let through to the server; negative: all
	down  atomic.Int64
	conns sync.Map
}

func newCutter(t *testing.T, to string) *cutter {
	t.Helper()
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	c := &cutter{ln: ln, to: to}
	c.up.Store(-1)
	c.down.Store(-1)
	go func() {
		for {
			a, err := ln.Accept()
			if err != nil {
				return
			}
			b, err := net.Dial("tcp", to)
			if err != nil {
				a.Close()
				continue
			}
			c.conns.Store(a, b)
			go c.pipe(a, b, &c.up)
			go c.pipe(b, a, &c.down)
		}
	}()
	t.Cleanup(func() {
		ln.Close()
		c.conns.Range(func(a, b any) bool { a.(net.Conn).Close(); b.(net.Conn).Close(); return true })
	})
	return c
}

func (c *cutter) pipe(from, to net.Conn, left *atomic.Int64) {
	buf := make([]byte, 16<<10)
	for {
		n, err := from.Read(buf)
		if n > 0 {
			if l := left.Load(); l >= 0 {
				k := int64(n)
				if k > l {
					k = l
				}
				to.Write(buf[:k])
				left.Add(-k)
				if k < int64(n) || left.Load() == 0 {
					time.Sleep(3 * time.Millisecond) // what went through is read before the reset
					for _, x := range []net.Conn{from, to} {
						if tc, ok := x.(*net.TCPConn); ok {
							tc.SetLinger(0)
						}
						x.Close()
					}
					left.Store(-1) // one cut
					return
				}
			} else if _, werr := to.Write(buf[:n]); werr != nil {
				from.Close()
				return
			}
		}
		if err != nil {
			to.Close()
			return
		}
	}
}

// Everything that changes something, cut after every so many bytes of the
// request and of the answer: huginn does it once at most, and whoever sent it
// is never told "could not reach huginn" of something huginn has done.
func TestProxyChangeCutAnywhereIsDoneOnceAndNeverCalledUnreached(t *testing.T) {
	var acted atomic.Int32
	fake := appdtest.NewServer(t, "core-token", http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		_, err := io.Copy(io.Discard, r.Body)
		if err == nil && r.Method != http.MethodGet {
			acted.Add(1)
		}
		w.Header().Set("Content-Type", "application/json")
		fmt.Fprintf(w, `{"ok":true,"pad":"%s"}`, strings.Repeat("x", 300))
	}))
	u, _ := url.Parse(fake.URL)
	relay := newCutter(t, u.Host)
	api, err := appd.New(appd.Config{URL: "https://" + relay.ln.Addr().String(), Tokens: appd.StaticToken("core-token")})
	if err != nil {
		t.Fatal(err)
	}
	d := &Daemon{api: api}
	front := httptest.NewServer(http.HandlerFunc(d.proxy))
	t.Cleanup(front.Close)

	kinds := []struct {
		method, path, body string
	}{
		{"POST", "/v1/sessions/orchard/keys", `{"text":"hello","keys":["Enter"]}`},
		{"POST", "/v1/accounts/a/activate", ""},
		{"DELETE", "/v1/sessions/orchard", ""},
		{"PATCH", "/v1/scratchpads/1", `{"content":"` + strings.Repeat("y", 40<<10) + `"}`},
		{"PUT", "/v1/apps/routes", `{"addrs":[]}`},
	}
	outcomes := map[string]int{}
	for _, warm := range []bool{true, false} {
		for _, k := range kinds {
			for _, dir := range []string{"up", "down"} {
				for _, n := range []int64{1, 20, 60, 120, 250, 330, 400, 480, 700, 1500, 9000, 30000, 44000} {
					relay.up.Store(-1)
					relay.down.Store(-1)
					if warm {
						if res, err := http.Get(front.URL + "/appd/v1/sessions"); err == nil {
							io.Copy(io.Discard, res.Body)
							res.Body.Close()
						}
					} else {
						relay.conns.Range(func(a, b any) bool { a.(net.Conn).Close(); b.(net.Conn).Close(); relay.conns.Delete(a); return true })
					}
					acted.Store(0)
					if dir == "up" {
						relay.up.Store(n)
					} else {
						relay.down.Store(n)
					}
					req, _ := http.NewRequest(k.method, front.URL+"/appd"+k.path, strings.NewReader(k.body))
					res, err := http.DefaultClient.Do(req)
					said := "a broken connection"
					if err == nil {
						b, rerr := io.ReadAll(res.Body)
						res.Body.Close()
						said = fmt.Sprintf("%d %s", res.StatusCode, b)
						if rerr != nil {
							said = "a broken answer"
						}
					}
					time.Sleep(2 * time.Millisecond)
					at := fmt.Sprintf("%s %s (%d bytes), warm %v, cut %s after %d", k.method, k.path, len(k.body), warm, dir, n)
					if got := acted.Load(); got > 1 {
						t.Errorf("%s: huginn did it %d times; said: %.90s", at, got, said)
					} else if got == 1 && strings.Contains(said, "reaching huginn") {
						t.Errorf("%s: huginn did it, and the app is told %.120s", at, said)
					} else if got == 0 && strings.HasPrefix(said, "200") {
						t.Errorf("%s: huginn did nothing, and the app is told %.60s", at, said)
					}
					outcomes[fmt.Sprintf("%d %.15s", acted.Load(), said)]++
				}
			}
		}
	}
	t.Logf("%v", outcomes)
}
