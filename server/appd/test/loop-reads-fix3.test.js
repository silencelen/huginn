'use strict';
// Hostile checks for the third pass over the transcript reads made off the loop (P10b): what the
// hostile check of the second pass (loop-reads-check.test.js) left untested around its four findings.
//   - QueueTracker.pollAsync never falls back to a synchronous poll when another look moved its
//     tracker (a sync poll from the queue editor, a second listing), and a FIFO put at the path
//     between its stat and its open never holds a thread;
//   - the restart sweep's gate gives no verdict about a run that is not the session's any more,
//     and the pump checks the session was not replaced while the gate was read;
//   - a /context look that does not finish within its ceiling is given up, and the name's later
//     looks never wait on it, nor read its file a second time while it is out.
// Every test is a FINDING (red on b307c41b) unless its name says guard.

const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { execFileSync } = require('node:child_process');
require('./no-owner-contact');
require('./tmux-cleanup');

const ROOT = fs.mkdtempSync(path.join(os.tmpdir(), `loop-reads-fix3-${process.pid}-`));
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
/** A writer that comes and goes: a reader blocked opening the FIFO returns (no thread left waiting). */
const unblock = (fifo) => { try { fs.closeSync(fs.openSync(fifo, fs.constants.O_WRONLY | fs.constants.O_NONBLOCK)); } catch { /* no reader */ } };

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

/**
 * The real fs for a QueueTracker: its synchronous calls are counted while `armed`, its
 * promises.open is held while `hold` is set (the real open runs at release), and an openSync of
 * `refuse` throws (so a synchronous fallback can never park the loop on a FIFO).
 */
function trackerFs() {
  const g = { armed: false, sync: [], held: [], hold: false, refuse: null };
  const counted = (k) => (p, ...a) => {
    if (g.armed) g.sync.push(k);
    if (k === 'openSync' && g.refuse && p === g.refuse) throw Object.assign(new Error('EACCES: refused here'), { code: 'EACCES' });
    return fs[k](p, ...a);
  };
  g.impl = {
    statSync: counted('statSync'), openSync: counted('openSync'), readSync: counted('readSync'), closeSync: counted('closeSync'),
    promises: {
      stat: (...a) => fs.promises.stat(...a),
      open: (...a) => (g.hold ? new Promise((res) => g.held.push(() => res(fs.promises.open(...a)))) : fs.promises.open(...a)),
    },
  };
  return g;
}
async function untilHeld(g, n = 1) {
  for (let i = 0; i < 2000 && g.held.length < n; i++) await new Promise((r) => setImmediate(r));
  assert.ok(g.held.length >= n, 'pollAsync never reached its open');
}
const running = (file) => ({ transcript: file, sessionId: sid(0), state: 'running', stateSinceMs: clock });

test('ccqueue: a sync poll while pollAsync waits at its read: pollAsync answers with no synchronous call, the queue poll() gives', async () => {
  const g = trackerFs();
  const t = new ccqueue.QueueTracker({ fs: g.impl, now });
  const st = running(scratch(op('enqueue', 'one')));
  assert.deepEqual(texts(t.poll('s', st)), ['one']);
  fs.appendFileSync(st.transcript, op('enqueue', 'two'));
  g.hold = true;
  const p = t.pollAsync('s', st);
  await untilHeld(g);
  fs.appendFileSync(st.transcript, op('enqueue', 'three'));
  assert.deepEqual(texts(t.poll('s', st)), ['one', 'two', 'three'], "the queue editor's sync look");
  g.armed = true;
  g.hold = false;
  for (const r of g.held.splice(0)) r();
  const w = await p;
  g.armed = false;
  assert.deepEqual(g.sync, [], 'pollAsync fell back to a synchronous poll on the loop');
  assert.deepEqual(w, new ccqueue.QueueTracker({ now }).poll('s', st), 'the answer is the one poll() gives over the same bytes');
});

test('ccqueue: two pollAsync of one name at once (two listings): no synchronous call, both answers the queue poll() gives', async () => {
  const g = trackerFs();
  const t = new ccqueue.QueueTracker({ fs: g.impl, now });
  const st = running(scratch(op('enqueue', 'a')));
  assert.deepEqual(texts(t.poll('s', st)), ['a']);
  fs.appendFileSync(st.transcript, op('enqueue', 'b'));
  g.hold = true;
  const p1 = t.pollAsync('s', st);
  await untilHeld(g, 1);
  const p2 = t.pollAsync('s', st);
  await untilHeld(g, 2);
  g.armed = true;
  g.hold = false;
  const [r1, r2] = g.held.splice(0);
  r1();
  const w1 = await p1;
  r2();
  const w2 = await p2;
  g.armed = false;
  assert.deepEqual(g.sync, [], 'the later look fell back to a synchronous poll on the loop');
  const want = new ccqueue.QueueTracker({ now }).poll('s', st);
  assert.deepEqual(texts(want), ['a', 'b']);
  assert.deepEqual([w1, w2], [want, want]);
});

test('ccqueue: a FIFO put at the transcript path between pollAsync\'s stat and its open: no open waits for a writer, the queue stays as read', async () => {
  const g = trackerFs();
  const t = new ccqueue.QueueTracker({ fs: g.impl, now });
  const file = scratch(op('enqueue', 'kept'));
  const st = running(file);
  assert.deepEqual(texts(t.poll('s', st)), ['kept']);
  fs.appendFileSync(file, op('enqueue', 'never read'));
  g.hold = true;
  const p = t.pollAsync('s', st);
  await untilHeld(g);
  fs.rmSync(file);
  execFileSync('mkfifo', [file]);
  g.refuse = file;
  g.armed = true;
  g.hold = false;
  for (const r of g.held.splice(0)) r();
  try {
    assert.equal(await within(p, 1500), 'settled', 'the look is still opening the FIFO after 1.5 s (a thread held, waiting for a writer)');
    assert.deepEqual(texts(await p), ['kept'], 'a file that cannot be read leaves the queue as it was read');
    assert.deepEqual(g.sync, [], 'a synchronous call on the loop');
  } finally {
    unblock(file);
    await within(p, 3000);
    g.armed = false;
  }
});

// ---------------------------------------------------------------- 2. the restart sweep's gate and the pump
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

test('sweep gate: a run that moves during the read and again during the second look is void (never idle); at most two reads', async () => {
  const runs = [1, 2, 3].map((i) => ({
    transcript: scratch(jl([user(1, 'do it', sid(20 + i)), assistant(2, 'done', sid(20 + i))])), sessionId: sid(20 + i), state: 'idle',
  }));
  const moves = [runs[1], runs[2]];
  const box = gateHarness(runs[0], (b) => { if (moves.length) b.cur = moves.shift(); });
  for (const r of runs) assert.equal(box.fns.transcriptBoundary(r.transcript).idle, true, 'each run alone has ended its turn');
  const gate = await box.fns.checkGates('g2');
  assert.equal(gate.sessionState.transcript, runs[2].transcript, 'the gate hands over the session as it is now');
  assert.notEqual(gate.idle, true, `idle from ${path.basename(gate.transcript)}, a transcript the session had already left`);
  assert.ok(box.opens <= 2, `the transcript was read ${box.opens} times`);
});

test('sweep gate (guard): a run that stays put is read once and judged as the synchronous boundary judges it', async () => {
  const st = { transcript: scratch(jl([user(1, 'a', sid(30)), assistant(2, 'b', sid(30)), user(3, 'more', sid(30))])), sessionId: sid(30), state: 'idle' };
  const box = gateHarness(st);
  const gate = await box.fns.checkGates('g3');
  const want = box.fns.transcriptBoundary(st.transcript);
  assert.deepEqual([gate.idle, gate.lastKind, gate.noTurnYet, gate.transcript, box.opens], [want.idle, want.lastKind, false, st.transcript, 1]);
});

test('pump: the tmux session replaced while the gate was read: the send fails as replaced and is never typed', async () => {
  const name = 'p1';
  const settled = [];
  const typed = [];
  const entry = { kind: 'text', text: 'hello', at: Date.now(), born: null, settle: (r) => settled.push(r) };
  const q = { entries: [entry], pumping: false, timer: null, blockedBy: null, lastError: null, deliveredAt: 0 };
  const sessionBorn = new Map([[name, '1700000000']]);
  const { fns } = lift(['pumpQueue', 'failSend'], {
    log: () => { }, queueFor: () => q, sendQueues: new Map([[name, q]]), sessionBorn, sessionExists: async () => true,
    checkGates: async () => {
      sessionBorn.set(name, '1700000999');   // ended and made again under the name while the transcript was read
      return {
        idle: true, lastKind: 'assistant', noTurnYet: false, paneWhy: null, paneSide: false, starting: false, composerEmpty: true,
        composerHolds: '', composer: true, shell: false, shellMode: false, sessionState: { state: 'idle' }, transcript: null, lines: ['> '],
      };
    },
    armQueueTimer: () => { }, unmarkedHeld: new Map(), draftHeld: new Map(),
    sendTextToPane: async () => { typed.push(entry.text); return { ok: true, submitted: true }; },
  }, { constants: ['SEND_SESSION_ENDED', 'SEND_SESSION_REPLACED'] });
  const out = await fns.pumpQueue(name).then(() => null, (e) => e);
  assert.deepEqual(typed, [], 'typed into the session that replaced it');
  assert.equal(settled.length, 1, `the send was not settled${out ? ` (the pump went on past the gate: ${out.message})` : ''}`);
  assert.equal(settled[0].delivered, false);
  assert.match(settled[0].result.message, /replaced/);
});

// ---------------------------------------------------------------- 3. the /context look's ceiling
test('context look: one that does not finish within its ceiling is given up; the name\'s later looks never wait on it, nor read its file twice while out', async () => {
  const A = scratch(jl([user(1, 'a'), assistant(2, 'b'), table(3, MD)]));
  const B = scratch(jl([user(1, 'c'), assistant(2, 'd'), table(3, MD2)]));
  const scans = [];
  const stuck = [];
  const cu = {
    ...contextusage,
    scanForwardAsync: (file, ...a) => {
      scans.push(path.basename(file));
      if (file === A && !stuck.done) return new Promise((res) => stuck.push(() => res(contextusage.scanForwardAsync(file, ...a))));
      return contextusage.scanForwardAsync(file, ...a);
    },
  };
  const { fns } = lift(['contextBreakdownFor', 'contextLook'], { fs, contextusage: cu }, {
    constants: ['contextCache', 'contextLooks'], extra: 'function looksInFlight() { return contextLooks.size; }', exports: ['looksInFlight'],
  });
  const release = () => { stuck.done = true; for (const r of stuck.splice(0)) r(); };
  try {
    const p1 = fns.contextBreakdownFor('c1', { transcript: A }, 200);
    assert.equal(await within(p1, 1500), 'settled', 'a look stuck in its read is still waited for 1.3 s past its ceiling');
    assert.equal(await p1, null, 'given up: no table, as for a transcript that cannot be read');
    const p2 = fns.contextBreakdownFor('c1', { transcript: A }, 200);
    assert.equal(await within(p2, 150), 'settled', 'a later look of the name waits on the stuck read');
    assert.equal(await p2, null);
    assert.deepEqual(await fns.contextBreakdownFor('c1', { transcript: B }, 2000), contextusage.breakdownFromRecord(table(3, MD2)),
      'the name made again over another transcript is read and answered at once');
    assert.deepEqual(scans.filter((s) => s === path.basename(A)).length, 1, `the stuck file was read again while its read was out: ${scans.join(', ')}`);
    release();
    await new Promise((r) => setTimeout(r, 50));
    assert.deepEqual(await fns.contextBreakdownFor('c1', { transcript: A }, 2000), contextusage.breakdownFromRecord(table(3, MD)),
      'once the read came back, the file is read again');
    await new Promise((r) => setImmediate(r));
    assert.equal(fns.looksInFlight(), 0, 'a look left in flight');
  } finally { release(); }
});

test('guard: no unhandled rejection anywhere in this file', () => {
  assert.deepEqual(unhandled.map((e) => String(e && e.stack ? e.stack : e)), []);
});
