package console

import (
	"time"

	tea "github.com/charmbracelet/bubbletea"
)

// When a key may answer a question. One rule, for every way in which one can
// come up, change, move or be covered:
//
// ⚠ A KEY ANSWERS ONLY WHAT HAS BEEN WRITTEN TO THE TERMINAL, all of it and as
// it is now, and has stood there for a moment since the last key or change.
// Everything else has that moment begin again.
//
// So what was typed ahead answers nothing, nor what was meant for something
// else, a key held down, or one pressed behind another page.
//
// A frame that View has returned is not written yet: the program calls View
// after every key, and its renderer writes the newest one sixty times a second.
// So a burst of keys has frames that nobody will ever see. Which one the
// terminal has is told by the renderer (tea.WithFrames; passes).

const (
	settleFor = 700 * time.Millisecond // a text stands that long before it is answered
	calmFor   = 400 * time.Millisecond // and that long after a key, or in another place
	writeFor  = 40 * time.Millisecond  // so often it is looked whether the terminal has the newest frame
)

// shown is what of a question a frame has: its rows from from to end, of n.
type shown struct {
	card            *card
	step            int
	w, from, end, n int
	marks           string
}

// How far a frame has come.
const (
	isDrawn   = iota
	isDue     // the renderer has it, and may be still at it
	isWritten // the terminal has it
)

type seen struct {
	next shown // what the frame has that is being made
	now  shown // what the newest one has; zero: the page is not in it
	last shown // what the last one had that was written

	since  time.Time // when the newest one was made
	way    int
	frame  uint64 // the number of the newest one, once the renderer has it
	fresh  bool   // its text was not in the one before
	seenTo int    // up to there every row has been written
	all    bool   // every row has
	openAt time.Time
}

// drew: a frame has been made.
func (q *seen) drew() {
	if q.next == q.now {
		return
	}
	q.fresh = q.fresh || q.next.card != q.now.card || q.next.step != q.now.step
	q.now, q.since, q.way = q.next, time.Now(), isDrawn
}

// passes: a message has come. Between any two of them the program hands the
// newest frame to the renderer. So the first one after a frame was made tells
// its number, and any later one whether the terminal has got that far.
//
// Without frames, in a test that has no program, turn is the time that takes.
func (q *seen) passes(turn time.Duration, frames *tea.Frames) {
	if q.now.card == nil || q.way == isWritten {
		return
	}
	switch {
	case frames != nil:
		if q.way == isDrawn {
			q.frame, q.way = frames.Given(), isDue
		}
		if frames.Written() < q.frame {
			return
		}
	case q.way == isDrawn:
		if time.Since(q.since) >= turn {
			q.way = isDue
		}
		return
	}
	q.way = isWritten
	was := q.last
	was.marks = q.now.marks // a key set them that this page has taken
	if q.fresh || !q.all && q.now.end > q.seenTo {
		q.wait(settleFor)
	} else if was != q.now {
		q.wait(calmFor)
	}
	if q.last, q.fresh = q.now, false; q.now.from <= q.seenTo {
		q.seenTo = max(q.seenTo, q.now.end)
	}
	q.all = q.all || q.seenTo >= q.now.n
}

// wait keeps the question closed for d from now on.
func (q *seen) wait(d time.Duration) {
	if at := time.Now().Add(d); at.After(q.openAt) {
		q.openAt = at
	}
}

// anew: what was on the screen is not there any more.
func (q *seen) anew() { q.now, q.last, q.fresh = shown{}, shown{}, true }

// calm: part step of c is on the terminal as it is now, and nothing has
// happened for a moment. Without a question it is only the moment.
func (q *seen) calm(c *card, step int) bool {
	return !time.Now().Before(q.openAt) && (c == nil || q.way == isWritten && q.now.card == c && q.now.step == step)
}

type beat struct{}

// beats has messages come until the newest frame of the page is written.
func (m *model) beats(msg tea.Msg) tea.Cmd {
	if _, ok := msg.(beat); ok {
		if m.beating = false; m.q.way == isWritten || m.q.now.card == nil {
			return nil // a beat changes nothing, and what does has another one come
		}
	}
	if m.scr != scrAsk || m.q.card == nil || m.beating {
		return nil
	}
	m.beating = true
	d := m.turn + m.turn/4
	if m.q.way == isDue && m.frames == nil {
		d = 0
	}
	return func() tea.Msg { time.Sleep(d); return beat{} }
}
