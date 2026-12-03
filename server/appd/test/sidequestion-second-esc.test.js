'use strict';
// Dismiss never sends a second Esc to a pane that has not changed since the first.
//
// dismissSide's guard against a second Esc used to be a 5 s memo. When the first Esc
// has not been READ yet — Claude Code's event loop stalled (swap, a long GC, a
// host under IO pressure), so the pane is byte-for-byte what it was before the
// Esc — the overlay is still drawn, the card says "Esc went; the screen still
// shows it." with Dismiss enabled again, and a press after 5 s sends a SECOND
// Esc. When Claude Code catches up, the first Esc closes the overlay and the
// second lands on the main view: it interrupts the running turn under the
// overlay (full-running-100x40 is exactly that screen) or empties a draft —
// the harm the whole route exists to prevent. A pane that has not changed at
// all since our Esc is no evidence the Esc was lost; it must not get another.

const { test } = require('node:test');
const assert = require('node:assert');
const { sideQuestion, dismissSide, forgetIfGone } = require('../lib/sidequestion');
const { screen } = require('./btw-screens');

function fakeIo(frames) {
  const calls = [];
  let t = 0;
  let memo = null;
  let i = 0;
  return {
    calls,
    advance(ms) { t += ms; },
    memos: { get: () => memo, set: (v) => { memo = v; }, clear: () => { memo = null; } },
    io: {
      now: () => t,
      capture: async () => { calls.push('capture'); const f = frames[Math.min(i, frames.length - 1)]; i++; return f; },
      escape: async () => { calls.push('escape'); return true; },
      sleep: async (ms) => { calls.push('sleep'); t += ms; },
      recent: { get: () => memo, set: (v) => { memo = v; }, clear: () => { memo = null; } },
    },
  };
}

const RUNNING = screen('full-running-100x40'); // a turn running under the overlay
const ID = sideQuestion(RUNNING).id;

test('G3: a TUI that has not read the first Esc (pane unchanged) gets no second Esc from a later Dismiss', async () => {
  const f = fakeIo([RUNNING]); // Claude Code stalled: every read is the same bytes
  const first = await dismissSide(f.io, ID);
  assert.deepStrictEqual(first.body, { ok: true, sent: true, closed: false });
  // The card now reads "Esc went; the screen still shows it." and Dismiss is
  // enabled again; the person presses it once more after the memo ran out.
  f.advance(10 * 60_000); // however late: no time ends the guard
  const second = await dismissSide(f.io, ID);
  const escapes = f.calls.filter((c) => c === 'escape').length;
  assert.strictEqual(escapes, 1,
    `a second Esc went to a pane that has not repainted since the first (second answer ${JSON.stringify(second)})`);
});

test('G3: one unreadable /screen frame wipes the double-Esc memo, and the next Dismiss sends a second Esc at once', async () => {
  const f = fakeIo([RUNNING]);
  const first = await dismissSide(f.io, ID);
  assert.strictEqual(first.body.sent, true);
  // A /screen poll lands mid-repaint (the footer row not drawn yet): captureScreen
  // calls forgetIfGone with side=null and the memo of the Esc is gone.
  const memos = new Map([['s', f.memos.get()]]);
  const torn = RUNNING.map((l, i) => (i === RUNNING.length - 1 ? '' : l));
  assert.strictEqual(sideQuestion(torn), null, 'the torn frame reads as no overlay');
  forgetIfGone(memos, 's', torn);
  if (!memos.has('s')) f.memos.clear();
  f.advance(1_000); // well inside the 5 s the memo promises
  await dismissSide(f.io, ID);
  assert.strictEqual(f.calls.filter((c) => c === 'escape').length, 1, 'a second Esc 1 s after the first');
});
