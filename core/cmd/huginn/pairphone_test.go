package main

import (
	"bytes"
	"encoding/json"
	"net/http"
	"runtime"
	"slices"
	"strings"
	"sync/atomic"
	"testing"
	"time"

	"github.com/silencelen/huginn/core/internal/pairlink"
)

// `huginn pair-phone`: the core's answer (POST /core/pair-phone) printed as a
// QR for a terminal, or as JSON for a script.

const cliTok = "cli-test-token-0123456789abcdef0123456789abcdef0123"

// phoneAnswer is what a core sends, plus fields it must never have sent: a
// token, and art. The CLI prints only what it knows.
func phoneAnswer(t *testing.T) []byte {
	t.Helper()
	link, err := pairlink.Build(pairlink.Link{Code: "7K3M9QXR2D5T8VWZ4HJN6PBC", FP: strings.Repeat("3f", 32),
		URLs: []string{"https://192.0.2.10:8787", "https://huginn.example.com:8787"}})
	if err != nil {
		t.Fatal(err)
	}
	q, err := pairlink.Encode(link)
	if err != nil {
		t.Fatal(err)
	}
	b, _ := json.Marshal(map[string]any{
		"code": "7K3M9QXR2D5T8VWZ4HJN6PBC", "expiresAt": time.Now().Unix() + 600, "fp": strings.Repeat("3f", 32),
		"link": link, "hosts": []string{"192.0.2.10:8787", "huginn.example.com:8787"}, "qr": q,
		"token": cliTok, "art": "\x1b[2J",
	})
	return b
}

func phoneCore(t *testing.T, status int, body []byte) *atomic.Int32 {
	t.Helper()
	if runtime.GOOS == "windows" {
		t.Skip("the fake core listens on a unix socket path")
	}
	var n atomic.Int32
	fakeCore(t, http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodPost || r.URL.Path != "/core/pair-phone" {
			http.NotFound(w, r)
			return
		}
		n.Add(1)
		w.Header().Set("Content-Type", "application/json")
		w.WriteHeader(status)
		w.Write(body)
	}))
	return &n
}

func runPhone(args ...string) (int, string, string) {
	var o, e bytes.Buffer
	code := pairPhone(args, &o, &e)
	return code, o.String(), e.String()
}

func TestPairPhoneJSONIsTheMintAnswerAndHostsOnly(t *testing.T) {
	phoneCore(t, 200, phoneAnswer(t))
	code, out, errOut := runPhone("--json")
	if code != 0 {
		t.Fatalf("exit %d: %s", code, errOut)
	}
	var m map[string]any
	if err := json.Unmarshal([]byte(out), &m); err != nil {
		t.Fatalf("not JSON: %v\n%s", err, out)
	}
	keys := make([]string, 0, len(m))
	for k := range m {
		keys = append(keys, k)
	}
	slices.Sort(keys)
	if !slices.Equal(keys, []string{"code", "expiresAt", "fp", "hosts", "link"}) {
		t.Fatalf("keys %v", keys)
	}
	if strings.Contains(out, cliTok) || strings.ContainsAny(out, "\x1b▀") {
		t.Fatalf("--json printed the token or art:\n%s", out)
	}
}

func TestPairPhonePrintsTheQRTheCodeTheHostsAndTheExpiry(t *testing.T) {
	phoneCore(t, 200, phoneAnswer(t))
	code, out, errOut := runPhone()
	if code != 0 {
		t.Fatalf("exit %d: %s", code, errOut)
	}
	for _, want := range []string{"▀", "\x1b[0m", "7K3M-9QXR-2D5T-8VWZ-4HJN-6PBC", "192.0.2.10:8787", "huginn.example.com:8787", "expires in 10 min", "3f3f 3f3f"} {
		if !strings.Contains(out, want) {
			t.Fatalf("no %q in\n%s", want, out)
		}
	}
	if strings.Contains(out+errOut, cliTok) || strings.Contains(out, "\x1b[2J") {
		t.Fatalf("printed what the core should never have sent:\n%s", out)
	}
	// The art is the answer's own QR, drawn whole.
	var a struct{ QR pairlink.QR }
	json.Unmarshal(phoneAnswer(t), &a)
	if !strings.Contains(out, a.QR.HalfBlocks()) {
		t.Fatal("the art is not the QR the core sent")
	}
}

func TestPairPhoneNotPairedPointsAtCorePair(t *testing.T) {
	n := phoneCore(t, 409, []byte(`{"error":"not paired","notPaired":true}`))
	code, out, errOut := runPhone()
	if code != 1 || !strings.Contains(errOut, "huginn core pair --url") || out != "" {
		t.Fatalf("exit %d, out %q, err %q", code, out, errOut)
	}
	if n.Load() != 1 {
		t.Fatalf("%d calls", n.Load())
	}
}

func TestPairPhoneCoreErrorsArePrintedAsTheCoreSaysThem(t *testing.T) {
	phoneCore(t, 502, []byte(`{"error":"the server's huginn-appd is older than 3.22.0 and cannot make pairing codes: update huginn-appd on the server"}`))
	code, out, errOut := runPhone("--json")
	if code != 1 || out != "" || !strings.Contains(errOut, "older than 3.22.0") {
		t.Fatalf("exit %d, out %q, err %q", code, out, errOut)
	}
}

// A core that answers 200 with junk: refused rather than printed as a QR.
func TestPairPhoneRefusesAnAnswerThatIsNotAPairingLink(t *testing.T) {
	phoneCore(t, 200, []byte(`{"code":"x","link":"https://example.com/phish","qr":{"size":1,"rows":["1"]}}`))
	code, out, errOut := runPhone()
	if code != 1 || out != "" || !strings.Contains(errOut, "pairing link") {
		t.Fatalf("exit %d, out %q, err %q", code, out, errOut)
	}
}

func TestPairPhoneCoreNotRunning(t *testing.T) {
	if runtime.GOOS == "windows" {
		t.Skip("socket path")
	}
	fakeCore(t, http.NotFoundHandler()) // a fresh HOME…
	t.Setenv("XDG_RUNTIME_DIR", t.TempDir())
	code, _, errOut := runPhone()
	if code != 1 || !strings.Contains(errOut, "huginn core is not running") {
		t.Fatalf("exit %d, err %q", code, errOut)
	}
}

func TestPairPhoneUsage(t *testing.T) {
	code, _, errOut := runPhone("--nope")
	if code != 2 || !strings.Contains(errOut, "huginn pair-phone [--json]") {
		t.Fatalf("exit %d, err %q", code, errOut)
	}
	code, out, _ := runPhone("--help")
	if code != 0 || !strings.Contains(out, "huginn pair-phone [--json]") {
		t.Fatalf("--help: exit %d, %q", code, out)
	}
}
