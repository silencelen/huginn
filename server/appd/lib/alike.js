'use strict';
// Is the question on the screen still the one that was answered, or the next one that looks just like it?
//
// Two helpers may ask for the very same, one behind the other, and so may one conversation, twice. Claude Code draws their place in the line only
// where the dialog has room for it, and in a window as wide as a phone it has none: then nothing on the screen tells them apart. The second one
// looked as if it had been answered: its answer was refused for that, and nobody heard that there was another.
//
// But an answer closes its dialog at once. So the next one stands there as soon as a look has seen anything else in between, or the request that
// was answered is gone while others wait for the same; and what still looks the same after CLOSED_MS was asked by another one, too, if Claude Code
// has written something since. One that stands still has not read the answer yet, and a second one would spoil the first.
// From then on whatever looks so has another fingerprint than the one before it: in every width, and after a restart of the daemon, too. Only what is
// asked anew, after a look has seen it gone and with nobody else waiting for the same, keeps its fingerprint, as every question does.
// Until it is known which of the two stands there nobody is told of it: a notice would name the one before, and none of its answers would count.

const crypto = require('crypto');
const fs = require('fs');
const { detectPrompt, promptFingerprint } = require('./pane');
const permhook = require('./permhook');

const CLOSED_MS = 8_000;
/** One that has written nothing for longer than this is not waited for: nobody is kept from answering. */
const STILL_MS = 60_000;
/** So many looks, and requests, are kept of a session. */
const KEPT = 40;

/** What the dialog of `prompt` (lib/pane.js detectPrompt with `shown`) looks like, whatever its width. */
const lookAt = (prompt) => prompt.shown || promptFingerprint(prompt);
/** That of the dialog on these rows, and its place in the line where it says that: `{look, place}`, or null where there is none. */
function lookOf(lines) {
  let p = null;
  try { p = detectPrompt(lines, { shown: true }); } catch { /* unreadable */ }
  return p ? { look: lookAt(p), place: (p.line && p.line.place) || null } : null;
}

function book(stateDir, { now = () => Date.now() } = {}) {
  /**
   * name -> what is known of a session. `turns`: of each look how many have gone, and how many names it has had besides its own. `done`: the requests
   * that they were of, and a request may be there for as long as its command runs. `gone`: how many have gone in all, those of looks that are no longer
   * kept, too. `open`: the one that was answered last, while it may still be drawn:
   * `{look, place, at, first, more, out}`, when the answer went in, the request that it was of where that is known, whether others waited for the same,
   * and when its pane had written its last (s), if that was long before.
   */
  const recs = new Map();
  function recOf(name) {
    let r = recs.get(name);
    if (!r) {
      const { turns, done, gone } = permhook.note(stateDir, name, 'alike') || {};
      r = { turns: new Map(Object.entries(turns || {})), done: Array.isArray(done) ? done : [], gone: Number(gone) || 0, open: null };
      recs.set(name, r);
    }
    return r;
  }
  /** The dialog that was answered is gone, and with it (`gone`) the request that it was of. `renamed`: the next one is there, or waits. */
  function over(name, r, renamed, gone = true) {
    const { look, first } = r.open;
    const [n, names] = r.turns.get(look) || [0, 0];
    r.turns.delete(look);
    r.turns.set(look, [n + 1, names + (renamed ? 1 : 0)]);     // the last one at the end
    if (r.turns.size > KEPT) r.turns.delete(r.turns.keys().next().value);
    if (first && gone) r.done = [...r.done, first].slice(-KEPT);
    r.gone++;
    r.open = null;
    permhook.setNote(stateDir, name, 'alike', { at: now(), turns: Object.fromEntries(r.turns), done: r.done, gone: r.gone });
  }
  return {
    /** Has an answer been typed into any dialog of it? Of all others nothing has to be known. */
    knows(name) { const r = recOf(name); return !!r.open || r.turns.size > 0; },
    /** An answer was typed into the dialog `on` (lookOf). `ids`: those of the requests that it may be of, the likeliest first. */
    answered(name, on, ids = []) {
      const r = recOf(name);
      if (r.open && !(on && r.open.look === on.look)) over(name, r, r.open.more);
      if (on) r.open = { ...on, at: now(), first: ids[0] || null, more: ids.length > 1, out: null };
      try { fs.mkdirSync(permhook.permDir(stateDir, name), { recursive: true, mode: 0o700 }); } catch { /* this daemon knows it all the same */ }
    },
    /** Its pane had written nothing since `out` when it was answered. */
    quiet(name, out) { const { open } = recOf(name); if (open) open.out = out; },
    /** What a look at the screen shows (lookOf). `waiting()`: the ids of the requests that it may be of. True where it says that the answered one is gone. */
    sees(name, on, waiting) {
      const r = recOf(name);
      const { open } = r;
      if (!open) return false;
      const same = !!on && on.look === open.look;
      const ids = open.first && same ? waiting() : [];
      if (same && !(on.place && open.place && on.place !== open.place) && !(ids.length && !ids.includes(open.first))) return false;
      over(name, r, same || open.more);
      return true;
    },
    /** After that look: may the dialog `on` be the one that was answered as well as the next that looks so? */
    unsure(name, on) { const { open } = recOf(name); return !!open && !!on && on.look === open.look; },
    /** Those that nobody has seen go in all that time: `{name, at, out}`. They are over (`passed`) unless the pane has still written nothing since `out`. */
    late() {
      return [...recs].filter(([, { open }]) => open && now() - open.at >= CLOSED_MS)
        .map(([name, { open }]) => ({ name, at: open.at, out: now() - open.at >= STILL_MS ? null : open.out }));
    },
    /**
     * Where a look has found the same there once more (`waiting`, the ids of the requests that it may be of). If no other one waits for that, it may be
     * the very one still, whose answer was lost: it can be answered anew then, but is not done.
     */
    passed(name, at, waiting) {
      const r = recOf(name);
      if (r.open && r.open.at === at) over(name, r, true, waiting.some((id) => id !== r.open.first));
    },
    /** How many that look so have gone. */
    turnOf(name, look) { return (recOf(name).turns.get(look) || [0])[0]; },
    /** The fingerprint of the dialog `on`, whose own is `print`. */
    printOf(name, print, on) {
      const [, nth] = (print && on && recOf(name).turns.get(on.look)) || [0, 0];
      return nth ? crypto.createHash('sha256').update(`${print} ${nth}`).digest('hex').slice(0, print.length) : print;
    },
    /** Was this request answered on the screen? */
    isDone(name, id) { return recOf(name).done.includes(id); },
    /** Both of that session. */
    of(name) { return { turnOf: (look) => this.turnOf(name, look), isDone: (id) => this.isDone(name, id) }; },
    /** How many have gone in all: for whoever waits for a change on a screen that looks the same. It only ever grows. */
    gone(name) { return recOf(name).gone; },
    move(from, to) { if (from !== to && recs.has(from)) { recs.set(to, recs.get(from)); recs.delete(from); } },
    /** Only these are there. */
    keep(names) { for (const name of recs.keys()) if (!names.has(name)) recs.delete(name); },
  };
}

module.exports = { book, lookAt, lookOf, CLOSED_MS, STILL_MS };
