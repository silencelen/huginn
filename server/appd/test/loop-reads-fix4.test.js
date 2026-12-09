'use strict';
// Hostile tests for the fix of the second check's findings on the transcript reads (P10b):
//   - the send pump after the gate: a send that has a birth time is typed only into the session
//     born then; a birth time let go of while the gate was read is asked of tmux once more;
//   - QueueTracker.pollAsync: a stat below a moved same-run scannedTo judged by a size asked for
//     after the move (a shrink starts again from the file; an older stat answers from the name),
//     and at most ASYNC_TRIES moves before it answers from the name as it stands;
//   - the synchronous poll() opens a transcript non-blocking and refuses one that is not a
//     regular file, as the reads off the loop do.
// A test is a FINDING (red before the fix) unless its name says guard.

const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { execFileSync } = require('node:child_process');
require('./no-owner-contact');
require('./tmux-cleanup');

const ROOT = fs.mkdtempSync(path.join(os.tmpdir(), `loop-reads-fix4-${process.pid}-`));
const CLAUDE = path.join(ROOT, 'claude');   // a scratch Claude dir, never the real one
fs.mkdirSync(CLAUDE);
Object.assign(process.env, { HUGINN_USAGE_CCUSAGE: '0', HUGINN_APPD_CLAUDE_DIR: CLAUDE });

const { lift } = require('./appd-lift');
const ccqueue = require('../lib/ccqueue');
const typing = require('../lib/typing');

const unhandled = [];
process.on('unhandledRejection', (e) => { unhandled.push(e); });
after(() => { fs.rmSync(ROOT, { recursive: true, force: true }); });

let files = 0;
const scratch = (text) => { const f = path.join(ROOT, `t${++files}.jsonl`); fs.writeFileSync(f, text); return f; };
const sid = (i) => `11111111-2222-4333-8444-${String(i).padStart(12, '0')}`;
let clock = Date.UTC(2026, 10, 3, 1, 0, 0);
const now = () => clock;
const op = (operation, content, s = sid(0)) => {
  clock += 1000;
  return `${JSON.stringify({ type: 'queue-operation', operation, timestamp: new Date(clock).toISOString(), sessionId: s, content })}\n`;
};
const texts = (w) => (w && w.items ? w.items.map((i) => i.text) : null);
const running = (file, s = sid(0)) => ({ transcript: file, sessionId: s, state: 'running', stateSinceMs: clock });
const syncFs = { statSync: fs.statSync, fstatSync: fs.fstatSync, openSync: fs.openSync, readSync: fs.readSync, closeSync: fs.closeSync };
const ASYNC_TRIES = 3;   // lib/ccqueue.js: the moves pollAsync takes before it answers from the name as it stands

// ---------------------------------------------------------------- 1. the pump after the gate
const GATE = {
  idle: true, lastKind: 'assistant', noTurnYet: false, paneWhy: null, paneSide: false, starting: false, composerEmpty: true,
  composerHolds: '', composer: true, shell: false, shellMode: false, sessionState: { state: 'idle' }, transcript: null, lines: ['> '],
};
const T1 = 1700000000;   // tmux's birth time of the session a send was queued for
const T2 = 1700000999;   // a new session made under the same name

/**
 * pumpQueue over one queue of a person's sends to `name`; tmux holds a session born `box.tmux.born`.
 * `ask(n, box, stamp)` answers the pump's n-th sessionExists (0: the first pass's, before its gate);
 * by default tmux says the session is there and its birth is stamped as rememberBorn does.
 * `duringGate(box)` runs inside each gate read.
 */
function pump(sends, { ask = null, duringGate = () => { } } = {}) {
  const name = 'p';
  const box = { name, tmux: { born: T1 }, sessionBorn: new Map(), typed: [], settled: [], asks: 0, gates: 0, armed: 0 };
  const stamp = () => { box.sessionBorn.set(name, box.tmux.born); return true; };
  const q = { entries: [], pumping: false, timer: null, blockedBy: null, lastError: null, deliveredAt: 0 };
  box.q = q;
  sends.forEach((s, i) => q.entries.push({
    id: `e${i}`, kind: 'text', at: Date.now(), automated: false, submit: true, settle: (r) => box.settled.push({ text: s.text, ...r }), ...s,
  }));
  const { fns } = lift(['pumpQueue', 'failSend', 'failQueued'], {
    log: () => { }, typing, queueFor: () => q, sendQueues: new Map([[name, q]]), sessionBorn: box.sessionBorn,
    sessionExists: async () => {
      const n = box.asks++;
      await new Promise((r) => setImmediate(r));
      return ask ? ask(n, box, stamp) : stamp();
    },
    checkGates: async () => {
      box.gates++;
      await new Promise((r) => setImmediate(r));
      duringGate(box);
      return { ...GATE };
    },
    armQueueTimer: () => { box.armed++; }, unmarkedHeld: new Map(), draftHeld: new Set(), humanSpokeSince: () => false, familyProbe: null,
    queuedRenameOvertaken: () => null, lastPastedText: () => null, liveKeysAgoMs: () => null, LIVE_KEYS_WINDOW_MS: 3000,
    EMPTY_BOX_WAIT_MS: 60000, EMPTY_BOX_GAVE_UP: 'gave up', EMPTY_BOX_RENAME_GAVE_UP: 'gave up', deliveryShownUp: () => true,
    noteOwnPrompt: () => { }, transcriptSize: () => null, noteTypedSend: () => { }, noteIntoDraft: () => { }, clearIntoDraft: () => { },
    unseenDelivery: new Map(),
    sendTextToPane: async (n, text) => { box.typed.push({ text, born: box.tmux.born }); return { ok: true, submitted: true }; },
  }, { constants: ['SEND_SESSION_ENDED', 'SEND_SESSION_REPLACED'] });
  box.run = () => fns.pumpQueue(name).then(() => null, (e) => e);
  return box;
}
/** The first gate read lets the session's birth time go, as a listing that no longer saw it does. */
const letGo = (box) => { if (box.gates === 1) box.sessionBorn.delete(box.name); };
const outcome = (s) => [s.text, s.delivered, s.result ? s.result.code : null, s.result ? s.result.message : null];

test('pump: the birth time let go of while the gate was read and tmux, asked again, says the session is gone: nothing typed, the head fails as a replaced session does, the rest as ended', async () => {
  const h = pump([{ text: 'first', born: T1 }, { text: 'second', born: T1 }], {
    duringGate: letGo,
    ask: (n, box, stamp) => { if (n === 0) return stamp(); box.sessionBorn.delete(box.name); return false; },
  });
  assert.equal(await h.run(), null);
  assert.deepEqual(h.typed, [], 'typed into a session tmux no longer has');
  assert.deepEqual(h.settled.map((s) => [s.text, s.delivered, s.result && s.result.code]), [['first', false, 410], ['second', false, 410]]);
  assert.match(h.settled[0].result.message, /replaced/);
  assert.match(h.settled[1].result.message, /ended/);
  assert.equal(h.q.entries.length, 0, 'a refused send was left queued');
  assert.equal(h.gates, 1, 'the second send reached a gate');
});

test('pump: the birth time let go of while the gate was read and tmux does not answer when asked again: nothing typed, nothing failed, the send stays queued for the next look', async () => {
  const h = pump([{ text: 'held', born: T1 }], {
    duringGate: letGo,
    ask: (n, box, stamp) => (n === 0 ? stamp() : null),
  });
  assert.equal(await h.run(), null);
  assert.deepEqual(h.typed, [], 'typed with the session unknown');
  assert.deepEqual(h.settled.map(outcome), [], 'a send failed although nothing is known about the session');
  assert.deepEqual(h.q.entries.map((e) => e.text), ['held']);
  assert.equal(h.armed, 1, 'the queue was not armed to look again');
});

test('pump (guard): the birth time let go of while the gate was read and tmux, asked again, shows the same session: typed once, delivered', async () => {
  const h = pump([{ text: 'one', born: T1 }], { duringGate: letGo });
  assert.equal(await h.run(), null);
  assert.deepEqual(h.typed, [{ text: 'one', born: T1 }]);
  assert.deepEqual(h.settled.map((s) => s.delivered), [true]);
  assert.equal(h.q.entries.length, 0);
});

test('pump: the head taken out while tmux is asked again after the gate is never typed; the send behind it is typed once into its session', async () => {
  const h = pump([{ text: 'taken out', born: T1 }, { text: 'next', born: T1 }], {
    duringGate: letGo,
    ask: (n, box, stamp) => { if (n === 1) box.q.entries.shift(); return stamp(); },
  });
  assert.equal(await h.run(), null);
  assert.deepEqual(h.typed, [{ text: 'next', born: T1 }]);
  assert.deepEqual(h.settled.map((s) => [s.text, s.delivered]), [['next', true]]);
});

test('pump: replaced while the gate was read, the new session not listed: tmux asked again shows the new birth, the send fails 410 as replaced', async () => {
  const h = pump([{ text: 'old', born: T1 }], {
    duringGate: (box) => { if (box.gates === 1) { box.sessionBorn.delete(box.name); box.tmux.born = T2; } },
  });
  assert.equal(await h.run(), null);
  assert.deepEqual(h.typed, []);
  assert.deepEqual(h.settled.map((s) => [s.text, s.delivered, s.result && s.result.code]), [['old', false, 410]]);
  assert.match(h.q.lastError, /replaced/);
  assert.equal(h.asks, 3, 'tmux asked before the gate, after it, and by the queue reaper');
});

// ---------------------------------------------------------------- 2. pollAsync
/** The real fs with pollAsync's promises.open held while `hold` is set (the real open runs at release). */
function heldOpen() {
  const g = { hold: false, held: [], opens: 0 };
  g.impl = {
    ...syncFs,
    promises: {
      stat: (...a) => fs.promises.stat(...a),
      open: (...a) => { g.opens++; return g.hold ? new Promise((res) => g.held.push(() => res(fs.promises.open(...a)))) : fs.promises.open(...a); },
    },
  };
  g.release = () => { g.hold = false; for (const r of g.held.splice(0)) r(); };
  return g;
}
async function untilHeld(g) {
  for (let i = 0; i < 2000 && !g.held.length; i++) await new Promise((r) => setImmediate(r));
  assert.ok(g.held.length, 'pollAsync never reached its open');
}

test('ccqueue: the transcript rewritten shorter while pollAsync waits at its open, after a sync look read on: the answer is the queue poll() gives over the rewritten file', async () => {
  const g = heldOpen();
  const t = new ccqueue.QueueTracker({ fs: g.impl, now });
  const file = scratch(op('enqueue', 'one'));
  const st = running(file);
  assert.deepEqual(texts(t.poll('s', st)), ['one']);
  fs.appendFileSync(file, op('enqueue', 'two'));
  g.hold = true;
  const p = t.pollAsync('s', st);
  await untilHeld(g);
  fs.appendFileSync(file, op('enqueue', 'three'));
  assert.deepEqual(texts(t.poll('s', st)), ['one', 'two', 'three'], "the queue editor's sync look reads on");
  fs.writeFileSync(file, op('enqueue', 'fresh'));   // rewritten shorter than both reads
  g.release();
  const w = await p;
  assert.deepEqual(texts(w), ['fresh'], 'answered from bytes the file no longer holds');
  assert.deepEqual(texts(t.poll('s', st)), ['fresh'], 'the next sync look');
});

test('ccqueue: a look whose name another look moves during each of its reads answers after ASYNC_TRIES moves, having read at most that often', async () => {
  const mine = scratch(op('enqueue', 'mine'));
  const other = scratch(op('enqueue', 'theirs', sid(1)));
  let opens = 0;
  let t;
  t = new ccqueue.QueueTracker({
    now,
    fs: {
      ...syncFs,
      promises: {
        stat: (...a) => fs.promises.stat(...a),
        open: async (...a) => { opens++; t.forget('s'); t.poll('s', running(other, sid(1))); return fs.promises.open(...a); },
      },
    },
  });
  assert.deepEqual(texts(t.poll('s', running(mine))), ['mine']);
  fs.appendFileSync(mine, op('enqueue', 'more'));
  const w = await t.pollAsync('s', running(mine));
  assert.equal(w, null, 'another run holds the name: no queue for this one');
  assert.ok(opens <= ASYNC_TRIES, `${opens} reads before it answered (ASYNC_TRIES is ${ASYNC_TRIES})`);
  assert.deepEqual(texts(t.poll('s', running(other, sid(1)))), ['theirs'], 'the name is left as the other look left it');
});

// ---------------------------------------------------------------- 3. the synchronous poll()
test('ccqueue: the synchronous poll() opens the transcript non-blocking, so a FIFO put at its path is never waited on, and reads nothing from it', () => {
  const file = scratch(op('enqueue', 'kept'));
  const opens = [];
  const reads = [];
  const fifoFds = new Set();
  const fsX = {
    ...syncFs,
    openSync: (p, flags, ...a) => {
      let fifo = false;
      try { fifo = fs.statSync(p).isFIFO(); } catch { /* gone */ }
      const nonblocking = typeof flags === 'number' && (flags & fs.constants.O_NONBLOCK) !== 0;
      opens.push({ fifo, nonblocking });
      // A blocking open of a FIFO with no writer would hold the loop for good: refused here instead.
      if (fifo && !nonblocking) throw Object.assign(new Error('a blocking open of a FIFO waits for a writer'), { code: 'EWOULDWAIT' });
      const fd = fs.openSync(p, flags, ...a);
      if (fifo) fifoFds.add(fd);
      return fd;
    },
    readSync: (fd, ...a) => { if (fifoFds.has(fd)) reads.push(fd); return fs.readSync(fd, ...a); },
  };
  const t = new ccqueue.QueueTracker({ fs: fsX, now });
  assert.deepEqual(texts(t.poll('s', running(file))), ['kept']);
  fs.rmSync(file);
  execFileSync('mkfifo', [file]);
  const w = t.poll('s', running(file));
  assert.deepEqual(texts(w), [], 'poll() over a FIFO');
  assert.deepEqual(opens.filter((o) => !o.nonblocking), [], 'the transcript opened blocking');
  assert.ok(opens.some((o) => o.fifo), 'precondition: the FIFO was opened');
  assert.deepEqual(reads, [], 'a FIFO read');
});

test('ccqueue: a directory at the transcript path: poll() answers as pollAsync does instead of throwing from its read', async () => {
  const dir = path.join(ROOT, 'dir.jsonl');
  fs.mkdirSync(dir);
  for (let i = 0; i < 8; i++) fs.writeFileSync(path.join(dir, `entry-${i}`), 'x');
  assert.ok(fs.statSync(dir).size > 0, 'precondition: the directory has a size, so poll() reads it');
  const st = running(dir);
  const want = await new ccqueue.QueueTracker({ now }).pollAsync('s', st);
  let got;
  try { got = new ccqueue.QueueTracker({ now }).poll('s', st); } catch (e) { got = { threw: e.code || String(e) }; }
  assert.deepEqual(got, want);
});

test('guard: no unhandled rejection anywhere in this file', () => {
  assert.deepEqual(unhandled.map((e) => String(e && e.stack ? e.stack : e)), []);
});
