package appd_test

import (
	"context"
	"crypto/tls"
	"crypto/x509"
	"encoding/json"
	"io"
	"net"
	"net/http"
	"slices"
	"strings"
	"sync/atomic"
	"testing"

	"github.com/silencelen/huginn/core/internal/appd"
	"github.com/silencelen/huginn/core/internal/appd/appdtest"
	"github.com/silencelen/huginn/core/internal/pairlink"
)

// QR pairing, the core's half: MintPairCode asks the paired daemon for a
// one-time code (POST /v1/pair/code) and checks the answer before anything
// shows it as a QR. Against the fake daemon, which proves itself as appd does.

const pairTok = "pair-test-token-0123456789abcdef0123456789abcdef"

func pairClient(t *testing.T, url string) *appd.Client {
	t.Helper()
	t.Setenv(appd.TokenEnv, "")
	t.Setenv(appd.PlaintextEnv, "")
	c, err := appd.New(appd.Config{URL: url, Tokens: appd.StaticToken(pairTok)})
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(c.Close)
	return c
}

func TestMintPairCodeSendsHTTPSRoutesOnlyDeduplicatedAtMostFour(t *testing.T) {
	srv, p := appdtest.NewPairServer(t, pairTok, nil)
	c := pairClient(t, srv.URL)
	pc, err := c.MintPairCode(context.Background(), []string{
		"https://192.0.2.10:8787",
		"https://192.0.2.10:8787/", // the same address
		"http://192.0.2.11:8787",   // cleartext: a phone never sends the code there
		srv.URL,                    // loopback: the phone's own 127.0.0.1 is not the server
		"https://localhost:8787",
		"https://huginn.example.com:8787",
		"https://a:b@192.0.2.15:8787", // userinfo
		"https://192.0.2.12:8787",
		"https://192.0.2.13:8787",
		"https://192.0.2.14:8787", // the fifth https address
	})
	if err != nil {
		t.Fatal(err)
	}
	want := []string{"https://192.0.2.10:8787", "https://huginn.example.com:8787", "https://192.0.2.12:8787", "https://192.0.2.13:8787"}
	if m := p.Mints(); len(m) != 1 || !slices.Equal(m[0], want) {
		t.Fatalf("mint sent %v, want %v", m, want)
	}
	l, err := pairlink.Parse(pc.Link)
	if err != nil {
		t.Fatal(err)
	}
	if l.Code != pc.Code || l.FP != pc.FP || pc.FP != appd.Fingerprint(srv.Certificate().Raw) {
		t.Fatalf("answer %+v, link %+v", pc, l)
	}
	if !slices.Equal(pc.Hosts, []string{"192.0.2.10:8787", "huginn.example.com:8787", "192.0.2.12:8787", "192.0.2.13:8787"}) {
		t.Fatalf("hosts %v", pc.Hosts)
	}
	if pc.ExpiresAt <= 0 {
		t.Fatalf("expiresAt %d", pc.ExpiresAt)
	}
	b, _ := json.Marshal(pc)
	if strings.Contains(string(b), pairTok) {
		t.Fatalf("the answer carries the token: %s", b)
	}
}

func TestPairRoutes(t *testing.T) {
	got := appd.PairRoutes([]string{"https://192.0.2.10:8787/", "HTTPS://192.0.2.10:8787", "https://[::1]:8787", "https://127.0.0.2:8787", "https://[2001:db8::1]:8787", ""})
	if !slices.Equal(got, []string{"https://192.0.2.10:8787", "https://[2001:db8::1]:8787"}) {
		t.Fatalf("got %v", got)
	}
	if got := appd.PairRoutes(nil); len(got) != 0 {
		t.Fatalf("nil gave %v", got)
	}
}

// closedURL is an https address nothing listens on: anything that dials it
// fails with a network error, so a refusal of another kind proves no dial.
func closedURL(t *testing.T) string {
	t.Helper()
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	u := "https://" + ln.Addr().String()
	ln.Close()
	return u
}

// A core on the server itself knows only loopback: the mint then leaves the
// addresses to appd (routes absent), rather than sending a phone to its own
// 127.0.0.1 or refusing.
func TestMintPairCodeWithNoUsableRouteLeavesTheRoutesToAppd(t *testing.T) {
	srv, p := appdtest.NewPairServer(t, pairTok, nil)
	pc, err := pairClient(t, srv.URL).MintPairCode(context.Background(), []string{srv.URL, "https://localhost:8787", "http://192.0.2.10:8787"})
	if err != nil {
		t.Fatal(err)
	}
	if m := p.Mints(); len(m) != 1 || len(m[0]) != 0 {
		t.Fatalf("mint sent %v", m)
	}
	if _, err := pairlink.Parse(pc.Link); err != nil {
		t.Fatal(err)
	}
}

func statusFake(t *testing.T, status int, body func(r *http.Request, fp string) string) (*appd.Client, *atomic.Int32) {
	t.Helper()
	var n atomic.Int32
	var fp atomic.Value
	srv := appdtest.NewServer(t, pairTok, http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		n.Add(1)
		w.Header().Set("Content-Type", "application/json")
		w.WriteHeader(status)
		io.WriteString(w, body(r, fp.Load().(string)))
	}))
	fp.Store(appd.Fingerprint(srv.Certificate().Raw))
	return pairClient(t, srv.URL), &n
}

var someRoute = []string{"https://192.0.2.10:8787"}

func TestMintPairCodeTokenRefused(t *testing.T) {
	c, n := statusFake(t, 401, func(*http.Request, string) string { return `{"error":"unauthorized"}` })
	_, err := c.MintPairCode(context.Background(), someRoute)
	if err == nil || !strings.Contains(err.Error(), "this core's token was refused") || n.Load() != 1 {
		t.Fatalf("got %v after %d requests", err, n.Load())
	}
	if !appd.IsAuth(err) {
		t.Fatalf("a 401 no longer reads as auth: %v", err)
	}
}

func TestMintPairCodeOlderDaemon(t *testing.T) {
	c, _ := statusFake(t, 404, func(*http.Request, string) string { return `{"error":"not found"}` })
	_, err := c.MintPairCode(context.Background(), someRoute)
	if err == nil || !strings.Contains(err.Error(), "the server's huginn-appd is older than 3.22.0") {
		t.Fatalf("got %v", err)
	}
}

func TestMintPairCodeNetworkErrorIsAPlainSentence(t *testing.T) {
	c := pairClient(t, closedURL(t))
	_, err := c.MintPairCode(context.Background(), someRoute)
	if err == nil {
		t.Fatal("minted against nothing")
	}
	msg := err.Error()
	if !strings.HasPrefix(msg, "could not reach the server at https://127.0.0.1:") {
		t.Fatalf("got %q", msg)
	}
	for _, jargon := range []string{"dial tcp", "connect:", "POST /v1", "probe"} {
		if strings.Contains(msg, jargon) {
			t.Fatalf("%q carries %q", msg, jargon)
		}
	}
}

// A daemon (or whatever answers in its name) that echoes the bearer back in an
// error: the text that reaches a terminal still never holds the token.
func TestMintPairCodeNeverPrintsTheToken(t *testing.T) {
	for _, status := range []int{400, 401, 404, 429, 500} {
		c, _ := statusFake(t, status, func(r *http.Request, _ string) string {
			return `{"error":"you sent ` + r.Header.Get("Authorization") + `"}`
		})
		_, err := c.MintPairCode(context.Background(), someRoute)
		if err == nil || strings.Contains(err.Error(), pairTok) {
			t.Fatalf("%d: %v", status, err)
		}
	}
	c, _ := statusFake(t, 200, func(*http.Request, string) string {
		return `{"code":"` + pairTok + `","expiresAt":1,"fp":"x","link":"` + pairTok + `"}`
	})
	_, err := c.MintPairCode(context.Background(), someRoute)
	if err == nil || strings.Contains(err.Error(), pairTok) {
		t.Fatalf("a junk answer echoing the token: %v", err)
	}
}

func TestMintPairCodeChecksTheAnswer(t *testing.T) {
	good := func(fp string, mutate func(m map[string]any)) string {
		code := "7K3M9QXR2D5T8VWZ4HJN6PBC"
		link, _ := pairlink.Build(pairlink.Link{Code: code, FP: fp, URLs: someRoute})
		m := map[string]any{"code": code, "expiresAt": 1900000000, "fp": fp, "link": link}
		mutate(m)
		b, _ := json.Marshal(m)
		return string(b)
	}
	other := strings.Repeat("ab", 32)
	for name, tc := range map[string]struct {
		mutate func(m map[string]any)
		want   string
	}{
		"fine": {func(map[string]any) {}, ""},
		"a fingerprint that is not the proved certificate's": {func(m map[string]any) {
			m["fp"] = other
			m["link"], _ = pairlink.Build(pairlink.Link{Code: m["code"].(string), FP: other, URLs: someRoute})
		}, "certificate"},
		"a link for another code": {func(m map[string]any) {
			m["link"], _ = pairlink.Build(pairlink.Link{Code: "0000000000000000000000AB", FP: m["fp"].(string), URLs: someRoute})
		}, "does not match"},
		"a link of a newer version": {func(m map[string]any) {
			m["link"] = strings.Replace(m["link"].(string), "v=1", "v=2", 1)
		}, "update huginn on this computer"},
		"no link":        {func(m map[string]any) { delete(m, "link") }, "pairing link"},
		"no expiry":      {func(m map[string]any) { delete(m, "expiresAt") }, "expiresAt"},
		"a short code":   {func(m map[string]any) { m["code"] = "ABC" }, "code"},
		"an http link u": {func(m map[string]any) { m["link"] = strings.Replace(m["link"].(string), "https%3A", "http%3A", 1) }, "pairing link"},
	} {
		t.Run(name, func(t *testing.T) {
			c, _ := statusFake(t, 200, func(_ *http.Request, fp string) string { return good(fp, tc.mutate) })
			pc, err := c.MintPairCode(context.Background(), someRoute)
			if tc.want == "" {
				if err != nil {
					t.Fatal(err)
				}
				return
			}
			if err == nil || !strings.Contains(err.Error(), tc.want) {
				t.Fatalf("want %q, got %+v %v", tc.want, pc, err)
			}
		})
	}
}

// The fake's redeem, which the phone lane is built against: TLS only, no
// token, the code once.
func TestFakeRedeemAnswersTheTokenOnce(t *testing.T) {
	srv, p := appdtest.NewPairServer(t, pairTok, nil)
	pc, err := pairClient(t, srv.URL).MintPairCode(context.Background(), someRoute)
	if err != nil {
		t.Fatal(err)
	}
	pool := x509.NewCertPool()
	pool.AddCert(srv.Certificate())
	hc := &http.Client{Transport: &http.Transport{TLSClientConfig: &tls.Config{RootCAs: pool}}}
	redeem := func(code string) (int, string) {
		res, err := hc.Post(srv.URL+"/v1/pair/redeem", "application/json", strings.NewReader(`{"code":"`+code+`"}`))
		if err != nil {
			t.Fatal(err)
		}
		defer res.Body.Close()
		b, _ := io.ReadAll(res.Body)
		return res.StatusCode, string(b)
	}
	if st, body := redeem(strings.ToLower(pairlink.GroupCode(pc.Code))); st != 200 || !strings.Contains(body, pairTok) {
		t.Fatalf("first redeem %d %s", st, body)
	}
	if st, body := redeem(pc.Code); st != 404 || !strings.Contains(body, "invalid_code") || strings.Contains(body, pairTok) {
		t.Fatalf("second redeem %d %s", st, body)
	}
	if p.Outstanding() != 0 {
		t.Fatalf("%d codes left", p.Outstanding())
	}
}
