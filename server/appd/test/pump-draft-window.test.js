'use strict';
// The send pump's birth re-check after the gate (Train L): the gate is read, the session's birth
// time is let go of meanwhile (a listing that no longer saw it), and tmux is asked again. A draft
// a person types into the box at an attached terminal in that wait was seen by no read, and a send
// that waits for a bare caret (a job, a wrap-up phrase) was pasted into it, its Enter submitting
// the two as one. Lifted pumpQueue; the gate, tmux and the pane are stubs. No daemon, no tmux.
// A test is a FINDING (red before the fix) unless its name says guard.

const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
require('./no-owner-contact');
require('./tmux-cleanup');

const ROOT = fs.mkdtempSync(path.join(os.tmpdir(), `pump-draft-window-${process.pid}-`));
const CLAUDE = path.join(ROOT, 'claude');   // a scratch Claude dir, never the real one
fs.mkdirSync(CLAUDE);
Object.assign(process.env, { HUGINN_USAGE_CCUSAGE: '0', HUGINN_APPD_CLAUDE_DIR: CLAUDE });

const { lift } = require('./appd-lift');
const typing = require('../lib/typing');

const unhandled = [];
process.on('unhandledRejection', (e) => { unhandled.push(e); });
after(() => { fs.rmSync(ROOT, { recursive: true, force: true }); });

const GATE = {
  idle: true, lastKind: 'assistant', noTurnYet: false, paneWhy: null, paneSide: false, starting: false,
  composer: true, shell: false, shellMode: false, sessionState: { state: 'idle' }, transcript: null,
};
const T1 = 1700000000;   // tmux's birth time of the session the sends were queued for
const DRAFT = 'please check the backup and then';

/**
 * pumpQueue over one queue of automated sends to `name`, each queued for the session born T1.
 * `box.pane.holds` is what the box holds NOW; a gate read captures it when it starts.
 * `ask(n, box, stamp)` answers the pump's n-th sessionExists (0: the first pass's, before its
 * gate); by default tmux shows the session and its birth is stamped. `box.duringGate(box)` runs
 * inside each gate read. Every paste records what the box really held at that moment.
 */
function pump(sends, { ask = null, duringGate = () => { } } = {}) {
  const name = 'p';
  const box = {
    name, tmux: { born: T1 }, pane: { holds: '' }, sessionBorn: new Map(), typed: [], settled: [], logs: [],
    asks: 0, gates: 0, armed: 0, duringGate,
  };
  const stamp = () => { box.sessionBorn.set(name, box.tmux.born); return true; };
  const q = { entries: [], pumping: false, timer: null, blockedBy: null, lastError: null, deliveredAt: 0 };
  box.q = q;
  sends.forEach((s, i) => q.entries.push({
    id: `e${i}`, kind: 'text', at: Date.now(), automated: true, submit: true, born: T1,
    settle: (r) => box.settled.push({ text: s.text, ...r }), ...s,
  }));
  const { fns } = lift(['pumpQueue', 'failSend', 'failQueued'], {
    log: (l) => { box.logs.push(String(l)); }, typing, queueFor: () => q, sendQueues: new Map([[name, q]]),
    sessionBorn: box.sessionBorn,
    sessionExists: async () => {
      const n = box.asks++;
      await new Promise((r) => setImmediate(r));
      return ask ? ask(n, box, stamp) : stamp();
    },
    checkGates: async () => {
      box.gates++;
      const holds = box.pane.holds;   // the capture
      await new Promise((r) => setImmediate(r));
      box.duringGate(box);
      return { ...GATE, composerHolds: holds, composerEmpty: holds === '', lines: [`> ${holds}`] };
    },
    armQueueTimer: () => { box.armed++; }, unmarkedHeld: new Map(), draftHeld: new Set(),
    humanSpokeSince: async () => false, familyProbe: null, queuedRenameOvertaken: async () => null,
    lastPastedText: () => null, liveKeysAgoMs: () => null, LIVE_KEYS_WINDOW_MS: 3000,
    EMPTY_BOX_WAIT_MS: 60000, EMPTY_BOX_GAVE_UP: 'gave up', EMPTY_BOX_RENAME_GAVE_UP: 'gave up',
    deliveryShownUp: () => true, noteOwnPrompt: () => { }, transcriptSize: () => null, noteTypedSend: () => { },
    noteIntoDraft: () => { }, clearIntoDraft: () => { }, unseenDelivery: new Map(),
    sendTextToPane: async (n, text, o) => {
      box.typed.push({ text, into: box.pane.holds, boxHolds: o.boxHolds });
      return { ok: true, submitted: true };
    },
  }, { constants: ['SEND_SESSION_ENDED', 'SEND_SESSION_REPLACED'] });
  box.run = () => fns.pumpQueue(name).then(() => null, (e) => e);
  return box;
}
/** The first gate read lets the session's birth time go, as a listing that no longer saw it does. */
const letGo = (box) => { if (box.gates === 1) box.sessionBorn.delete(box.name); };
/** The person types a draft at the attached terminal while tmux is asked again after the first gate. */
const typesDuringReask = (n, box, stamp) => { if (n === 1) box.pane.holds = DRAFT; return stamp(); };

test('pump: a draft typed at the terminal while tmux is asked again after the gate: a wrap-up phrase that waits for a bare caret is not pasted into it, held for the empty box', async () => {
  const h = pump([{ text: '/soft-end', bareCaret: true }], { duringGate: letGo, ask: typesDuringReask });
  assert.equal(await h.run(), null);
  assert.deepEqual(h.typed, [], 'pasted into the draft typed while tmux was asked again');
  assert.deepEqual(h.settled, [], 'settled although nothing was typed');
  assert.deepEqual(h.q.entries.map((e) => e.text), ['/soft-end']);
  assert.equal(h.q.blockedBy, 'draft', 'not held for the box');
  assert.ok(h.armed >= 1, 'not armed to look again');
});

test('pump: a draft typed at the terminal while tmux is asked again after the gate: a pane job (the ladder\'s /model walk) does not run into it, held for the empty box', async () => {
  const ran = [];
  const h = pump([{
    text: 'model', kind: 'job', prompt: '/model', run: async () => { ran.push({ into: h.pane.holds }); return { ok: true }; },
  }], { duringGate: letGo, ask: typesDuringReask });
  assert.equal(await h.run(), null);
  assert.deepEqual(ran, [], 'the job typed into the draft typed while tmux was asked again');
  assert.deepEqual(h.settled, []);
  assert.equal(h.q.entries.length, 1);
  assert.equal(h.q.blockedBy, 'draft');
});

test('pump: the birth let go of during every gate read and a draft typed in the first wait: nothing typed, one more round and then held for the next pass, which types it once the box is empty', async () => {
  const h = pump([{ text: '/soft-end', bareCaret: true }], {
    duringGate: (box) => { box.sessionBorn.delete(box.name); }, ask: typesDuringReask,
  });
  assert.equal(await h.run(), null);
  assert.deepEqual(h.typed, [], 'typed on a gate read before an await');
  assert.deepEqual(h.settled, [], 'a held send was settled');
  assert.equal(h.gates, 2, 'not one more round and then a hold');
  assert.deepEqual(h.q.entries.map((e) => e.text), ['/soft-end']);
  assert.ok(h.armed >= 1, 'not armed to look again');
  assert.equal(h.logs.filter((l) => /birth time was let go of while the gate was read, twice/.test(l)).length, 1);
  // The next pass: the person sent or cleared their draft, and the listing keeps the birth.
  h.pane.holds = '';
  h.duringGate = () => { };
  assert.equal(await h.run(), null);
  assert.deepEqual(h.typed, [{ text: '/soft-end', into: '', boxHolds: '' }]);
  assert.deepEqual(h.settled.map((s) => s.delivered), [true]);
  assert.equal(h.q.entries.length, 0);
});

test('pump (guard): tmux asked again after the gate and nobody typing: typed once into the empty box, delivered', async () => {
  const h = pump([{ text: '/soft-end', bareCaret: true }, { text: 'next' }], { duringGate: letGo });
  assert.equal(await h.run(), null);
  assert.deepEqual(h.typed, [{ text: '/soft-end', into: '', boxHolds: '' }, { text: 'next', into: '', boxHolds: '' }]);
  assert.deepEqual(h.settled.map((s) => [s.text, s.delivered]), [['/soft-end', true], ['next', true]]);
  assert.equal(h.q.entries.length, 0);
});

test('guard: no unhandled rejection anywhere in this file', () => {
  assert.deepEqual(unhandled, []);
});
