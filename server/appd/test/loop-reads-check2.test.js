'use strict';
// Second hostile check of the fix commit for the transcript reads made off the loop (P10b):
//   - QueueTracker.pollAsync with no synchronous fallback: a transcript rewritten shorter under a
//     look whose name another look moved meanwhile, and three looks of one name at once while the
//     transcript grows;
//   - the pump's check, after the gate, that the session was not replaced while the gate was read;
//   - checkGates judging the run again only when the run moved, not when its state word moved;
//   - the /context look's ceiling with a memo of the same file, then of another file.
// A test is a FINDING (red on 95fa28845) unless its name says guard.

const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
require('./no-owner-contact');
require('./tmux-cleanup');

const ROOT = fs.mkdtempSync(path.join(os.tmpdir(), `loop-reads-check2-${process.pid}-`));
const CLAUDE = path.join(ROOT, 'claude');   // a scratch Claude dir, never the real one
fs.mkdirSync(CLAUDE);
Object.assign(process.env, { HUGINN_USAGE_CCUSAGE: '0', HUGINN_APPD_CLAUDE_DIR: CLAUDE });

const { lift } = require('./appd-lift');
const ccqueue = require('../lib/ccqueue');
const contextusage = require('../lib/contextusage');
const typing = require('../lib/typing');

const unhandled = [];
process.on('unhandledRejection', (e) => { unhandled.push(e); });
after(() => { fs.rmSync(ROOT, { recursive: true, force: true }); });

/** 'settled' or 'pending' after `ms`, leaving no timer behind. */
function within(p, ms) {
  let t;
  return Promise.race([p.then(() => 'settled', () => 'settled'), new Promise((r) => { t = setTimeout(() => r('pending'), ms); })])
    .finally(() => clearTimeout(t));
}
let files = 0;
const scratch = (text) => { const f = path.join(ROOT, `t${++files}.jsonl`); fs.writeFileSync(f, text); return f; };
const timeouts = () => process.getActiveResourcesInfo().filter((r) => r === 'Timeout').length;

// ---------------------------------------------------------------- fixtures
const sid = (i) => `11111111-2222-4333-8444-${String(i).padStart(12, '0')}`;
const ts = (i) => new Date(Date.UTC(2026, 10, 2, 1, 0, 0) + i * 1000).toISOString();
const user = (i, text, s = sid(0)) => ({ type: 'user', uuid: `u${i}`, timestamp: ts(i), sessionId: s, message: { role: 'user', content: text } });
const assistant = (i, text, s = sid(0)) => ({
  type: 'assistant', uuid: `a${i}`, timestamp: ts(i), sessionId: s, isSidechain: false, requestId: `r${i}`,
  message: {
    id: `m${i}`, role: 'assistant', model: 'claude-opus-5-5', content: [{ type: 'text', text }], stop_reason: 'end_turn',
    usage: { input_tokens: 10 + i, output_tokens: 5, cache_creation_input_tokens: 100, cache_read_input_tokens: 1000 },
  },
});
const MD = [
  '## Context Usage', '', '**Model:** claude-opus-5-5  ', '**Tokens:** 720.8k / 1m (72%)', '',
  '### Estimated usage by category', '', '| Category | Tokens | Percentage |', '|----------|--------|------------|',
  '| System prompt | 2.9k | 0.3% |', '| System tools | 18.2k | 1.8% |', '| MCP tools (deferred) | 33.1k | 3.3% |',
  '| Memory files | 17.5k | 1.8% |', '| Messages | 672k | 67.2% |', '| Free space | 246.2k | 24.6% |', '| Autocompact buffer | 33k | 3.3% |', '',
].join('\n');
const MD2 = MD.replace('720.8k / 1m (72%)', '400.0k / 1m (40%)').replace('| Messages | 672k | 67.2% |', '| Messages | 351k | 35.1% |');
const table = (i, md) => ({ type: 'user', isMeta: true, timestamp: ts(i), uuid: `t${i}`, message: { role: 'user', content: md } });
const jl = (recs) => recs.map((r) => `${JSON.stringify(r)}\n`).join('');

// ---------------------------------------------------------------- 1. the queue tracker
let clock = Date.UTC(2026, 10, 3, 1, 0, 0);
const now = () => clock;
const op = (operation, content) => {
  clock += 1000;
  return `${JSON.stringify({ type: 'queue-operation', operation, timestamp: new Date(clock).toISOString(), sessionId: sid(0), content })}\n`;
};
const texts = (w) => (w && w.items ? w.items.map((i) => i.text) : null);
const running = (file) => ({ transcript: file, sessionId: sid(0), state: 'running', stateSinceMs: clock });

/**
 * The real fs for a QueueTracker: its synchronous calls are counted while `armed`, and its
 * promises.stat / promises.open are held while `stat` / `open` is set (the real call runs when
 * released, so it sees the file as it is then).
 */
function heldFs() {
  const g = { armed: false, sync: [], held: [], stat: false, open: false };
  const counted = (k) => (...a) => { if (g.armed) g.sync.push(k); return fs[k](...a); };
  const gated = (k) => (...a) => (g[k]
    ? new Promise((res, rej) => g.held.push(() => fs.promises[k](...a).then(res, rej)))
    : fs.promises[k](...a));
  g.impl = {
    statSync: counted('statSync'), openSync: counted('openSync'), readSync: counted('readSync'), closeSync: counted('closeSync'),
    promises: { stat: gated('stat'), open: gated('open') },
  };
  g.release = () => { for (const r of g.held.splice(0)) r(); };
  return g;
}
async function untilHeld(g, n = 1) {
  for (let i = 0; i < 2000 && g.held.length < n; i++) await new Promise((r) => setImmediate(r));
  assert.ok(g.held.length >= n, 'pollAsync never reached the held call');
}

test('ccqueue: the transcript rewritten shorter while pollAsync waits at its stat, after a sync look read further: the answer is the queue poll() gives over the rewritten file', async () => {
  const g = heldFs();
  const t = new ccqueue.QueueTracker({ fs: g.impl, now });
  const file = scratch(op('enqueue', 'one'));
  const st = running(file);
  assert.deepEqual(texts(t.poll('s', st)), ['one']);
  g.stat = true;
  const p = t.pollAsync('s', st);
  await untilHeld(g);
  fs.appendFileSync(file, op('enqueue', 'two'));
  assert.deepEqual(texts(t.poll('s', st)), ['one', 'two'], "the queue editor's sync look reads on");
  fs.writeFileSync(file, op('enqueue', 'fresh'));   // rewritten shorter: the bytes both looks read are gone
  g.stat = false;
  g.release();
  const w = await p;
  const want = new ccqueue.QueueTracker({ now }).poll('s', st);
  assert.deepEqual(texts(want), ['fresh'], 'poll() over the file as pollAsync stat it');
  assert.deepEqual(texts(w), texts(want),
    'pollAsync answered with messages read from bytes its own stat shows are no longer in the file (its stat is below the moved scannedTo)');
});

test('ccqueue (guard): three pollAsync of one name at once while the transcript grows and a sync look reads on: no synchronous call, each answer a queue read between its stat and its answer, none going backwards', async () => {
  const g = heldFs();
  const t = new ccqueue.QueueTracker({ fs: g.impl, now });
  const file = scratch(op('enqueue', 'q1'));
  const st = running(file);
  assert.deepEqual(texts(t.poll('s', st)), ['q1']);
  const all = ['q1'];
  const add = (x) => { fs.appendFileSync(file, op('enqueue', x)); all.push(x); };
  g.open = true;
  const looks = [];
  for (const x of ['q2', 'q3', 'q4']) {
    add(x);
    looks.push({ at: all.length, p: t.pollAsync('s', st) });
    await untilHeld(g, looks.length);
  }
  add('q5');
  const [r1, r2, r3] = g.held.splice(0);
  g.open = false;
  const seen = [];
  const answer = async (i, r) => {
    g.armed = true;
    r();
    const w = await looks[i].p;
    g.armed = false;
    seen.push({ i, k: all.length, w: texts(w) });
  };
  await answer(2, r3);   // the latest stat first
  await answer(0, r1);   // then the earliest, whose name the first moved past its stat
  add('q6');
  assert.deepEqual(texts(t.poll('s', st)), all, "the queue editor's sync look");
  await answer(1, r2);
  assert.deepEqual(g.sync, [], 'a pollAsync made a synchronous call on the loop');
  let last = 0;
  for (const { i, k, w } of seen) {
    assert.ok(Array.isArray(w) && w.length >= looks[i].at && w.length <= k && w.every((x, j) => x === all[j]),
      `look ${i + 1} answered ${JSON.stringify(w)}: not a queue read between its stat (${looks[i].at} items) and its answer (${k})`);
    assert.ok(w.length >= last, `look ${i + 1} answered ${w.length} items after an answer of ${last}: the queue went backwards`);
    last = w.length;
  }
  assert.deepEqual(texts(new ccqueue.QueueTracker({ now }).poll('s', st)), all);
});

// ---------------------------------------------------------------- 2. the pump's check after the gate
const GATE = {
  idle: true, lastKind: 'assistant', noTurnYet: false, paneWhy: null, paneSide: false, starting: false, composerEmpty: true,
  composerHolds: '', composer: true, shell: false, shellMode: false, sessionState: { state: 'idle' }, transcript: null, lines: ['> '],
};
const T1 = 1700000000;   // tmux's birth time of the session a send was queued for (epoch seconds, as rememberBorn keeps it)
const T2 = 1700000999;   // a new session made under the same name

/**
 * pumpQueue over one queue of a person's sends to `name`. tmux holds a session born `tmux.born`;
 * sessionExists stamps it as rememberBorn does (unless `known` is false: a birth tmux never gave);
 * `duringGate` runs inside each gate read (a listing, a route, a new session meanwhile).
 */
function pumpHarness(sends, { known = true, duringGate = () => { } } = {}) {
  const name = 'p';
  const tmux = { born: T1 };
  const settled = [];
  const typed = [];
  const sessionBorn = new Map();
  const q = { entries: [], pumping: false, timer: null, blockedBy: null, lastError: null, deliveredAt: 0 };
  sends.forEach((s, i) => q.entries.push({
    id: `e${i}`, kind: 'text', at: Date.now(), automated: false, submit: true, settle: (r) => settled.push({ text: s.text, ...r }), ...s,
  }));
  let gates = 0;
  const { fns } = lift(['pumpQueue', 'failSend', 'failQueued'], {
    log: () => { }, typing, queueFor: () => q, sendQueues: new Map([[name, q]]), sessionBorn,
    sessionExists: async () => { if (known) sessionBorn.set(name, tmux.born); return true; },
    checkGates: async () => {
      gates++;
      await new Promise((r) => setImmediate(r));
      duringGate({ sessionBorn, tmux, name, gates });
      return { ...GATE };
    },
    armQueueTimer: () => { }, unmarkedHeld: new Map(), draftHeld: new Set(), humanSpokeSince: () => false, familyProbe: null,
    queuedRenameOvertaken: () => null, lastPastedText: () => null, liveKeysAgoMs: () => null, LIVE_KEYS_WINDOW_MS: 3000,
    EMPTY_BOX_WAIT_MS: 60000, EMPTY_BOX_GAVE_UP: 'gave up', EMPTY_BOX_RENAME_GAVE_UP: 'gave up', deliveryShownUp: () => true,
    noteOwnPrompt: () => { }, transcriptSize: () => null, noteTypedSend: () => { }, noteIntoDraft: () => { }, clearIntoDraft: () => { },
    unseenDelivery: new Map(),
    sendTextToPane: async (n, text) => { typed.push({ text, born: tmux.born }); return { ok: true, submitted: true }; },
  }, { constants: ['SEND_SESSION_ENDED', 'SEND_SESSION_REPLACED'] });
  return { q, settled, typed, gates: () => gates, run: () => fns.pumpQueue(name).then(() => null, (e) => e) };
}

test('pump: the session ended, its birth time was let go of (a listing no longer saw it) and a new one was made under the name while the gate was read: the send is never typed into the new session', async () => {
  const h = pumpHarness([{ text: 'for the old session', born: T1 }], {
    duringGate: ({ sessionBorn, tmux, name, gates }) => {
      if (gates !== 1) return;
      sessionBorn.delete(name);   // listSessions' prune (or a route's sessionExists that missed it): the old session is gone
      tmux.born = T2;             // and a new session holds the name; nothing has listed it yet
    },
  });
  const out = await h.run();
  assert.equal(out, null, `the pump threw: ${out && out.message}`);
  assert.deepEqual(h.typed, [], `typed into the session born ${T2}, not the one born ${T1} that it was queued for`);
  assert.equal(h.settled.length, 1, 'the send was never settled');
  assert.equal(h.settled[0].delivered, false);
});

test('pump (guard): a listing that stamps the same birth time while the gate is read, and a session whose birth tmux never gave, still get the send, typed once', async () => {
  const same = pumpHarness([{ text: 'one', born: T1 }], {
    duringGate: ({ sessionBorn, tmux, name }) => { sessionBorn.set(name, Number(String(tmux.born))); },
  });
  assert.equal(await same.run(), null);
  assert.deepEqual(same.typed, [{ text: 'one', born: T1 }]);
  assert.deepEqual(same.settled.map((s) => s.delivered), [true]);
  const unknown = pumpHarness([{ text: 'two', born: null }], {
    known: false,
    duringGate: ({ sessionBorn, tmux, name }) => { sessionBorn.set(name, tmux.born); },   // first stamped by a listing during the gate
  });
  assert.equal(await unknown.run(), null);
  assert.deepEqual(unknown.typed, [{ text: 'two', born: T1 }]);
  assert.deepEqual(unknown.settled.map((s) => s.delivered), [true]);
});

test('pump (guard): replaced while the gate is read: the head fails 410 as replaced, the next send queued for the old session fails before its gate, nothing is typed', async () => {
  const h = pumpHarness([{ text: 'first', born: T1 }, { text: 'second', born: T1 }], {
    duringGate: ({ sessionBorn, tmux, name }) => { tmux.born = T2; sessionBorn.set(name, T2); },
  });
  assert.equal(await h.run(), null);
  assert.deepEqual(h.typed, []);
  assert.deepEqual(h.settled.map((s) => [s.text, s.delivered, s.result.code, /replaced/.test(s.result.message)]),
    [['first', false, 410, true], ['second', false, 410, true]]);
  assert.equal(h.gates(), 1, 'the second send reached a gate: the check before the gate let it through');
  assert.equal(h.q.entries.length, 0, 'a refused send was left queued');
  assert.match(h.q.lastError, /replaced/);
});

// ---------------------------------------------------------------- 3. the sweep gate
/** checkGates over the real reads, `cur` as the session state, and `onOpen` run at each transcript open. */
function gateHarness(state, onOpen = () => { }) {
  const box = { cur: state, opens: 0 };
  const fsX = Object.create(fs);
  Object.defineProperty(fsX, 'promises', { value: { ...fs.promises, open: (...a) => { box.opens++; onOpen(box); return fs.promises.open(...a); } } });
  box.fns = lift(['checkGates', 'transcriptPath', 'transcriptBoundary', 'transcriptBoundaryAsync', 'transcriptTail', 'transcriptTailAsync'], {
    fs: fsX, typing, log: () => { }, readSessionState: () => box.cur,
    run: async () => ({ err: new Error('no pane here'), stdout: '' }), startupGate: async () => false, sideLib: {},
  }, { constants: ['TAIL_WIDEN_CAP_BYTES'] }).fns;
  return box;
}

test('sweep gate (guard): the state rewritten during the read with the same run (only its state word and time move): read once, judged as the boundary judges it, the state read last handed back', async () => {
  const st = { transcript: scratch(jl([user(1, 'a', sid(40)), assistant(2, 'b', sid(40))])), sessionId: sid(40), state: 'busy', stateSince: 1700000000 };
  const box = gateHarness(st, (b) => { b.cur = { ...b.cur, state: 'idle', stateSince: b.cur.stateSince + 1 }; });
  const gate = await box.fns.checkGates('g4');
  const want = box.fns.transcriptBoundary(st.transcript);
  assert.equal(want.idle, true);
  assert.deepEqual([gate.idle, gate.lastKind, gate.noTurnYet, gate.transcript, box.opens], [want.idle, want.lastKind, false, st.transcript, 1]);
  assert.equal(gate.sessionState.state, 'idle');
});

// ---------------------------------------------------------------- 4. the /context look's ceiling
test('context look (guard): past its ceiling a look gets the memo\'s table while the memo is its file\'s and none once it is another file\'s; the late read never lands over that memo; no look or timer left', async () => {
  const A = scratch(jl([user(1, 'a'), assistant(2, 'b'), table(3, MD)]));
  const B = scratch(jl([user(1, 'c'), assistant(2, 'd'), table(3, MD2)]));
  const scans = [];
  const stuck = [];
  let hold = false;
  const cu = {
    ...contextusage,
    scanForwardAsync: (file, ...a) => {
      scans.push(path.basename(file));
      if (file === A && hold) return new Promise((res) => stuck.push(() => res(contextusage.scanForwardAsync(file, ...a))));
      return contextusage.scanForwardAsync(file, ...a);
    },
  };
  const { fns } = lift(['contextBreakdownFor', 'contextLook'], { fs, contextusage: cu }, {
    constants: ['contextCache', 'contextLooks'],
    extra: 'function looksInFlight() { return contextLooks.size; } function memoFile(n) { const c = contextCache.get(n); return c ? c.transcript : null; }',
    exports: ['looksInFlight', 'memoFile'],
  });
  const tA = contextusage.breakdownFromRecord(table(3, MD));
  const tB = contextusage.breakdownFromRecord(table(3, MD2));
  const release = () => { hold = false; for (const r of stuck.splice(0)) r(); };
  try {
    assert.deepEqual(await fns.contextBreakdownFor('c', { transcript: A }, 2000), tA, 'the first look reads A');
    await new Promise((r) => setImmediate(r));
    const base = timeouts();
    fs.appendFileSync(A, jl([user(4, 'more')]));   // A grows: the next look reads on from the memo
    hold = true;
    const p1 = fns.contextBreakdownFor('c', { transcript: A }, 200);
    assert.equal(await within(p1, 1500), 'settled', 'a look stuck in its read is still waited for past its ceiling');
    assert.deepEqual(await p1, tA, 'given up while the memo is A\'s: the memo\'s table');
    assert.deepEqual(await fns.contextBreakdownFor('c', { transcript: B }, 2000), tB, 'the session on B is read at once');
    const p3 = fns.contextBreakdownFor('c', { transcript: A }, 200);
    assert.equal(await within(p3, 150), 'settled', 'a look of A waits on the read still out');
    assert.equal(await p3, null, 'the memo is B\'s now: no table for A');
    assert.equal(scans.filter((s) => s === path.basename(A)).length, 2, `A read again while its read was out: ${scans.join(', ')}`);
    release();
    await new Promise((r) => setTimeout(r, 50));
    assert.equal(fns.memoFile('c'), B, 'the given-up read of A landed over the memo of B');
    await new Promise((r) => setImmediate(r));
    assert.equal(fns.looksInFlight(), 0, 'a look left in flight');
    assert.equal(timeouts(), base, 'a ceiling timer left behind');
  } finally { release(); }
});

test('guard: no unhandled rejection anywhere in this file', () => {
  assert.deepEqual(unhandled.map((e) => String(e && e.stack ? e.stack : e)), []);
});
