package appd

import (
	"crypto/tls"
	"sync"
	"time"
)

// sessionWindow is how long TLS resumption may stand in for a full handshake.
//
// ⚠ A RESUMED HANDSHAKE CARRIES NO CERTIFICATE. The leaf judged on it is the
// one crypto/tls restores from the session: the leaf of the full handshake the
// session descends from. Resuming proves the peer holds that handshake's
// ticket key, which somebody else at the address does not (it gets a full
// handshake and its own leaf judged). The one peer this cannot catch is a
// server that keeps its ticket key and changes its certificate, which only the
// daemon itself can do; so a session is offered for at most this long after
// its full handshake, however many resumed connections passed it on, and then
// a full handshake judges the live leaf. Five minutes is also Node's default
// session timeout, which appd does not change.
const sessionWindow = 5 * time.Minute

// maxSessionAddrs bounds one cache: a pinned transport talks to the few
// addresses of one daemon.
const maxSessionAddrs = 16

// sessionCache holds the TLS sessions of ONE pinned transport.
//
// ⚠ CREATED WITH ITS TRANSPORT AND DROPPED WITH IT. The transport is keyed by
// (token, pin set): a change of either is a new transport and so an empty
// cache, and nothing else holds this one. A ticket never crosses a pin set or
// a token, and the trust-anything probe has no cache at all.
type sessionCache struct {
	mu  sync.Mutex
	now func() time.Time
	by  map[string]cachedSession // by the address that issued it
}

type cachedSession struct {
	state *tls.ClientSessionState
	full  time.Time // when the full handshake it descends from judged its leaf
}

func newSessionCache() *sessionCache {
	return &sessionCache{now: time.Now, by: map[string]cachedSession{}}
}

// at is the cache as one connection to addr, the address it reached, sees it.
//
// ⚠ crypto/tls's own key is ignored: it is the ServerName, and the address
// only when dialled by IP, so a ticket from one address would be offered to
// every address a name reaches. Keyed by the address, a ticket goes back only
// to the address that issued it.
func (s *sessionCache) at(addr string) *sessionView { return &sessionView{s: s, addr: addr} }

// sessionView is one connection's view of the cache (a tls.ClientSessionCache).
// crypto/tls calls Get at most once per handshake, and Put for each session
// the connection yields or to drop one.
type sessionView struct {
	s       *sessionCache
	addr    string
	offered time.Time // the full-handshake time of the session Get handed out
	judged  time.Time // set when this connection's leaf passed the pin check
}

func (v *sessionView) Get(string) (*tls.ClientSessionState, bool) {
	v.s.mu.Lock()
	defer v.s.mu.Unlock()
	e, ok := v.s.by[v.addr]
	if !ok {
		return nil, false
	}
	// Both clocks: the monotonic one (immune to wall-clock jumps) and the wall
	// clock (Round(0) strips the monotonic reading), because the monotonic clock
	// stops while the machine sleeps, so a laptop waking after hours would
	// otherwise still offer a session from before it slept. A negative wall age
	// (the clock went back) also ends the session.
	now := v.s.now()
	if now.Sub(e.full) >= sessionWindow {
		delete(v.s.by, v.addr)
		return nil, false
	}
	if wall := now.Round(0).Sub(e.full.Round(0)); wall >= sessionWindow || wall < 0 {
		delete(v.s.by, v.addr)
		return nil, false
	}
	v.offered = e.full
	return e.state, true
}

func (v *sessionView) Put(_ string, cs *tls.ClientSessionState) {
	v.s.mu.Lock()
	defer v.s.mu.Unlock()
	if cs == nil {
		delete(v.s.by, v.addr)
		return
	}
	// ⚠ Never a session from a connection whose leaf did not pass the pin. A
	// handshake that fails AFTER the pin passed (a pinned certificate replayed
	// without its key) relies on crypto/tls storing sessions only after a
	// completed handshake; resume_checks_test.go proves that end to end.
	if v.judged.IsZero() {
		return
	}
	if _, ok := v.s.by[v.addr]; !ok && len(v.s.by) >= maxSessionAddrs {
		clear(v.s.by)
	}
	v.s.by[v.addr] = cachedSession{state: cs, full: v.judged}
}

// passed records that this connection's leaf passed the pin check. A full
// handshake opens a new window; a resumed one stays in the window of the
// session it resumed, and so do the tickets it is given.
func (v *sessionView) passed(resumed bool) {
	v.s.mu.Lock()
	defer v.s.mu.Unlock()
	if resumed {
		v.judged = v.offered
	} else {
		v.judged = v.s.now()
	}
}
