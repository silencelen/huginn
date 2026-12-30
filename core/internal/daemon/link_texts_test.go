package daemon

import (
	"crypto/tls"
	"encoding/json"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"regexp"
	"strings"
	"testing"
	"time"

	"github.com/silencelen/huginn/core/internal/appd"
	"github.com/silencelen/huginn/core/internal/appd/appdtest"
)

// shared/core-link-texts.json: what the core hands a front end when it cannot reach a server, word for word, with the address and
// everything that differs from run to run put in one shape. The apps' sentences for them (LinkWords.kt) are tested on the same file,
// so a text that changes here is one the apps' tests have to be asked about.
type linkText struct {
	Case string `json:"case"`
	Kind string `json:"kind"`
	Text string `json:"text"`
}

func linkTexts(t *testing.T) []linkText {
	t.Helper()
	b, err := os.ReadFile(filepath.Join("..", "..", "..", "shared", "core-link-texts.json"))
	if err != nil {
		t.Fatal(err)
	}
	var f struct {
		Cases []linkText `json:"cases"`
	}
	if err := json.Unmarshal(b, &f); err != nil {
		t.Fatal(err)
	}
	return f.Cases
}

// What the core says of [url] through its own API, as the desktop asks it.
func saidThroughCore(t *testing.T, d *Daemon) (string, string) {
	t.Helper()
	front := httptest.NewServer(http.HandlerFunc(d.proxy))
	defer front.Close()
	res, err := http.Get(front.URL + "/appd/v1/sessions")
	if err != nil {
		t.Fatal(err)
	}
	defer res.Body.Close()
	b, _ := io.ReadAll(res.Body)
	var said struct{ Error, Kind string }
	if err := json.Unmarshal(b, &said); err != nil {
		t.Fatalf("%v: %s", err, b)
	}
	return said.Kind, said.Error
}

func TestWhatTheCoreHandsOverIsWhatTheAppsAreTestedOn(t *testing.T) {
	const token = "core-token"
	quiet := http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {})
	api := func(url string, tokens appd.TokenSource, pins appd.PinStore) *Daemon {
		a, err := appd.New(appd.Config{URL: url, Tokens: tokens, Pins: pins, RequestTimeout: 3 * time.Second, ProbeTimeout: time.Second, HandshakeTimeout: time.Second})
		if err != nil {
			t.Fatal(err)
		}
		return &Daemon{api: a}
	}
	// A server with a certificate that answers the challenge with [body].
	answers := func(status int, body string) string {
		s := httptest.NewTLSServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
			w.WriteHeader(status)
			_, _ = io.WriteString(w, body)
		}))
		t.Cleanup(s.Close)
		return s.URL
	}
	https := func(s *httptest.Server) string {
		t.Cleanup(s.Close)
		return strings.Replace(s.URL, "http://", "https://", 1)
	}
	// A listener that does [what] with every connection.
	listens := func(what func(net.Conn)) string {
		l, err := net.Listen("tcp", "127.0.0.1:0")
		if err != nil {
			t.Fatal(err)
		}
		t.Cleanup(func() { l.Close() })
		go func() {
			for {
				c, err := l.Accept()
				if err != nil {
					return
				}
				go what(c)
			}
		}()
		return "https://" + l.Addr().String()
	}
	real := appdtest.NewServer(t, token, quiet)
	// The certificate this token's server has proved before.
	pinned := func(fp string) appd.PinStore {
		p := &appd.MemoryPinStore{}
		if err := p.SavePins(appd.PinSet{Tag: appd.PinTag(token), Pins: []string{fp}}); err != nil {
			t.Fatal(err)
		}
		return p
	}
	its, another := appd.Fingerprint(real.Certificate().Raw), strings.Repeat("a", 64)
	l, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	gone := "https://" + l.Addr().String()
	l.Close()
	cuts := func(c net.Conn) {
		s := tls.Server(c, &tls.Config{Certificates: real.TLS.Certificates})
		_ = s.Handshake()
		b := make([]byte, 1<<10)
		_, _ = s.Read(b)
		s.Close()
	}
	got := map[string]linkText{}
	ask := func(name string, d *Daemon) {
		kind, text := saidThroughCore(t, d)
		got[name] = linkText{name, kind, sameShape(text)}
	}
	held := appd.StaticToken(token)
	ask("the token is another one", api(real.URL, appd.StaticToken("another-token"), nil))
	ask("somebody in between", api(answers(200, `{"version":"3.11.0","tls":{"v":1,"fp":"00","proof":"00"}}`), held, nil))
	ask("somebody in between who has no proof", api(answers(200, `{"version":"3.9.0"}`), held, pinned(another)))
	ask("somebody in between who does not answer TLS", api(https(httptest.NewServer(quiet)), held, pinned(another)))
	ask("a server without TLS", api(https(httptest.NewServer(quiet)), held, nil))
	ask("a server without the proof", api(answers(200, `{"version":"3.9.0"}`), held, nil))
	ask("a server with a newer proof", api(answers(200, `{"version":"9.0.0","tls":{"v":2,"fp":"00","proof":"00"}}`), held, nil))
	ask("something else, a page", api(answers(200, "<html>Welcome</html>"), held, nil))
	ask("something else, an error", api(answers(404, "not here"), held, nil))
	ask("off, or starting again", api(gone, held, nil))
	ask("no answer in time", api(listens(func(net.Conn) {}), held, nil))
	ask("cut off", api(listens(cuts), held, pinned(its)))
	ask("no token", api(real.URL, appd.StaticToken(""), nil))
	ask("not paired", &Daemon{})

	want := map[string]linkText{}
	for _, c := range linkTexts(t) {
		want[c.Case] = c
	}
	for name, g := range got {
		if w, ok := want[name]; !ok || w != g {
			b, _ := json.Marshal(g)
			t.Errorf("shared/core-link-texts.json has another text:\n%s", b)
		}
	}
	for name := range want {
		if _, ok := got[name]; !ok && !strings.HasPrefix(name, "by hand: ") {
			t.Errorf("shared/core-link-texts.json has a case nobody asks for: %q", name)
		}
	}
}

// One shape for what differs from run to run: ports, fingerprints, and this machine's address as one from the documentation.
func sameShape(s string) string {
	s = regexp.MustCompile(`127\.0\.0\.1:\d+->127\.0\.0\.1:\d+`).ReplaceAllString(s, "192.0.2.1:50000->192.0.2.10:8787")
	s = regexp.MustCompile(`127\.0\.0\.1:\d+`).ReplaceAllString(s, "192.0.2.10:8787")
	return regexp.MustCompile(`[0-9a-f]{64}`).ReplaceAllString(s, fmt.Sprintf("%064d", 0))
}
