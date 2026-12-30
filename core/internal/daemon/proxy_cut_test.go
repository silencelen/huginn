package daemon

import (
	"bytes"
	"compress/gzip"
	"fmt"
	"io"
	"net/http"
	"strings"
	"testing"
)

// The link to huginn breaks in the middle of an answer. Whoever asked the core
// must hear a broken connection, as it would from huginn itself: an answer
// without a length that the core ended in good order was half an answer that
// looked whole, and the app read it as "not like huginn does".
func TestProxyAnswerCutInTheMiddleIsNeverAWholeOne(t *testing.T) {
	text := `{"sessions":[` + strings.Repeat(`{"name":"orchard"},`, 3000) + `{}]}`
	var b bytes.Buffer
	z := gzip.NewWriter(&b)
	io.WriteString(z, text)
	z.Close()
	packed := b.Bytes()

	// cut writes the head and the first n bytes of body by hand, and hangs up.
	cut := func(head string, body []byte, n int) http.HandlerFunc {
		return func(w http.ResponseWriter, _ *http.Request) {
			c, rw, err := w.(http.Hijacker).Hijack()
			if err != nil {
				t.Error(err)
				return
			}
			rw.WriteString("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n" + head + "\r\n")
			rw.Write(body[:n])
			rw.Flush()
			c.Close()
		}
	}
	for name, h := range map[string]http.HandlerFunc{
		"with a length": cut(fmt.Sprintf("Content-Length: %d\r\n", len(text)), []byte(text), len(text)/2),
		"packed":        cut(fmt.Sprintf("Content-Encoding: gzip\r\nContent-Length: %d\r\n", len(packed)), packed, len(packed)/2),
		"in chunks":     cut("Transfer-Encoding: chunked\r\n", []byte(fmt.Sprintf("%x\r\n%s\r\n0\r\n\r\n", len(text), text)), len(text)/2),
		// All of the text is there, and what says that it is all is not.
		"packed, without its last byte": cut(fmt.Sprintf("Content-Encoding: gzip\r\nContent-Length: %d\r\n", len(packed)), packed, len(packed)-1),
		"in chunks, without the end":    cut("Transfer-Encoding: chunked\r\n", []byte(fmt.Sprintf("%x\r\n%s\r\n", len(text), text)), len(text)+6),
	} {
		t.Run(name, func(t *testing.T) {
			front, _ := proxyRig(t, h)
			res, err := http.Get(front.URL + "/appd/v1/sessions")
			if err != nil {
				return // nothing of it had left the core yet: heard as broken, too
			}
			defer res.Body.Close()
			got, err := io.ReadAll(res.Body)
			if err == nil {
				t.Fatalf("the answer was cut, and %d of %d bytes came as if they were all of it", len(got), len(text))
			}
		})
	}
}

// An event stream that breaks is a broken one, too, and what came before the break has arrived.
func TestProxyStreamCutKeepsWhatCame(t *testing.T) {
	front, _ := proxyRig(t, func(w http.ResponseWriter, _ *http.Request) {
		w.Header().Set("Content-Type", "text/event-stream")
		io.WriteString(w, "event: text\ndata: {\"n\":1}\n\n")
		w.(http.Flusher).Flush()
		c, _, err := w.(http.Hijacker).Hijack()
		if err != nil {
			t.Error(err)
			return
		}
		c.Close()
	})
	res, err := http.Get(front.URL + "/appd/v1/chats/c/messages")
	if err != nil {
		t.Fatal(err)
	}
	defer res.Body.Close()
	got, err := io.ReadAll(res.Body)
	if !strings.Contains(string(got), `{"n":1}`) {
		t.Fatalf("what came before the break is gone: %q", got)
	}
	if err == nil {
		t.Fatal("a stream that broke ended as one that was over")
	}
}

// A front end's connection can fall out of step, and then every answer on it
// is the one before. The answer names the request it belongs to, so that a
// front end can tell.
func TestProxyAnswerNamesItsRequest(t *testing.T) {
	var went string
	front, _ := proxyRig(t, func(w http.ResponseWriter, r *http.Request) {
		went = r.Header.Get("X-Huginn-Ask")
		io.WriteString(w, `{}`)
	})
	for _, path := range []string{"/appd/v1/sessions", "/appd/nothing-here"} {
		req, _ := http.NewRequest("GET", front.URL+path, nil)
		req.Header.Set("X-Huginn-Ask", "17")
		res, err := http.DefaultClient.Do(req)
		if err != nil {
			t.Fatal(err)
		}
		res.Body.Close()
		if got := res.Header.Get("X-Huginn-Ask"); got != "17" {
			t.Errorf("%s: the answer names request %q, want 17", path, got)
		}
	}
	if went != "" {
		t.Errorf("huginn was sent the number of a local request: %q", went)
	}
}

// The link broke after a message had left and before its answer: whoever sent it
// must not be told that it did not go.
func TestProxySendWithNoAnswerIsNotKnown(t *testing.T) {
	asked := 0
	front, _ := proxyRig(t, func(w http.ResponseWriter, r *http.Request) {
		asked++
		io.Copy(io.Discard, r.Body)
		c, _, err := w.(http.Hijacker).Hijack()
		if err != nil {
			t.Error(err)
			return
		}
		c.Close()
	})
	for _, body := range []string{`{"text":"hello"}`, ""} {
		asked = 0
		res, err := http.Post(front.URL+"/appd/v1/sessions/orchard/keys", "application/json", strings.NewReader(body))
		if err != nil {
			t.Fatal(err)
		}
		b, _ := io.ReadAll(res.Body)
		res.Body.Close()
		if res.StatusCode != 502 || !strings.Contains(string(b), "not known whether") || !strings.Contains(string(b), `"kind":"unreachable"`) {
			t.Errorf("body %q: %d %s", body, res.StatusCode, b)
		}
		if asked != 1 {
			t.Errorf("body %q: huginn was asked %d times", body, asked)
		}
	}
	res, err := http.Get(front.URL + "/appd/v1/sessions")
	if err != nil {
		t.Fatal(err)
	}
	b, _ := io.ReadAll(res.Body)
	res.Body.Close()
	if !strings.Contains(string(b), "reaching huginn") {
		t.Errorf("a read that failed has nothing unknown about it: %s", b)
	}
}
