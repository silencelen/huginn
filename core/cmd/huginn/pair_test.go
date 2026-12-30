package main

import (
	"io"
	"net/http"
	"runtime"
	"strings"
	"testing"
)

// Pairing refused by a core that runs is not answered with "it must be running".
func TestPairRefusedDoesNotSayTheCoreIsDown(t *testing.T) {
	if runtime.GOOS == "windows" {
		t.Skip("the fake core listens on a unix socket path")
	}
	fakeCore(t, http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(400)
		io.WriteString(w, `{"error":"this is not the token of the huginn at https://192.0.2.20:8787"}`)
	}))
	t.Setenv("HUGINN_APPD_TOKEN", "wrong")
	out, code := printed(t, func() int { return corePair([]string{"--url", "https://192.0.2.20:8787"}) })
	if code != 1 || !strings.Contains(out, "not the token") || strings.Contains(out, "must be running") {
		t.Fatalf("%d %s", code, out)
	}
	t.Setenv("XDG_RUNTIME_DIR", t.TempDir()) // no core there
	out, code = printed(t, func() int { return corePair([]string{"--url", "https://192.0.2.20:8787"}) })
	if code != 1 || !strings.Contains(out, "must be running") {
		t.Fatalf("no core: %d %s", code, out)
	}
}
