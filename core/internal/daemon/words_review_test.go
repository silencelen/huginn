package daemon

import (
	"encoding/json"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"github.com/silencelen/huginn/core/internal/appd"
	"github.com/silencelen/huginn/core/internal/appd/appdtest"
)

// What the desktop is really handed when huginn core cannot reach a server. The address stands in front of these words, in this core
// and in every released one, so the desktop's own sentence for them (LinkWords.kt) looks for them anywhere in it.
func wordsReviewSaid(t *testing.T, url, token string) string {
	t.Helper()
	api, err := appd.New(appd.Config{URL: url, Tokens: appd.StaticToken(token), RequestTimeout: 2 * time.Second})
	if err != nil {
		t.Fatal(err)
	}
	d := &Daemon{api: api}
	front := httptest.NewServer(http.HandlerFunc(d.proxy))
	defer front.Close()
	res, err := http.Get(front.URL + "/appd/v1/sessions")
	if err != nil {
		t.Fatal(err)
	}
	defer res.Body.Close()
	b, _ := io.ReadAll(res.Body)
	var said struct{ Error, Kind string }
	_ = json.Unmarshal(b, &said)
	t.Logf("%d kind=%s: %s", res.StatusCode, said.Kind, said.Error)
	return said.Error
}

func TestWordsReviewWhatTheDesktopIsHandedWhenTheProofFails(t *testing.T) {
	fake := appdtest.NewServer(t, "core-token", http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {}))
	wrongToken := wordsReviewSaid(t, fake.URL, "another-token")
	if !strings.HasPrefix(wrongToken, "reaching huginn: ") || !strings.Contains(wrongToken, appd.InterceptedText) {
		t.Errorf("a wrong token: the words the desktop looks for are not in it: %q", wrongToken)
	}
	plain := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) { io.WriteString(w, "{}") }))
	defer plain.Close()
	old := wordsReviewSaid(t, strings.Replace(plain.URL, "http://", "https://", 1), "core-token")
	if !strings.HasPrefix(old, "reaching huginn: ") || !strings.Contains(old, appd.OldDaemonText) {
		t.Errorf("an old server: the words the desktop looks for are not in it: %q", old)
	}
	l, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	gone := "https://" + l.Addr().String()
	l.Close()
	wordsReviewSaid(t, gone, "core-token")
}
