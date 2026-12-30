package ipc

import (
	"context"
	"io"
	"log"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"runtime"
	"testing"
)

// A core that ends after its folder was cleared must leave the socket alone
// that the next core has made at the same path.
func TestShutdownLeavesTheNextCoresSocketAlone(t *testing.T) {
	if runtime.GOOS == "windows" {
		t.Skip("a socket that is in use cannot be taken away there")
	}
	path := filepath.Join(t.TempDir(), "run", "core.sock")
	start := func() *Server {
		s := New(path, log.New(io.Discard, "", 0))
		s.Mux.HandleFunc("GET /core/status", func(w http.ResponseWriter, _ *http.Request) { io.WriteString(w, "{}") })
		if err := s.Listen(); err != nil {
			t.Fatal(err)
		}
		go s.Serve()
		return s
	}
	first := start()
	if !first.Reachable() {
		t.Fatal("its own socket is there, and it says that nobody reaches it")
	}
	os.RemoveAll(filepath.Dir(path))
	if first.Reachable() {
		t.Fatal("the socket is gone, and it says that it is reached")
	}
	second := start()
	defer second.Shutdown(context.Background())
	if first.Reachable() {
		t.Fatal("another core's socket is at its path, and it takes it for its own")
	}
	first.Shutdown(context.Background())
	c, err := net.Dial("unix", path)
	if err != nil {
		t.Fatalf("the first core took the second one's socket with it: %v", err)
	}
	c.Close()
	second.Shutdown(context.Background())
	if _, err := os.Lstat(path); !os.IsNotExist(err) {
		t.Fatal("its own socket is left behind")
	}
}
