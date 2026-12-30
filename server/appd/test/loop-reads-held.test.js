'use strict';
// P10b piece 2: the transcript reads behind the session list and /screen (the `/context`
// table and Claude Code's own queue), the projects' manifest look (leadTurnText), the restart
// sweep's gate (checkGates), the budget look (projectbudget.readConversation) and the live
// transcript page (the transcript pool's readPage) are made OFF the event loop.
//
// Each site runs with the slow-disk preload (state-offloop-slowdisk.js) loaded IN THIS
// PROCESS and slowing only the `.jsonl` files under a scratch folder: a synchronous fs call on
// one waits SLOW_MS in Atomics.wait (the loop held, and a `sync` line logged), an fs.promises
// open or stat waits on a timer (the loop free). The longest time the loop was at work between
// two turns of a 10 ms ticker says which. Each answer is then compared with the synchronous
// read's over the same file.
//
// The daemon's pieces are lifted from huginn-appd.js (appd-lift.js). A piece the source does
// not define is left out of the lift, so this file also runs against the code before the
// change, and goes red there.

const { test, before, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
require('./no-owner-contact');
require('./tmux-cleanup');

const ROOT = fs.mkdtempSync(path.join(os.tmpdir(), `loop-reads-${process.pid}-`));
const DISK = path.join(ROOT, 'disk');      // the slowed folder
const STATE = path.join(ROOT, 'state');    // STATE_DIR: the status-line records
const CLAUDE = path.join(ROOT, 'claude');  // a scratch Claude dir, never the real one
fs.mkdirSync(DISK);
fs.mkdirSync(path.join(STATE, '.status'), { recursive: true });
fs.mkdirSync(CLAUDE);
const GATE = path.join(ROOT, 'slow.gate');
const LOG = path.join(ROOT, 'slow.log');
const SLOW_MS = 800;
const HELD_MS = 400;   // at work this long without a turn: the loop was held
Object.assign(process.env, {
  HUGINN_USAGE_CCUSAGE: '0', HUGINN_APPD_CLAUDE_DIR: CLAUDE,
  SLOWDISK_ROOT: DISK, SLOWDISK_GATE: GATE, SLOWDISK_LOG: LOG, SLOWDISK_MS: String(SLOW_MS), SLOWDISK_ONLY: '\\.jsonl$',
});
require('./state-offloop-slowdisk');

// The libraries after the preload: every fs call they make is the slowed one.
const { SRC, piece, between, lift } = require('./appd-lift');
const transcript = require('../lib/transcript');
const contextusage = require('../lib/contextusage');
const ccqueue = require('../lib/ccqueue');
const statuslineLib = require('../lib/statusline');
const compactwindow = require('../lib/compactwindow');
const typing = require('../lib/typing');
const sessiongraph = require('../lib/sessiongraph');
const projectbudget = require('../lib/projectbudget');
const { createTranscriptPool, pageOptions, INLINE_MAX_BYTES } = require('../lib/transcript-pool');
const STATUS = require('./fixtures/statusline-2.1.306.json');

// The loop's own figures begin with its first turn, and a first test can start before that.
before(() => new Promise((ok) => { setImmediate(ok); }));
after(() => { fs.rmSync(ROOT, { recursive: true, force: true }); });

/** Whether huginn-appd.js defines `name` at the top level (a function, async function or const). */
const defined = (name) => [`\nfunction ${name}(`, `\nasync function ${name}(`, `\nconst ${name} = `].some((h) => SRC.includes(h));
/** The named pieces the source defines, lifted together over `stubs` (fs: the slowed one). */
const lifted = (names, stubs, constants = []) => lift(names.filter(defined), { fs, ...stubs },
  { constants: constants.filter(defined) }).fns;

/**
 * fn() with the slow disk armed: its value, the longest the loop was at work between two turns
 * of a 10 ms ticker meanwhile, and the synchronous calls on a slowed file that the preload logged.
 *
 * ⚠ THE LOOP'S OWN FIGURES, NOT THE CLOCK'S. A wait on the loop's thread counts as work here.
 * Waiting for a processor does not, on waking or in the middle of a turn: on a busy box this process
 * alone waited longer than HELD_MS for one, with its loop free, and by the clock that was a red. Nor do
 * the two calls that arm the slow disk and stop it, which wait for the real one: they are outside.
 */
async function slowly(fn) {
  const logged = () => { try { return fs.readFileSync(LOG, 'utf8'); } catch { return ''; } };
  const from = logged().length;
  /** How long the loop's thread has waited for a processor so far, in ms, as Linux counts it (elsewhere 0). */
  const waitedSoFar = () => { try { return Number(fs.readFileSync('/proc/thread-self/schedstat', 'utf8').split(' ')[1]) / 1e6 || 0; } catch { return 0; } };
  /** That, and the loop's figures. A wait that falls between the two would be in one of them only: then both again. */
  const figures = () => {
    for (;;) {
      const queued = waitedSoFar();
      const loop = performance.eventLoopUtilization();
      if (waitedSoFar() === queued) return { ...loop, queued };
    }
  };
  fs.writeFileSync(GATE, String(SLOW_MS));
  let last = figures();
  let held = 0;
  const look = () => {
    const now = figures();
    // What fits into the time asleep was a late waking, which `active` never held.
    const waited = Math.max(0, now.queued - last.queued - (now.idle - last.idle));
    held = Math.max(held, now.active - last.active - waited);
    last = now;
  };
  const tick = setInterval(look, 10);
  let value;
  try { value = await fn(); } finally {
    look();
    clearInterval(tick);
    fs.rmSync(GATE, { force: true });
  }
  return { value, held, sync: logged().slice(from).split('\n').filter((l) => l.startsWith('sync ')) };
}
function offLoop(r, what) {
  assert.deepEqual(r.sync, [], `${what}: a synchronous read of a transcript on the loop`);
  assert.ok(r.held < HELD_MS, `${what}: the loop was held ${Math.round(r.held)} ms`);
}
/** a and b are the same JSON text; a mismatch says where they part (no megabyte diffs). */
function same(a, b, what) {
  const x = String(JSON.stringify(a));
  const y = String(JSON.stringify(b));
  if (x === y) return;
  let i = 0;
  while (i < x.length && x[i] === y[i]) i++;
  assert.fail(`${what}: differs at ${i}: ${x.slice(Math.max(0, i - 80), i + 80)} <> ${y.slice(Math.max(0, i - 80), i + 80)}`);
}

// ---------------------------------------------------------------- fixtures
const SID = '11111111-2222-4333-8444-555555555555';
const ts = (i) => new Date(Date.UTC(2026, 10, 2, 1, 0, 0) + i * 1000).toISOString();
const user = (i, text) => ({ type: 'user', uuid: `u${i}`, timestamp: ts(i), sessionId: SID, message: { role: 'user', content: text } });
const assistant = (i, text, { side = false } = {}) => ({
  type: 'assistant', uuid: `a${i}`, timestamp: ts(i), sessionId: SID, isSidechain: side, requestId: `r${i}`,
  message: {
    id: `m${i}`, role: 'assistant', model: 'claude-opus-5-5', content: [{ type: 'text', text }], stop_reason: 'end_turn',
    usage: { input_tokens: 10 + i, output_tokens: 5, cache_creation_input_tokens: 100, cache_read_input_tokens: 1000 },
  },
});
/** The request record the CLI writes before every call: `type` first, bulky. */
const request = (i, kb) => ({ type: 'api-request', timestamp: ts(i), body: 'q'.repeat(kb * 1024) });
const snapshot = (i) => ({ type: 'file-history-snapshot', messageId: `s${i}`, snapshot: { trackedFileBackups: {}, pad: 'p'.repeat(4096) }, isSnapshotUpdate: false });
// The `/context` table as Claude Code writes its Markdown twin (as in contextusage.test.js).
const MD = [
  '## Context Usage', '', '**Model:** claude-opus-5-5  ', '**Tokens:** 720.8k / 1m (72%)', '',
  '### Estimated usage by category', '', '| Category | Tokens | Percentage |', '|----------|--------|------------|',
  '| System prompt | 2.9k | 0.3% |', '| System tools | 18.2k | 1.8% |', '| MCP tools (deferred) | 33.1k | 3.3% |',
  '| Memory files | 17.5k | 1.8% |', '| Messages | 672k | 67.2% |', '| Free space | 246.2k | 24.6% |', '| Autocompact buffer | 33k | 3.3% |', '',
].join('\n');
const MD2 = MD.replace('720.8k / 1m (72%)', '800.0k / 1m (80%)');
const table = (i, md) => ({ type: 'user', isMeta: true, timestamp: ts(i), uuid: `t${i}`, message: { role: 'user', content: md } });
const jl = (recs) => recs.map((r) => `${JSON.stringify(r)}\n`).join('');
const onDisk = (name, text) => { const f = path.join(DISK, `${name}.jsonl`); fs.writeFileSync(f, text); return f; };

// ---------------------------------------------------------------- the measure
test('the measure: a synchronous read and any other wait on the loop are seen, a wait beside it is not', async () => {
  const file = onDisk('measure', jl([user(1, 'a')]));
  const read = await slowly(async () => fs.readFileSync(file, 'utf8'));
  assert.throws(() => offLoop(read, 'a synchronous read'), /a synchronous read of a transcript on the loop/);
  assert.ok(read.held >= SLOW_MS, `held ${read.held} ms`);
  const other = await slowly(async () => { Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, HELD_MS + 100); });
  assert.throws(() => offLoop(other, 'another wait'), /the loop was held/);
  offLoop(await slowly(() => fs.promises.stat(file)), 'a read off the loop');
});

// ---------------------------------------------------------------- the `/context` table
test('the /context table: a cold look past 4 MB and each look after it read off the loop, with the synchronous answer and memo', async () => {
  const fns = lifted(['contextBreakdownFor', 'contextLook'], { contextusage }, ['contextCache', 'contextLooks']);
  const recs = [];
  for (let i = 0; i < 70; i++) recs.push(user(2 * i, `q${i}`), request(2 * i + 1, 60));
  recs.push(table(500, MD));
  for (let i = 0; i < 10; i++) recs.push(assistant(600 + i, `a${i}`));
  const file = onDisk('context', jl(recs));
  const size = fs.statSync(file).size;
  assert.ok(size > contextusage.COLD_LOOKBACK, 'the cold look starts mid-file');
  const st = { transcript: file };

  const cold = await slowly(() => fns.contextBreakdownFor('s1', st));
  offLoop(cold, 'the cold look');
  const from = contextusage.coldStart(size);
  const sync = contextusage.scanForward(file, from, size, { aligned: from === 0 });
  assert.ok(sync.record, 'the synchronous scan finds the table');
  assert.deepEqual(cold.value, contextusage.breakdownFromRecord(sync.record));

  fs.appendFileSync(file, jl([assistant(700, 'more'), table(701, MD2)]));
  const want = contextusage.breakdownFromRecord(table(701, MD2));
  assert.notDeepEqual(want, cold.value, 'the new table says something else');
  // Two looks at once run one after the other, and both answer the new table.
  const [a, b] = await Promise.all([slowly(() => fns.contextBreakdownFor('s1', st)), fns.contextBreakdownFor('s1', st)]);
  offLoop(a, 'a look at the new bytes');
  assert.deepEqual(a.value, want);
  assert.deepEqual(b, want);
  // Nothing new: the memo's own object, as before.
  const same = await slowly(() => fns.contextBreakdownFor('s1', st));
  offLoop(same, 'a look with nothing new');
  assert.strictEqual(same.value, a.value);
});

// ---------------------------------------------------------------- /screen
test('/screen: the status part reads the /context table and the queue off the loop, with the synchronous answers', async () => {
  const LINES = ['hello', '', '> '];
  const file = onDisk('screen', jl([user(1, 'first'), assistant(2, 'ok'), table(3, MD), user(4, 'second'),
    { type: 'queue-operation', operation: 'enqueue', timestamp: ts(5), sessionId: SID, content: 'then this' }]));
  // The table's model, so the table speaks for this record (effectiveContext's sameModel).
  fs.writeFileSync(path.join(STATE, '.status', 's2'), JSON.stringify({
    ...STATUS, session_id: SID, transcript_path: file, model: { ...(STATUS.model || {}), id: 'claude-opus-5-5' },
  }));
  const sess = { transcript: file, sessionId: SID, state: 'busy', stateSinceMs: Date.now() };
  const fns = lifted(['captureScreen', 'screenLive', 'liveStatusFor', 'contextWindowFor', 'contextBreakdownFor', 'contextLook',
    'ccQueueFor', 'ccQueueForAsync'], {
    contextusage, ccqueue, statuslineLib, compactwindow, STATE_DIR: STATE,
    claudeSettingsFile: () => path.join(CLAUDE, 'settings.json'),
    readSessionState: () => sess, contextCeilingOf: () => null,
    capturePane: async () => ({ dim: `80\t${LINES.length}\t0\t2\t0\t0\t0\t80x${LINES.length}`, all: LINES }),
    leases: new Map(), acquireSize: async () => ({ ok: false }), questionsFor: () => [], overFor: () => ({}),
    sideLib: { sideQuestion: () => null, forgetIfGone: () => { } }, sideDismissed: new Map(),
    hashWithQuestions: (h) => h, screenHash: (s) => `h${s.length}`,
    promptFor: () => ({ prompt: null, ask: null, planPending: false }), forgetAnsweredIfGone: () => { },
    questionsLib: { publicQuestion: (q) => q }, parseSpinner: () => null, spinnerIsCompacting: () => false,
    isCompacting: () => false, parseStatusExtras: () => ({ durable: [], transient: null }),
    parseStatusLine: () => ({ model: null, mode: null, branch: null, contextPercent: null }),
  }, ['contextCache', 'contextLooks', 'ccQueueTracker']);

  const r = await slowly(() => fns.captureScreen('s2'));
  offLoop(r, '/screen');
  const screen = r.value;
  // The queue a synchronous poll reads from the same file.
  const q = new ccqueue.QueueTracker().poll('s2', { transcript: file, sessionId: SID, state: 'busy', stateSinceMs: sess.stateSinceMs });
  assert.deepEqual(screen.ccQueue, q);
  assert.equal(screen.ccQueueHash, ccqueue.wireHash(q));
  // The status as statusFor builds it over the table a synchronous look reads.
  const windowFor = fns.contextWindowFor('s2', sess, { ceiling: null });
  assert.deepEqual(windowFor({ modelId: null }).breakdown, contextusage.breakdownFromRecord(table(3, MD)));
  const live = statuslineLib.statusFor(STATE, 's2', { sessionId: SID, paneLines: LINES, windowFor });
  const bare = statuslineLib.statusFor(STATE, 's2', {
    sessionId: SID, paneLines: LINES,
    windowFor: () => ({ ceiling: null, breakdown: null, breakdownTranscript: null, transcript: file, settingsWindow: () => null }),
  });
  assert.ok(live.context, 'the record has a context reading');
  assert.notDeepEqual(bare.context, live.context, 'the table moves the figures (the look is seen in the answer)');
  for (const k of Object.keys(live)) if (k !== 'model') assert.deepEqual(screen[k], live[k], k);
  assert.equal(screen.model, live.model ?? null);
  assert.deepEqual(Object.keys(screen).slice(-2), ['ccQueue', 'ccQueueHash']);
});

// ---------------------------------------------------------------- the projects' manifest look
const PROJECT_ID = '00000000-0000-4000-8000-000000000001';
function leadFixture(name) {
  const recs = [];
  for (let i = 0; i < 300; i++) recs.push(user(3 * i, `p${i}`), request(3 * i + 1, 4), assistant(3 * i + 2, `lead line ${i}`));
  recs.push(assistant(5000, 'a helper speaking', { side: true }), user(5001, 'x'.repeat(700 * 1024)),
    assistant(5002, 'the block:\n```project\n{"summary":"s"}\n```'));
  const file = onDisk(name, jl(recs));
  const rec = { id: PROJECT_ID, lead: { name: 'lead1', sessionId: null } };
  const memo = new Map([[PROJECT_ID, rec]]);
  const fns = lifted(['leadTurnText'], {
    readSessionState: () => ({ transcript: file }), findTranscriptFile: () => null, projectsById: () => memo,
    readTranscript: transcript.readTranscript, readTranscriptTailAsync: transcript.readTranscriptTailAsync,
  });
  return { file, rec, memo, fns };
}

test('the projects manifest look reads the lead transcript tail off the loop, with the synchronous text', async () => {
  const { file, rec, fns } = leadFixture('lead');
  const r = await slowly(() => fns.leadTurnText(rec));
  offLoop(r, 'leadTurnText');
  const t = transcript.readTranscript(file, { limit: 40 });
  const want = (t.events || []).filter((e) => e.kind === 'assistant' && !e.sidechain && typeof e.text === 'string')
    .map((e) => e.text).join('\n');
  assert.ok(want.length > 0, 'the lead said something in its last 40 events');
  assert.equal(r.value, want);
});

test('a project record that moves while its lead is read answers null, for the caller to judge the record as it is now', async () => {
  const { rec, memo, fns } = leadFixture('lead-moved');
  const r = await slowly(() => {
    const p = fns.leadTurnText(rec);
    setTimeout(() => memo.set(PROJECT_ID, { ...rec }), 50);
    return p;
  });
  assert.equal(r.value, null);
});

// ---------------------------------------------------------------- the restart sweep's gate
test('the restart sweep gate reads the transcript tail off the loop, with the synchronous verdict', async () => {
  // A turn that ended, then ~200 KB of non-conversational records: the 64 KB window sees no
  // boundary and widens twice.
  const recs = [user(1, 'do it'), assistant(2, 'done')];
  for (let i = 0; i < 50; i++) recs.push(snapshot(i));
  const file = onDisk('gate', jl(recs));
  const fns = lifted(['checkGates', 'transcriptBoundary', 'transcriptBoundaryAsync', 'transcriptTail', 'transcriptTailAsync'], {
    typing, log: () => { }, transcriptPath: () => file, readSessionState: () => null,
    run: async () => ({ err: new Error('no pane here'), stdout: '' }), startupGate: async () => false, sideLib: {},
  }, ['TAIL_WIDEN_CAP_BYTES']);
  const r = await slowly(() => fns.checkGates('s4'));
  offLoop(r, 'checkGates');
  const b = fns.transcriptBoundary(file);
  assert.ok(b && b.bytes > 64 * 1024, 'the synchronous read widened');
  assert.deepEqual([r.value.idle, r.value.lastKind, r.value.noTurnYet], [b.idle, b.lastKind, b.noTurnYet === true]);
});

test('transcriptBoundaryAsync answers what transcriptBoundary answers, file by file', async () => {
  const fns = lifted(['transcriptBoundary', 'transcriptBoundaryAsync', 'transcriptTail', 'transcriptTailAsync'], { typing },
    ['TAIL_WIDEN_CAP_BYTES']);
  assert.equal(typeof fns.transcriptBoundaryAsync, 'function', 'the gate has a boundary read off the loop');
  const many = [];
  for (let i = 0; i < 300; i++) many.push(snapshot(i));
  const files = {
    ended: jl([user(1, 'a'), assistant(2, 'b')]),
    midTurn: jl([user(1, 'a'), assistant(2, 'b'), user(3, 'c')]),
    widened: jl([user(1, 'a'), assistant(2, 'b'), ...many.slice(0, 50)]),
    neverPrompted: jl(many.slice(0, 5)),
    noTurnInAMegabyte: jl(many),
    empty: '',
  };
  for (const [name, text] of Object.entries(files)) {
    const file = onDisk(`boundary-${name}`, text);
    assert.deepEqual(await fns.transcriptBoundaryAsync(file), fns.transcriptBoundary(file), name);
  }
  const gone = path.join(DISK, 'boundary-gone.jsonl');
  assert.equal(await fns.transcriptBoundaryAsync(gone), null);
  assert.equal(fns.transcriptBoundary(gone), null);
});

// ---------------------------------------------------------------- the budget look
test('the budget look walks a member transcript off the loop', async () => {
  const recs = [];
  for (let i = 0; i < 400; i++) recs.push(user(2 * i, `q${i}`), assistant(2 * i + 1, `a${i}`));
  const file = onDisk('budget', jl(recs));
  const now = Date.now();
  const r = await slowly(() => projectbudget.readConversation(null, { key: 'k1', file, weekStart: now - 3 * 86400000, now }));
  offLoop(r, 'readConversation');
  assert.ok(r.value && typeof r.value === 'object');
});

test('walkLinesAsync walks what walkLines walks: the same cursor, records and clock, cut anywhere', async () => {
  assert.equal(typeof sessiongraph.walkLinesAsync, 'function', 'the budget has a walk off the loop');
  const e = String.fromCharCode(0xe9);
  const recs = [];
  for (let i = 0; i < 70; i++) recs.push(user(3 * i, e.repeat(i + 1)), request(3 * i + 1, 64), assistant(3 * i + 2, `a${i}`));
  const text = `${jl(recs)}{"broken": \n${jl([assistant(999, 'after a bad line')])}{"type":"user","partial":`;
  const file = onDisk('walk', text);
  const size = Buffer.byteLength(text);
  const mid = Math.floor(size / 2);
  const cuts = [[0, size], [0, 1000], [17, 5000], [mid, size], [mid + 3, mid + 300000], [size - 40, size + 50],
    [0, size + 4096], [123, 123], [size, size + 10]];
  for (const clocked of [false, true]) {
    for (const [from, to] of cuts) {
      const want = [];
      const got = [];
      const cw = clocked ? {} : null;
      const cg = clocked ? {} : null;
      const at = sessiongraph.walkLines(file, from, to, (d) => want.push(d), cw);
      const at2 = await sessiongraph.walkLinesAsync(file, from, to, (d) => got.push(d), cg);
      const what = `[${from}, ${to}) ${clocked ? 'with' : 'without'} a clock`;
      assert.equal(at2, at, `${what}: the cursor`);
      same(got, want, `${what}: the records`);
      same(cg, cw, `${what}: the clock`);
    }
  }
  const gone = path.join(DISK, 'walk-gone.jsonl');
  assert.equal(await sessiongraph.walkLinesAsync(gone, 5, 10, () => { }), sessiongraph.walkLines(gone, 5, 10, () => { }));
});

// ---------------------------------------------------------------- the live transcript page
test('the live transcript page reads its bytes off the loop, with the page readTranscript reads', async () => {
  const pool = createTranscriptPool({ size: 1 });
  try {
    const small = [];
    for (let i = 0; i < 200; i++) small.push(user(2 * i, `question ${i}`), assistant(2 * i + 1, `answer ${i}`));
    const smallText = jl(small);
    const smallFile = onDisk('page-small', smallText);
    const big = [];
    for (let i = 0; i < 40; i++) big.push(user(3 * i, `q${i}`), request(3 * i + 1, 40), assistant(3 * i + 2, `a${i}`));
    for (let i = 0; i < 100; i++) big.push(user(1000 + 2 * i, `late ${i}`), assistant(1001 + 2 * i, `late answer ${i}`));
    const bigText = jl(big);
    const bigFile = onDisk('page-big', bigText);
    const bigSize = Buffer.byteLength(bigText);
    assert.ok(bigSize > INLINE_MAX_BYTES, 'the big file is past the inline size');
    const near = Buffer.from(bigText).lastIndexOf(0x0a, bigSize - 20000) + 1;   // a line start near the end
    const smallMid = Buffer.from(smallText).indexOf(0x0a, Buffer.byteLength(smallText) >> 1) + 1;
    const cases = [
      [smallFile, {}], [smallFile, { limit: 7 }], [smallFile, { offset: smallMid }], [smallFile, { offset: smallMid + 5 }],
      [smallFile, { until: smallMid, limit: 20 }],
      [bigFile, { offset: near }], [bigFile, { offset: near + 9 }], [bigFile, { offset: near, limit: 3 }],
      [bigFile, { offset: bigSize }], [bigFile, {}], [bigFile, { until: near, limit: 30 }],
    ];
    for (const [file, o] of cases) {
      const what = `${path.basename(file)} ${JSON.stringify(o)}`;
      const r = await slowly(() => pool.readPage(file, o));
      offLoop(r, what);
      same(r.value, transcript.readTranscript(file, pageOptions(o)), what);
    }
  } finally { await pool.close(); }
});

// ---------------------------------------------------------------- the sources
test('source: /screen and the gate name no synchronous reader; the boundary twin is the sync one, awaited; the list judges records as they are', () => {
  const screen = piece('captureScreen') + (defined('screenLive') ? piece('screenLive') : '');
  assert.doesNotMatch(screen, /\bccQueueFor\(/, '/screen polls the queue with ccQueueForAsync');
  assert.doesNotMatch(screen, /\bstatuslineLib\.statusFor\(/, '/screen builds its status with liveStatusFor');
  assert.doesNotMatch(piece('checkGates'), /\btranscriptBoundary\(/, 'the gate reads with transcriptBoundaryAsync');
  const body = (src) => src.slice(src.indexOf('{\n') + 2);
  assert.equal(body(piece('transcriptBoundaryAsync')),
    body(piece('transcriptBoundary')).replace('transcriptTail(file, null, bytes)', 'await transcriptTailAsync(file, null, bytes)'));
  // The project list awaits each project's look: it takes each record from the memo at its turn.
  const list = between("if (req.method === 'GET' && p === '/v1/projects') {", 'return sendJson(');
  assert.match(list, /projectsById\(\)\.get\(listed\.id\)/);
});
