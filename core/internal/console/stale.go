package console

import (
	"errors"
	"net/http"
	"strings"
	"time"
)

// A page whose list could not be loaded keeps the last one, and says when that
// was. It never says "there is nothing": nobody knows.

// keep puts the last lists in place of what msg could not get.
func (m *model) keep(msg *fetched) {
	if msg.coreErr != nil { // nothing was asked for
		msg.st, msg.sessions, msg.devices, msg.hr, msg.lists = m.data.st, m.data.sessions, m.data.devices, m.data.hr, m.data.lists
		return
	}
	last := m.data
	for s, restore := range map[screen]func(){
		scrSessions: func() { msg.sessions = last.sessions },
		scrDevices:  func() { msg.devices = last.devices },
		scrUsage:    func() { msg.hr = last.hr },
		scrChats:    func() { msg.lists.chats = last.lists.chats },
		scrProjects: func() { msg.lists.projects = last.lists.projects },
		scrRounds:   func() { msg.lists.rounds = last.lists.rounds },
		scrArchive:  func() { msg.lists.archive = last.lists.archive },
	} {
		if m.settle(s, msg.bad[s]) {
			restore()
		}
	}
	if !msg.live {
		m.keepStatus(msg)
	}
}

// keepStatus is keep for what only a full load asks for.
func (m *model) keepStatus(msg *fetched) {
	if msg.coreErr != nil {
		msg.st = m.data.st
	} else if m.settle(scrCore, msg.bad[scrCore]) {
		msg.st = m.data.st
	}
}

// settle notes how loading page s went, and says whether it failed.
func (m *model) settle(s screen, err error) bool {
	if err == nil {
		delete(m.bad, s)
		m.okAt[s] = time.Now()
		return false
	}
	m.bad[s] = err
	return true
}

// down: huginn does not answer, as opposed to one page it would not give.
func (m *model) down() bool {
	for _, err := range m.bad {
		if unreachable(err) {
			return true
		}
	}
	return false
}

func unreachable(err error) bool {
	var e *apiError
	if !errors.As(err, &e) {
		return true // the core's socket, or the time was up
	}
	if e.Status == http.StatusServiceUnavailable && e.said && e.Kind == "" {
		return false // in the server's own words: it has answered
	}
	return e.Status == http.StatusBadGateway || e.Status == http.StatusServiceUnavailable || e.Status == http.StatusGatewayTimeout
}

// source is the list page s is drawn from; none for a page about this computer.
func source(s screen) (screen, bool) {
	switch s {
	case scrHome, scrAsk:
		return scrSessions, true
	case scrChat:
		return scrChats, true
	case scrProject:
		return scrProjects, true
	case scrSettings, scrHelp:
		return s, false
	}
	return s, true
}

// notice is the line above a page whose list is not from now.
func (m *model) notice(s screen) string {
	src, ok := source(s)
	if !ok || m.bad[src] == nil {
		return ""
	}
	why := whyNot(m.bad[src])
	if m.okAt[src].IsZero() {
		return "not loaded: " + why
	}
	return "as of " + hhmm(m.okAt[src]) + ": " + why
}

// none is what stands where a list has no rows: words, or that nobody knows.
func (m *model) none(s screen, words string) string {
	switch {
	case m.bad[s] == nil:
		return words
	case m.okAt[s].IsZero():
		return "this could not be loaded. It is loaded when the server answers; r tries now"
	}
	return "there were none at " + hhmm(m.okAt[s])
}

func hhmm(at time.Time) string {
	if now := time.Now(); at.YearDay() != now.YearDay() || at.Year() != now.Year() {
		return at.Format("2 Jan 15:04")
	}
	return at.Format("15:04")
}

// whyNot is an error in a few words.
func whyNot(err error) string {
	var e *apiError
	switch {
	case !errors.As(err, &e):
		return "the server does not answer"
	case e.Kind == "unpaired" || strings.Contains(e.Msg, "not paired"):
		return "huginn core is not paired with a server"
	case e.Kind == "auth" || e.Status == http.StatusUnauthorized || e.Status == http.StatusForbidden:
		return "the server does not accept this computer's token"
	case e.Kind == "tls":
		return "the server's certificate is not the one huginn core knows"
	case unreachable(err):
		return "the server does not answer"
	case e.Status == http.StatusNotFound:
		return "this server does not have it (it may be older than the console)"
	}
	return "the server said: " + oneLine(e.Msg)
}
