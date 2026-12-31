'use strict';
// Does a question still stand in a session where no request tells of it?
//
// In auto mode Claude Code calls no PermissionRequest hook for what it asks, and a request that has waited its hour is gone while its dialog
// stands on. What is left is its Notification hook, which says that somebody is needed once a question has stood for six seconds without
// a key: for every question, a helper's too (2.1.355, measured, and its docs say so). But the word this leaves in the session's file is
// written over by the next event of any helper, and stands for as long as an approved command runs. So the hook keeps it in a note as well
// (`.needs/<session>`, server/bin/huginn-claude-title), and that counts until the SCREEN shows that the question is over.
//
// ⚠ THE SCREEN ENDS A NEED AND NEVER BEGINS ONE. A dialog may be drawn in a file that somebody reads, and who sits before a real one needs no
// notice: Claude Code knows both, and says nothing. And it ends one only by what nothing but an end looks like: the message box, whole; the
// transcript view that says that Claude works; another question. A dialog with Tab pressed in it, a window too small for one, a program over
// it say nothing at all, and what was goes on.
//
// Several may wait, and follow each other without the message box between them. Claude Code says each of them six seconds after it was asked,
// also while it still waits behind another one, once more when it has come to the front, and again after the transcript view. And not each can
// be read whole: of one that is taller than its window only the end is there. So another note is another question's, but where the same one
// can be seen standing there, or that view was.
//
// ⚠ ONLY FOR WHAT SOMEBODY IS TOLD (readSessionState with `said`). The send gate goes by the hooks and the screen as it did.

const crypto = require('crypto');
const fs = require('fs');
const path = require('path');
const { detectPrompt } = require('./pane');
const permhook = require('./permhook');
const { anotherAsked } = require('./questions');
const typing = require('./typing');
const { CLOSED_MS } = require('./alike');

/** The hook's notes, `{v, sessionId, ts, type, pane?, bg?}`, and until when (`ts`) what they said is over: that has to outlast this daemon. */
const DIRNAME = '.needs';
const OVER_DIRNAME = '.needs-over';
/** What stands in place of the message box: with the box there it is over. Of anything else it says so only if it was away meanwhile. */
const IN_ITS_PLACE = new Set(['permission_prompt', 'elicitation_dialog', 'elicitation_url_dialog']);
/** These come six seconds after the question at the earliest: one that was written while the last question went (`SLACK_MS`) is of that. */
const LATE = new Set(['permission_prompt', 'agent_needs_input', null]);
const SLACK_MS = 1_500;
/** So long the first note of a question waits for a look at the screen, which may say that it came too late. */
const UNSEEN_MS = 1_500;
/** One that is so much younger than the last look at a question is of the next. */
const NEXT_NOTE_MS = 5_000;
/** The question behind one that is over is told of after so long, should no note come: nobody presses keys in a dialog for that time. */
const NEXT_MS = 30_000;
/** The second note of a question comes twelve seconds after the transcript view, and a look saw that view four seconds before its end at the soonest. */
const BACK_MS = 20_000;
/** A screen that could not be read is tried again after so long, then after twice that, and so on: a session that is gone leaves its file for days. */
const BLIND_MS = 4_000;
const BLIND_MAX_MS = 60_000;

const OVER = { over: true };
/** A question waits behind the transcript view. Which one, that does not say. */
const BEHIND = { behind: true };

/** What can be seen of a dialog that is not there as a whole, but for its caret and its keys. */
const partOf = (lines) => crypto.createHash('sha256')
  .update(permhook.dialogRegion(lines).split('\n').filter((l) => !/\bto cancel\b/i.test(l)).join('').replace(/[\s❯]+/g, '')).digest('hex').slice(0, 16);

/**
 * What these rows say of a question: OVER, there is none; BEHIND; `{shown, place, counted}`, which one stands there (lib/pane.js), or `{part}` of
 * one that is not there as a whole; null, nothing.
 */
function readScreen(lines) {
  const rows = lines.map((l) => String(l).trim()).filter(Boolean);
  const last = rows.at(-1) || '';
  // The transcript view (ctrl+o) says itself what waits behind it. All else in it is text, and may well be a dialog or a box.
  if (/^dialog waiting\b/.test(last)) return BEHIND;
  const view = /^(?:([^·]+) · )?Show(?:ing\b|\w*…)/.exec(last);
  if (view) return view[1] === 'working' ? OVER : null;
  let prompt = null;
  try { prompt = detectPrompt(lines, { shown: true }); } catch { /* unreadable */ }
  if (prompt) {
    const { shown = null, line: { place = null, counted = false } = {} } = prompt;
    return permhook.wantsLeave(prompt) ? { shown, place, counted, part: shown ? null : partOf(lines) } : null;
  }
  // With Tab pressed it is not known for a dialog, and the command that it asks about may have a box drawn in it.
  return typing.boxDrawn(lines) && !rows.slice(-6).some((l) => /\b(?:esc|again) to cancel\b/i.test(l)) ? OVER : null;
}

const since = (ms) => ({ stateSince: Math.floor(ms / 1000), stateSinceMs: ms });
/** They look like one question. */
const same = (a, b) => !!(a && b) && !anotherAsked(a, b) && (a.shown && b.shown ? true : !!a.part && a.part === b.part);
/** Nothing is known of a need. */
const NONE = { since: null, noted: 0, stood: false, first: null, about: null, behind: 0, other: null };

/**
 * What is known of each session.
 * @param waits (name, sessionId) -> does a request, or a question of the hook's own notes, wait there? Those say it themselves.
 */
function book(stateDir, { waits, now = () => Date.now() }) {
  /**
   * name -> what is known of a session. `used`: until when all is over. `word`: the last one that was not `attention`, since `wordAt`. `own`:
   * when the word alone, or this file, said that somebody is needed. `looked`: the last look, and `told`, what was said after it. `blind`: its
   * screen could not be read, `{until, wait}`.
   *
   * Of the need that stands (NONE): `since`, what is said of it. `noted`: the last note that is of it. `stood`: a look has found it there.
   * `first`: what stood there at the first look. `about`: all that was read since, `last` then: where not all could be, it may be the next one
   * already. `behind`: the last look that saw the transcript view before it. `other`: another question, which the last look has seen in its
   * place, first `at` then.
   *
   * `next`: the question behind one that is over, of which nothing was said, first seen `at` then. `doubt`: when an answer from the apps ended the need,
   * until a look agrees. `spared`: such an answer that was to another question. `went`: the last one that went to the very dialog on the screen.
   */
  const recs = new Map();
  const run = crypto.randomBytes(4).toString('hex');

  const read = (dir, name) => {
    try {
      const o = JSON.parse(fs.readFileSync(path.join(stateDir, dir, name), 'utf8'));
      return o && o.v === 1 && Number.isFinite(o.ts) ? o : null;
    } catch { return null; }
  };
  /** The last note of this conversation. */
  const noteOf = (name, sessionId) => { const o = read(DIRNAME, name); return o && o.sessionId === sessionId ? o : null; };
  function recOf(name, sessionId) {
    let r = recs.get(name);
    if (!r || r.sessionId !== sessionId) {
      const o = read(OVER_DIRNAME, name);
      r = { sessionId, used: o && o.sessionId === sessionId ? o.ts : 0, word: null, wordAt: 0, own: 0, looked: 0, told: null, blind: null, next: null, doubt: 0, spared: 0, went: 0, need: null, ...NONE };
      recs.set(name, r);
    }
    return r;
  }
  /** All that was said until `ts` is over. */
  function use(name, r, ts) {
    Object.assign(r, { used: ts, doubt: 0, ...NONE });
    const dir = path.join(stateDir, OVER_DIRNAME);
    const tmp = path.join(dir, `${name}.${process.pid}.tmp`);
    try {
      fs.mkdirSync(dir, { recursive: true, mode: 0o700 });
      fs.writeFileSync(tmp, JSON.stringify({ v: 1, sessionId: r.sessionId, ts }), { mode: 0o600 });
      fs.renameSync(tmp, path.join(dir, name));
    } catch { /* this daemon knows it all the same */ }
  }

  /** What says that somebody is needed, and is not over: `{at, type, bg?}`, or null. */
  function needOf(name, r, st) {
    r.doubt = 0;
    const note = noteOf(name, st.sessionId);
    if (note && note.bg) return note;
    // The word without a note (`noted`): of an older hook.
    if (st.state === 'attention' && !st.noted && st.stateSinceMs > Math.max(r.own, note ? note.ts + 1_000 : 0) && !waits(name, st.sessionId)) r.own = st.stateSinceMs;
    const n = note && note.ts >= r.own ? { at: note.ts, type: note.type || 'unknown' } : r.own ? { at: r.own, type: null } : null;
    const slack = n && LATE.has(n.type) ? SLACK_MS : 0;
    if (!n || n.at <= r.used + slack) return null;
    // Of what may not be on this screen at all the word decides, as ever, but where a look has found it.
    if (!IN_ITS_PLACE.has(n.type) && st.state !== 'attention' && !r.stood && !(n.type && r.looked < n.at)) return null;
    const over = permhook.note(stateDir, name, 'over');
    if (over && over.sessionId === st.sessionId && n.at <= over.at + slack && over.at !== r.spared) r.doubt = over.at;
    if (n.at <= r.went + slack) r.doubt = Math.max(r.doubt, r.went);
    return r.doubt ? null : n;
  }

  const heard = (r, st) => { if (st.state !== 'attention') Object.assign(r, { word: st.state, wordAt: st.stateSinceMs }); };

  /**
   * `st`, the word of the hooks, put right for whoever is told of the session. `need`, where no request says it: which need it is, `{run, at}` (another
   * one is news, though the word is the same; only this daemon knows them), and `seen`, what the last look has read of it.
   */
  function say(name, st) {
    if (!st || !st.state || !st.sessionId) return st;
    const r = recOf(name, st.sessionId);
    const said = st.state === 'attention';
    heard(r, st);
    r.need = null;
    if (said && waits(name, st.sessionId)) { r.since = r.since || st.stateSinceMs; return st; }
    const n = needOf(name, r, st);
    if (n && n.bg) return st;     // in the background: this is not its screen
    // Once it is said it stays so: a look says whether another note is of another question.
    if (n && (r.since || !IN_ITS_PLACE.has(n.type) || r.looked >= n.at || now() - n.at >= UNSEEN_MS)) {
      r.since = r.since || n.at;
      r.need = { run, at: r.since, seen: r.about };
      return { ...st, state: 'attention', ...since(r.since), need: r.need };
    }
    r.since = null;
    return said ? { ...st, state: r.word || 'running', ...since(Math.max(r.used, r.wordAt) || st.stateSinceMs) } : st;
  }

  /** Has its screen something to say, and is it to be asked (`at`)? */
  function watched(name, st, at = now()) {
    if (!st || !st.state || !st.sessionId) return false;
    const r = recOf(name, st.sessionId);
    const n = needOf(name, r, st);
    return (n ? !n.bg : !!(r.next || r.doubt)) && !(r.blind && at < r.blind.until);
  }

  /** Two notes so close to each other: the later one is of a question behind the one that stands there, and has another when that has its turn. */
  const close = (r, n) => n.at - r.noted < NEXT_NOTE_MS;
  /** Does the question that stood there before still stand there, though `n` is another note? `asked`: what can be read there now. */
  function again(r, n, asked) {
    const quiet = r.wordAt <= Math.max(r.noted, r.behind);     // no event has come since that may be of its end
    const viewed = n.at - r.behind <= BACK_MS;
    if (close(r, n)) return true;
    // Of two that were both read, the one that is there now is another.
    if (!same(r.first, asked)) return viewed && quiet && !(r.first && asked);
    // The very same words may be asked twice, but not in one place of a line that is counted.
    return quiet || (!!asked.shown && (viewed || asked.counted));
  }

  /** A look at its screen that began at `at`. True when there is something else to say of the session than after the last one. */
  function look(name, st, lines, at) {
    const r = recOf(name, st.sessionId);
    const { other } = r;
    Object.assign(r, { blind: null, other: null });
    heard(r, st);
    let n = needOf(name, r, st);
    if (n && n.bg) return false;
    if (n && n.at > at) n = null;     // it came meanwhile: the next look is for that
    const on = readScreen(lines);
    const asked = on && on !== OVER && on !== BEHIND ? on : null;
    if (r.doubt && at >= r.doubt + CLOSED_MS) {
      // Two waited, and the answer was to the other one; but what was typed into this dialog was to one that looked like it. Of one that nobody could
      // read before the answer either, or that waits behind the transcript view, this much is known: something stands there still.
      const stands = asked ? same(r.first, asked) : on === BEHIND || (!on && r.stood && !r.first);
      if (stands && r.doubt !== r.went) { r.spared = r.doubt; n = needOf(name, r, st); r.noted = at; } else if (asked) { use(name, r, r.doubt); r.next = { ...asked, at }; }
    }
    if (on === OVER) {
      r.next = null;
      if (r.doubt || (n && (IN_ITS_PLACE.has(n.type) || r.stood))) use(name, r, at);
    } else if (n) {
      // By the word alone nothing is known of what it is about: only a question that was read there can be over.
      if (asked || n.type) r.stood = true;
      const had = r.about;
      const fresh = r.noted > 0 && n.at > r.noted;
      // Auto mode has a screen on which it says that it cannot check. The question behind that has a note of its own.
      const differs = !!asked && (had ? anotherAsked(had, asked) : !fresh && n.type === 'agent_needs_input');
      const seen = asked && { ...asked, last: at };
      if (fresh && (differs ? n.at >= had.last + NEXT_NOTE_MS : !again(r, n, asked))) {
        Object.assign(r, NONE, { noted: n.at, stood: true, first: asked, about: seen, next: null });     // another need, and this note is of it
      } else if (differs && had && (!other || anotherAsked(other, asked))) {
        r.other = { ...asked, at };     // a window that is being drawn in another size may show half of the same one: the next look decides
      } else if (differs) {
        const next = { ...asked, at: other ? other.at : at };
        use(name, r, n.at);
        r.next = next;
      } else {
        if (!r.noted) r.first = asked;
        if (asked) r.about = { shown: asked.shown || (had && had.shown) || null, place: asked.place || (had && had.place) || null, last: at };
        Object.assign(r, { noted: r.noted && close(r, n) ? r.noted : n.at, next: null });
      }
      if (on === BEHIND) r.behind = at;
    } else if (asked && r.next) {
      if (anotherAsked(r.next, asked)) r.next = { ...asked, at };
      else if (at - r.next.at >= NEXT_MS) Object.assign(r, NONE, { own: at, noted: at, stood: true, first: asked, about: { ...asked, last: at }, next: null });
    }
    r.looked = at;
    const was = r.told;
    const s = say(name, st);
    r.told = `${s.state} ${s.stateSinceMs}`;
    return r.told !== was;
  }

  return {
    say, watched, look,
    /** Its last look has seen what another one has to confirm. */
    unsure(name) { const r = recs.get(name); return !!(r && r.other); },
    /** Its screen could not be read at `at`. */
    blind(name, at) {
      const r = recs.get(name);
      if (r) { const wait = r.blind ? Math.min(2 * r.blind.wait, BLIND_MAX_MS) : BLIND_MS; r.blind = { until: at + wait, wait }; }
    },
    /** An answer was typed into the dialog on its screen. */
    answered(name) { const r = recs.get(name); if (r) r.went = now(); },
    /** Something has happened there: it is no session that is gone. */
    awake(name) { const r = recs.get(name); if (r) r.blind = null; },
    /** The pane that its Claude Code runs in: somebody may look at another one of that session. */
    paneOf(name) {
      const r = recs.get(name);
      const { pane } = (r && noteOf(name, r.sessionId)) || {};
      return /^%\d+$/.test(pane || '') ? pane : null;
    },
    move(from, to) { if (from !== to && recs.has(from)) { recs.set(to, recs.get(from)); recs.delete(from); } },
    /** Only these are there. */
    keep(names) { for (const name of recs.keys()) if (!names.has(name)) recs.delete(name); },
  };
}

module.exports = { DIRNAME, OVER_DIRNAME, readScreen, book };
