package daemon

import (
	"encoding/json"
	"io"
	"net/http"
	"net/http/httptest"
	"slices"
	"strings"
	"sync/atomic"
	"testing"

	"github.com/silencelen/huginn/core/internal/appd"
	"github.com/silencelen/huginn/core/internal/appd/appdtest"
	"github.com/silencelen/huginn/core/internal/pairlink"
	"github.com/silencelen/huginn/core/internal/store"
)

// POST /core/pair-phone: the desktop's (and `huginn pair-phone`'s) source of a
// pairing QR. The core mints the code with the daemon it is paired with and
// sends the link, the code and the QR's modules.

const phoneTok = "phone-test-token-0123456789abcdef0123456789abcdef"

// phoneRig is a daemon paired (or not) with fake; routes are its route book.
func phoneRig(t *testing.T, fakeURL string, paired bool, routes ...string) *httptest.Server {
	t.Helper()
	d := pairRig(t)
	if paired {
		if err := d.secrets.Set(store.SecretToken, phoneTok); err != nil {
			t.Fatal(err)
		}
		if _, _, err := d.st.Update(func(c *store.Config) error {
			c.Appd.URL = fakeURL
			for _, r := range routes {
				c.Appd.Routes = append(c.Appd.Routes, store.Route{URL: r})
			}
			return nil
		}); err != nil {
			t.Fatal(err)
		}
	}
	// The client exists whether or not the core is paired: an unpaired core
	// must refuse on its own, before the client is asked anything.
	api, err := appd.New(appd.Config{URL: fakeURL, Routes: routes, Tokens: tokenSource{d.secrets}, Pins: pinStore{d.st}})
	if err != nil {
		t.Fatal(err)
	}
	d.api = api
	mux := http.NewServeMux()
	d.pairPhoneHandlers(mux)
	front := httptest.NewServer(mux)
	t.Cleanup(front.Close)
	return front
}

func postPhone(t *testing.T, front *httptest.Server) (int, map[string]any, string) {
	t.Helper()
	res, err := http.Post(front.URL+"/core/pair-phone", "application/json", nil)
	if err != nil {
		t.Fatal(err)
	}
	defer res.Body.Close()
	b, _ := io.ReadAll(res.Body)
	var m map[string]any
	_ = json.Unmarshal(b, &m)
	return res.StatusCode, m, string(b)
}

func TestPairPhoneAnswersTheLinkCodeHostsAndQR(t *testing.T) {
	t.Setenv(appd.TokenEnv, "")
	srv, p := appdtest.NewPairServer(t, phoneTok, nil)
	front := phoneRig(t, srv.URL, true, "https://192.0.2.10:8787", "http://192.0.2.11:8787", "https://huginn.example.com:8787")
	st, m, raw := postPhone(t, front)
	if st != 200 {
		t.Fatalf("%d %s", st, raw)
	}
	if strings.Contains(raw, phoneTok) {
		t.Fatalf("the answer carries the token: %s", raw)
	}
	// The loopback address the core itself uses is no address for a phone; a
	// book entry kept as http:// is dialled as https:// (NormalizeURL), and so
	// is the address the phone gets.
	if got := p.Mints(); len(got) != 1 || !slices.Equal(got[0], []string{"https://192.0.2.10:8787", "https://192.0.2.11:8787", "https://huginn.example.com:8787"}) {
		t.Fatalf("minted with %v", got)
	}
	var v struct {
		appd.PairCode
		QR pairlink.QR `json:"qr"`
	}
	if err := json.Unmarshal([]byte(raw), &v); err != nil {
		t.Fatal(err)
	}
	for _, k := range []string{"link", "code", "expiresAt", "fp", "hosts", "qr"} {
		if _, ok := m[k]; !ok {
			t.Fatalf("no %s in %s", k, raw)
		}
	}
	l, err := pairlink.Parse(v.Link)
	if err != nil || l.Code != v.Code || v.FP != appd.Fingerprint(srv.Certificate().Raw) {
		t.Fatalf("link %+v %v, answer %+v", l, err, v.PairCode)
	}
	if !slices.Equal(v.Hosts, []string{"192.0.2.10:8787", "192.0.2.11:8787", "huginn.example.com:8787"}) {
		t.Fatalf("hosts %v", v.Hosts)
	}
	want, err := pairlink.Encode(v.Link)
	if err != nil || v.QR.Size != want.Size || !slices.Equal(v.QR.Rows, want.Rows) || v.QR.Size < 21+2*pairlink.QuietZone {
		t.Fatalf("qr %d×%d, want the link's own (%d), %v", v.QR.Size, len(v.QR.Rows), want.Size, err)
	}
}

// counting is a fake daemon that counts every request past the proof.
func counting(t *testing.T, status int, body string) (*httptest.Server, *atomic.Int32) {
	var n atomic.Int32
	srv := appdtest.NewServer(t, phoneTok, http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		n.Add(1)
		w.Header().Set("Content-Type", "application/json")
		w.WriteHeader(status)
		io.WriteString(w, body)
	}))
	return srv, &n
}

func TestPairPhoneNotPairedSendsNothing(t *testing.T) {
	t.Setenv(appd.TokenEnv, "")
	srv, n := counting(t, 200, `{}`)
	front := phoneRig(t, srv.URL, false, "https://192.0.2.10:8787")
	st, m, raw := postPhone(t, front)
	if st != http.StatusConflict || m["notPaired"] != true || !strings.Contains(raw, "huginn core pair") {
		t.Fatalf("%d %s", st, raw)
	}
	if n.Load() != 0 {
		t.Fatalf("an unpaired core sent %d requests", n.Load())
	}
}

// A core on the server itself: no address a phone could use, so appd picks.
func TestPairPhoneWithOnlyItsOwnLoopbackAddressLeavesTheRoutesToAppd(t *testing.T) {
	t.Setenv(appd.TokenEnv, "")
	srv, p := appdtest.NewPairServer(t, phoneTok, nil)
	front := phoneRig(t, srv.URL, true, "https://localhost:8787", "https://[::1]:8787")
	st, _, raw := postPhone(t, front)
	if st != 200 {
		t.Fatalf("%d %s", st, raw)
	}
	if m := p.Mints(); len(m) != 1 || len(m[0]) != 0 {
		t.Fatalf("minted with %v", m)
	}
}

func TestPairPhoneMintRefusalIsTheSentence(t *testing.T) {
	t.Setenv(appd.TokenEnv, "")
	for status, want := range map[int]string{
		401: "this core's token was refused",
		404: "older than " + appd.PairMinVersion,
	} {
		srv, _ := counting(t, status, `{"error":"x"}`)
		front := phoneRig(t, srv.URL, true, "https://192.0.2.10:8787")
		st, m, raw := postPhone(t, front)
		if st != http.StatusBadGateway || !strings.Contains(m["error"].(string), want) || strings.Contains(raw, phoneTok) {
			t.Fatalf("%d: %d %s", status, st, raw)
		}
	}
}
