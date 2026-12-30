package daemon

import (
	"bytes"
	"compress/gzip"
	"io"
	"net/http"
	"strings"
	"testing"
)

// appd packs a long JSON answer for whoever names gzip. The core asks for it
// packed by itself (net/http), whatever the front end said, and unpacks it: the
// front end gets the text, never packed bytes without the header that says so.
func TestProxyPackedAnswer(t *testing.T) {
	want := `{"nodes":[` + strings.Repeat(`{"id":"n1","label":"ä € 🦫"},`, 20000) + `{}]}`
	var asked []string
	front, _ := proxyRig(t, func(w http.ResponseWriter, r *http.Request) {
		asked = append(asked, r.Header.Get("Accept-Encoding"))
		w.Header().Set("Content-Type", "application/json; charset=utf-8")
		w.Header().Set("Vary", "Accept-Encoding")
		if !strings.Contains(r.Header.Get("Accept-Encoding"), "gzip") {
			io.WriteString(w, want)
			return
		}
		var b bytes.Buffer
		z := gzip.NewWriter(&b)
		io.WriteString(z, want)
		z.Close()
		w.Header().Set("Content-Encoding", "gzip")
		w.Write(b.Bytes())
	})
	for _, front1 := range []string{"gzip", "", "identity"} {
		req, _ := http.NewRequest("GET", front.URL+"/appd/v1/sessions/s/graph", nil)
		req.Header.Set("Accept-Encoding", front1) // set by hand: the client unpacks nothing by itself
		res, err := http.DefaultClient.Do(req)
		if err != nil {
			t.Fatal(err)
		}
		b, err := io.ReadAll(res.Body)
		res.Body.Close()
		if err != nil {
			t.Fatal(err)
		}
		if ce := res.Header.Get("Content-Encoding"); ce != "" || string(b) != want {
			t.Fatalf("a front end that says %q got Content-Encoding %q and %d bytes, want the text of %d", front1, ce, len(b), len(want))
		}
		if cl := res.ContentLength; cl != -1 && cl != int64(len(want)) {
			t.Fatalf("Content-Length %d for %d bytes", cl, len(want))
		}
	}
	for _, a := range asked {
		if a != "gzip" {
			t.Fatalf("the core asked appd with Accept-Encoding %q, want gzip", a)
		}
	}
}
