package daemon

import (
	"errors"
	"io"
	"net/http"
	"strings"

	"github.com/silencelen/huginn/core/internal/appd"
	"github.com/silencelen/huginn/core/internal/ipc"
)

// /appd/* is the front ends' way to appd (D12, docs/design/desktop-via-core.md): the
// console and the desktop ask the core, and the core answers with its own
// token over its own proven, pinned route. The token never leaves this
// process, and there is one TLS and pinning implementation, not one per front
// end.
//
// It is TRANSPARENT, because the desktop sends everything through it:
//   - any method; the request body is streamed (up to appd's own 128 MiB
//     upload limit) with its own Content-Type;
//   - the response is copied as it arrives, flushed as it goes, whatever it
//     is: an event stream (GET or POST), a 25 s long poll, an image;
//   - appd's status, body and headers come back as appd sent them;
//   - a caller's X-Huginn-Client and X-Huginn-Notify reach appd as its own,
//     so appd still tells the desktop from the core (pane lease, notify claim);
//   - no fixed timeout: the caller's connection ends a request.
//
// Only /v1/ paths are forwarded. The socket already admits only this user
// (peer check) speaking this protocol (protoGate).

func (d *Daemon) apiClient() *appd.Client {
	d.mu.Lock()
	defer d.mu.Unlock()
	return d.api
}

// askHeader numbers a front end's request, and the answer carries the same
// number: on a connection that fell out of step the answers are those of earlier
// requests, whole and well-formed, and nothing else tells them apart (#84).
const askHeader = "X-Huginn-Ask"

func (d *Daemon) proxy(w http.ResponseWriter, r *http.Request) {
	if n := r.Header.Get(askHeader); n != "" {
		w.Header().Set(askHeader, n)
		r.Header.Del(askHeader) // between these two only
	}
	// ⚠ THE PATH AS IT ARRIVED, STILL ESCAPED, never r.URL.Path. That one is
	// decoded, and the appd client parses its path as a URL: a segment a front
	// end escaped on purpose (HuginnClient.seg makes the chat id
	// "../sessions/main?" the one segment "..%2Fsessions%2Fmain%3F") came back
	// to life as "/", "?" and "..", and the chat's Delete reached appd as
	// DELETE /v1/sessions/main. Escaped, appd reads exactly what the front end
	// sent, as it does when the front end talks to it directly, and an address
	// inside a segment keeps its slashes there.
	path := strings.TrimPrefix(r.URL.EscapedPath(), "/appd")
	if !strings.HasPrefix(path, "/v1/") {
		ipc.WriteJSON(w, http.StatusNotFound, map[string]string{"error": "the core forwards /appd/v1/... only"})
		return
	}
	if r.URL.RawQuery != "" {
		path += "?" + r.URL.RawQuery
	}
	// The desktop app is the front end that names itself: the tray's tooltip
	// tells a share bound to it ("your screen") from another client's.
	if d.watch != nil {
		d.watch.learnDesktop(r.Header.Get("X-Huginn-Client"))
	}
	api := d.apiClient()
	if api == nil {
		ipc.WriteJSON(w, http.StatusServiceUnavailable, map[string]string{"error": "huginn core is not paired with huginn: run `huginn core pair`", "kind": "unpaired"})
		return
	}
	var body io.Reader
	if r.Body != nil && r.Body != http.NoBody && (r.ContentLength != 0 || len(r.TransferEncoding) > 0) {
		if r.ContentLength > appd.MaxForwardBody {
			ipc.WriteJSON(w, http.StatusRequestEntityTooLarge, map[string]string{"error": "request body too large"})
			return
		}
		body = http.MaxBytesReader(w, r.Body, appd.MaxForwardBody)
	}
	res, err := api.Forward(r.Context(), r.Method, path, r.Header, body)
	if err != nil {
		var mb *http.MaxBytesError
		if errors.As(err, &mb) {
			ipc.WriteJSON(w, http.StatusRequestEntityTooLarge, map[string]string{"error": "request body too large"})
			return
		}
		if r.Context().Err() != nil {
			return // the caller went; nobody to answer
		}
		if r.Method != http.MethodGet && r.Method != http.MethodHead && appd.MayHaveArrived(err) {
			// It had left, and no answer came: "could not reach" would have it sent twice. The kind stays what
			// it was: a screen's capture sends a smaller frame after "unreachable".
			ipc.WriteJSON(w, http.StatusBadGateway, map[string]string{"error": "The link to huginn broke before it answered, so it is not known whether this arrived. Look before you send it again.", "kind": linkKind(err)})
			return
		}
		ipc.WriteJSON(w, http.StatusBadGateway, map[string]string{"error": "reaching huginn: " + err.Error(), "kind": linkKind(err)})
		return
	}
	defer res.Body.Close()
	for k, v := range res.Header {
		if appd.ForwardableResponseHeader(k) {
			w.Header()[k] = v
		}
	}
	w.WriteHeader(res.StatusCode)
	if err := copyFlushing(w, res.Body); err != nil && r.Context().Err() == nil {
		// ⚠ THE LINK BROKE IN THE MIDDLE OF THE ANSWER, AND WHOEVER ASKED HAS TO
		// HEAR IT. Returning here ends the answer in good order wherever it has no
		// length of its own, and that is every one appd packed (unpacked on the way,
		// its length is not known): the app got half a session list as a whole
		// one and said "that address answered, but not like huginn does" (#84).
		// This closes the connection instead, as huginn itself would have.
		panic(http.ErrAbortHandler)
	}
}

// linkKind names why appd could not be reached, for the front end's banner.
func linkKind(err error) string {
	var pm *appd.PinMismatchError
	switch {
	case errors.As(err, &pm), errors.Is(err, appd.ErrIntercepted), errors.Is(err, appd.ErrOldDaemon),
		strings.Contains(err.Error(), "tls handshake"):
		return "tls"
	case appd.IsAuth(err):
		return "auth"
	}
	return "unreachable"
}

// copyFlushing copies src to w, flushing after every read: an event stream's
// line, a long poll's answer and a download's chunks all leave as they come.
// The error is src's: it broke before its end. nil when it ended, and when w is
// gone.
func copyFlushing(w http.ResponseWriter, src io.Reader) error {
	fl, _ := w.(http.Flusher)
	buf := make([]byte, 32<<10)
	for {
		n, err := src.Read(buf)
		if n > 0 {
			if _, werr := w.Write(buf[:n]); werr != nil {
				return nil
			}
			if fl != nil {
				fl.Flush()
			}
		}
		if err == io.EOF {
			return nil
		}
		if err != nil {
			return err
		}
	}
}
