'use strict';
// Hostile checks of P10b piece 2 (the transcript reads behind the session list, /screen,
// GET /context, the projects' manifest look and the restart sweep's gate made off the loop
// by making their callers wait). Each test says whether it is a FINDING (red on the change
// it checks) or a GUARD (green, and must stay green).
//
// The daemon's pieces are lifted from huginn-appd.js (appd-lift.js) over the real libraries.
// The slow-disk preload (state-offloop-slowdisk.js) is loaded IN THIS PROCESS and slows only
// the `.jsonl` files under a scratch folder: a synchronous fs call on one waits in
// Atomics.wait (the loop held, and a `sync` line logged); an fs.promises call waits on a timer.

const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { execFileSync } = require('node:child_process');
require('./no-owner-contact');
require('./tmux-cleanup');

const ROOT = fs.mkdtempSync(path.join(os.tmpdir(), `loop-reads-check-${process.pid}-`));
const DISK = path.join(ROOT, 'disk');      // the slowed folder
const STATE = path.join(ROOT, 'state');    // STATE_DIR: the status-line records
const CLAUDE = path.join(ROOT, 'claude');  // a scratch Claude dir, never the real one
fs.mkdirSync(DISK);
fs.mkdirSync(path.join(STATE, '.status'), { recursive: true });
fs.mkdirSync(CLAUDE);
const GATE = path.join(ROOT, 'slow.gate');
const LOG = path.join(ROOT, 'slow.log');
Object.assign(process.env, {
  HUGINN_USAGE_CCUSAGE: '0', HUGINN_APPD_CLAUDE_DIR: CLAUDE,
  SLOWDISK_ROOT: DISK, SLOWDISK_GATE: GATE, SLOWDISK_LOG: LOG, SLOWDISK_MS: '500', SLOWDISK_ONLY: '\\.jsonl$',
});
const realExistsSync = fs.existsSync;   // before the preload: the listing's row stat, unslowed
require('./state-offloop-slowdisk');

const { SRC, lift } = require('./appd-lift');
const transcript = require('../lib/transcript');
const contextusage = require('../lib/contextusage');
const ccqueue = require('../lib/ccqueue');
const statuslineLib = require('../lib/statusline');
const compactwindow = require('../lib/compactwindow');
const typing = require('../lib/typing');
const projectsLib = require('../lib/projects');
const STATUS = require('./fixtures/statusline-2.1.306.json');

const unhandled = [];
process.on('unhandledRejection', (e) => { unhandled.push(e); });
after(() => { fs.rmSync(ROOT, { recursive: true, force: true }); });

const defined = (name) => [`\nfunction ${name}(`, `\nasync function ${name}(`, `\nconst ${name} = `].some((h) => SRC.includes(h));
const lifted = (names, stubs, constants = []) => lift(names.filter(defined), { fs, ...stubs },
  { constants: constants.filter(defined) }).fns;
const CONTEXT_STUBS = {
  contextusage, statuslineLib, compactwindow, STATE_DIR: STATE, claudeSettingsFile: () => path.join(CLAUDE, 'settings.json'),
};
const CONTEXT_FNS = ['liveStatusFor', 'contextWindowFor', 'contextBreakdownFor', 'contextLook'];

const SLOW_MS = 500;
const HELD_MS = 300;   // a ticker gap this long: the loop was held
/** fn() with the slow disk armed at `ms`: its value, the ticker's longest gap, the sync calls logged, the time taken. */
async function slowly(fn, ms = SLOW_MS) {
  const logged = () => { try { return fs.readFileSync(LOG, 'utf8'); } catch { return ''; } };
  const from = logged().length;
  // Armed before the clock begins, and disarmed after it has ended: both wait for the real disk.
  fs.writeFileSync(GATE, String(ms));
  let last = Date.now();
  let gap = 0;
  const tick = setInterval(() => { const t = Date.now(); gap = Math.max(gap, t - last); last = t; }, 10);
  const t0 = Date.now();
  let value;
  try { value = await fn(); } finally {
    gap = Math.max(gap, Date.now() - last);
    clearInterval(tick);
    fs.rmSync(GATE, { force: true });
  }
  return { value, gap, took: Date.now() - t0, sync: logged().slice(from).split('\n').filter((l) => l.startsWith('sync ')) };
}
function offLoop(r, what) {
  assert.deepEqual(r.sync, [], `${what}: a synchronous call on a transcript, on the loop`);
  assert.ok(r.gap < HELD_MS, `${what}: the loop was held ${r.gap} ms`);
}
/** 'settled' or 'pending' after `ms`, leaving no timer behind. */
function within(p, ms) {
  let t;
  return Promise.race([p.then(() => 'settled', () => 'settled'), new Promise((r) => { t = setTimeout(() => r('pending'), ms); })])
    .finally(() => clearTimeout(t));
}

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
const snapshot = (i) => ({ type: 'file-history-snapshot', messageId: `s${i}`, snapshot: { trackedFileBackups: {}, pad: 'p'.repeat(4096) }, isSnapshotUpdate: false });
const MD = [
  '## Context Usage', '', '**Model:** claude-opus-5-5  ', '**Tokens:** 720.8k / 1m (72%)', '',
  '### Estimated usage by category', '', '| Category | Tokens | Percentage |', '|----------|--------|------------|',
  '| System prompt | 2.9k | 0.3% |', '| System tools | 18.2k | 1.8% |', '| MCP tools (deferred) | 33.1k | 3.3% |',
  '| Memory files | 17.5k | 1.8% |', '| Messages | 672k | 67.2% |', '| Free space | 246.2k | 24.6% |', '| Autocompact buffer | 33k | 3.3% |', '',
].join('\n');
const MD2 = MD.replace('720.8k / 1m (72%)', '400.0k / 1m (40%)').replace('| Messages | 672k | 67.2% |', '| Messages | 351k | 35.1% |');
const table = (i, md) => ({ type: 'user', isMeta: true, timestamp: ts(i), uuid: `t${i}`, message: { role: 'user', content: md } });
const jl = (recs) => recs.map((r) => `${JSON.stringify(r)}\n`).join('');
const onDisk = (name, text) => { const f = path.join(DISK, `${name}.jsonl`); fs.writeFileSync(f, text); return f; };
/** The status-line record Claude Code wrote for tmux name `name` (as loop-reads-offloop's /screen test writes it). */
const record = (name, s, file) => fs.writeFileSync(path.join(STATE, '.status', name), JSON.stringify({
  ...STATUS, session_id: s, transcript_path: file, model: { ...(STATUS.model || {}), id: 'claude-opus-5-5' },
}));
/** What statusFor answers for `name` over a given table (the synchronous look's answer). */
const statusOver = (name, s, { breakdown = null, from = null, file }) => statuslineLib.statusFor(STATE, name, {
  sessionId: s, windowFor: () => ({ ceiling: null, breakdown, breakdownTranscript: from, transcript: file, settingsWindow: () => null }),
});

// ---------------------------------------------------------------- 1. rows
test('attack 1 (guard): a session made again under the same name while its row waits: each row speaks for its own run, never the other table', async () => {
  const fns = lifted(CONTEXT_FNS, CONTEXT_STUBS, ['contextCache', 'contextLooks']);
  const T1 = onDisk('again-old', jl([user(1, 'a', sid(1)), assistant(2, 'b', sid(1)), table(3, MD)]));
  const T2 = onDisk('again-new', jl([user(1, 'c', sid(2)), assistant(2, 'd', sid(2)), table(3, MD2)]));
  const B1 = contextusage.breakdownFromRecord(table(3, MD));
  const B2 = contextusage.breakdownFromRecord(table(3, MD2));
  record('w1', sid(1), T1);
  const oldWith = statusOver('w1', sid(1), { breakdown: B1, from: T1, file: T1 });
  const oldBare = statusOver('w1', sid(1), { file: T1 });
  assert.ok(oldWith.context && oldBare.context, 'the old record has a context reading');
  assert.notDeepEqual(oldWith.context, oldBare.context, 'the table moves the figures');
  let rowNew;
  const r = await slowly(() => {
    const rowOld = fns.liveStatusFor('w1', { transcript: T1, sessionId: sid(1) });
    return new Promise((done) => setTimeout(() => {
      record('w1', sid(2), T2);   // ended and made again under the same name, mid-look
      rowNew = fns.liveStatusFor('w1', { transcript: T2, sessionId: sid(2) });
      done(rowOld);
    }, 100));
  });
  const old = r.value;
  const fresh = await rowNew;
  const newWith = statusOver('w1', sid(2), { breakdown: B2, from: T2, file: T2 });
  const gone = statusOver('w1', sid(1), { file: T1 });   // the old run's row once its record moved on
  assert.deepEqual(fresh.context, newWith.context, 'the new run is shown with its own table');
  const allowed = [oldWith.context, oldBare.context, gone.context];
  assert.ok(allowed.some((c) => { try { assert.deepEqual(old.context, c); return true; } catch { return false; } }),
    `the old run's row carries figures of neither its own run nor none: ${JSON.stringify(old.context)}`);
});

test('attack 1 (guard): two listings at once give the same answer with one read of the transcript', async () => {
  let scans = 0;
  const cu = { ...contextusage, scanForwardAsync: (...a) => { scans++; return contextusage.scanForwardAsync(...a); } };
  const fns = lifted(CONTEXT_FNS, { ...CONTEXT_STUBS, contextusage: cu }, ['contextCache', 'contextLooks']);
  const T = onDisk('twice', jl([user(1, 'a', sid(3)), assistant(2, 'b', sid(3)), table(3, MD)]));
  record('w2', sid(3), T);
  const st = { transcript: T, sessionId: sid(3) };
  const r = await slowly(() => Promise.all([fns.liveStatusFor('w2', st), fns.liveStatusFor('w2', st)]));
  offLoop(r, 'two rows of one session');
  assert.deepEqual(r.value[0], r.value[1]);
  assert.deepEqual(r.value[0].context, statusOver('w2', sid(3), { breakdown: contextusage.breakdownFromRecord(table(3, MD)), from: T, file: T }).context);
  assert.equal(scans, 1, 'the transcript is read once');
});

// ---------------------------------------------------------------- 6. the listing under load
const LISTED = 50;
const LIST_SLOW_MS = 100;
let listing = null;
/** One listSessions of LISTED sessions on a slow disk (run once; two tests read it). */
function listOnce() {
  if (listing) return listing;
  const states = new Map();
  const names = [];
  for (let i = 0; i < LISTED; i++) {
    const name = `n${String(i).padStart(2, '0')}`;
    const file = onDisk(`list-${name}`, jl([user(1, 'q', sid(100 + i)), assistant(2, 'a', sid(100 + i)), table(3, MD), user(4, 'next', sid(100 + i))]));
    record(name, sid(100 + i), file);
    states.set(name, { transcript: file, sessionId: sid(100 + i), state: 'idle', stateSince: 1700000000, stateSinceMs: 1700000000000 });
    names.push(name);
  }
  const tmuxLine = (name, i) => [name, 1700000000 + i, 0, 1700000100 + i, 1, 80, 24, '80x24', 1700000100 + i, 40000 + i, 80, 24, 0, 0, 0].join('\t');
  const fsX = Object.create(fs);
  fsX.existsSync = realExistsSync;
  const L = lift(['listSessions', ...CONTEXT_FNS, 'ccQueueForAsync'], {
    fs: fsX, ...CONTEXT_STUBS, ccqueue, log: () => { },
    tmuxListSessions: async () => ({ err: null, stdout: `${names.map(tmuxLine).join('\n')}\n`, stderr: '' }),
    tmuxFailureVerdict: async () => ({ verdict: 'unknown', unit: null }), noteListing: () => { },
    loadHeadroomSettings: () => ({}), registryCached: () => ({}), listProjects: () => [],
    projectsLib: { membershipIndex: () => new Map(), sessionProjectTag: () => null },
    rememberBorn: () => { }, rememberPane: () => { }, readSessionState: (n) => states.get(n) || null,
    leases: new Map(), softEnds: new Set(), pendingSendCount: () => 0, ceilingOfHit: () => null, isCompacting: () => false,
    headroomForSession: () => null, loadSessionMetaAsync: async () => null, runtimeOf: () => null,
    sessionBorn: new Map(), panePids: new Map(), derivedStates: new Map(), previewMemo: { prune: () => { } },
    lastWorkAtAsync: async () => null, readNativeRegistry: () => [], sessionNames: { peerNameFor: () => null },
    claudeProcessOf: () => null, runtimeLib: { autoUpdate: () => ({ auto: false }) }, CYCLE_ON_DEPLOY: false,
    restartGaveUp: new Set(), archivedIds: new Map(), startRequestSince: () => null, interruptedSince: () => null, withQuestionOnScreen: (_, st) => st, agentRequestsOf: () => [],
  }, {
    constants: ['contextCache', 'contextLooks', 'ccQueueTracker', 'NAME_RE'],
    extra: 'function looksInFlight() { return contextLooks.size; }', exports: ['looksInFlight'],
  });
  listing = slowly(() => L.fns.listSessions(), LIST_SLOW_MS).then((r) => ({ r, L, states }));
  return listing;
}

test(`attack 6 (finding): ${LISTED} sessions listed on a slow disk answer in about the slowest look, not the sum`, async () => {
  const { r } = await listOnce();
  assert.ok(Array.isArray(r.value) && r.value.length === LISTED, 'every session is listed');
  // One look is a stat and an open (2 x LIST_SLOW_MS); ten looks' worth is the bound.
  assert.ok(r.took < 20 * LIST_SLOW_MS,
    `the listing took ${r.took} ms for ${LISTED} looks of ${2 * LIST_SLOW_MS} ms: each row waits for its own look in turn`);
});

test('attack 6 (guard): the listing keeps the loop free, gives each row the synchronous figures and leaves no look pending', async () => {
  const { r, L, states } = await listOnce();
  offLoop(r, 'the listing');
  assert.equal(L.fns.looksInFlight(), 0, 'a look left in flight');
  for (const row of r.value) {
    const st = states.get(row.name);
    const want = statuslineLib.statusFor(STATE, row.name, { sessionId: st.sessionId, windowFor: L.fns.contextWindowFor(row.name, st, { ceiling: null }) });
    assert.ok(L.fns.contextWindowFor(row.name, st, { ceiling: null })({ modelId: null }).breakdown, `${row.name}: the table was read`);
    assert.deepEqual(row.context, want.context, row.name);
    assert.equal(row.contextPercent, row.context ? row.context.percent : null, row.name);
  }
});

// ---------------------------------------------------------------- 2. /screen
test('attack 2 (finding): two watchers of one session: each /screen frame has the synchronous queue, read off the loop', async () => {
  const file = onDisk('screen2', jl([user(1, 'first'), assistant(2, 'ok'), user(4, 'second'),
    { type: 'queue-operation', operation: 'enqueue', timestamp: ts(5), sessionId: sid(0), content: 'then this' }]));
  const LINES = ['hello', '', '> '];
  const sess = { transcript: file, sessionId: sid(0), state: 'busy', stateSinceMs: Date.parse(ts(0)) };
  const fns = lifted(['captureScreen', 'screenLive', ...CONTEXT_FNS, 'ccQueueFor', 'ccQueueForAsync'], {
    ...CONTEXT_STUBS, ccqueue, readSessionState: () => sess, contextCeilingOf: () => null,
    capturePane: async () => ({ dim: `80\t${LINES.length}\t0\t2\t0\t0\t0\t80x${LINES.length}`, all: LINES }),
    leases: new Map(), acquireSize: async () => ({ ok: false }), questionsFor: () => [], overFor: () => ({}),
    sideLib: { sideQuestion: () => null, forgetIfGone: () => { } }, sideDismissed: new Map(),
    hashWithQuestions: (h) => h, screenHash: (s) => `h${s.length}`,
    promptFor: () => ({ prompt: null, ask: null, planPending: false }), forgetAnsweredIfGone: () => { },
    questionsLib: { publicQuestion: (q) => q }, parseSpinner: () => null, spinnerIsCompacting: () => false,
    isCompacting: () => false, parseStatusExtras: () => ({ durable: [], transient: null }),
    parseStatusLine: () => ({ model: null, mode: null, branch: null, contextPercent: null }),
  }, ['contextCache', 'contextLooks', 'ccQueueTracker']);
  const syncQueue = () => new ccqueue.QueueTracker().poll('s5', { transcript: file, sessionId: sid(0), state: 'busy', stateSinceMs: sess.stateSinceMs });
  const r = await slowly(() => Promise.all([fns.captureScreen('s5'), fns.captureScreen('s5')]));
  const want = syncQueue();
  assert.ok(want && want.count === 1, `the transcript holds one queued message: ${JSON.stringify(want)}`);
  for (const frame of r.value) {
    assert.deepEqual(frame.ccQueue, want);
    assert.equal(frame.ccQueueHash, ccqueue.wireHash(want));
  }
  // The transcript grows between frames: the next frame is the synchronous poll of the new bytes.
  fs.appendFileSync(file, jl([{ type: 'queue-operation', operation: 'enqueue', timestamp: ts(6), sessionId: sid(0), content: 'and this' }]));
  const later = await slowly(() => fns.captureScreen('s5'));
  offLoop(later, 'one watcher, after growth');
  assert.deepEqual(later.value.ccQueue, syncQueue());
  offLoop(r, 'two watchers of one session');
});

// ---------------------------------------------------------------- 3. projects
const PID = '00000000-0000-4000-8000-0000000000a1';
const BLOCK = `The plan:\n\`\`\`huginn-project tg1\n${JSON.stringify({ summary: 'build the widget', sessions: [{ role: 'builder', firstPrompt: 'build the widget' }] })}\n\`\`\``;
let leads = 0;
function projectFixture() {
  const file = onDisk(`lead-${++leads}`, jl([user(1, 'plan it'), assistant(2, BLOCK)]));
  const rec = { id: PID, slug: 'p-one', name: 'p one', status: 'drafting', kind: 'other', cwd: '/tmp', members: [],
    lead: { name: 'lead1', sessionId: null }, manifest: { tag: 'tg1', rev: 0, summary: null, sessions: [] } };
  const memo = new Map([[PID, rec]]);
  const copy = (x) => JSON.parse(JSON.stringify(x));
  const n = { notify: 0, writes: 0, reads: 0, onRead: null };
  const fns = lifted(['detectManifest', 'detectRosterChange', 'leadTurnText', 'judgedAgain'], {
    projectsLib, log: () => { }, jsonCopy: copy, projectsById: () => memo,
    readSessionState: () => ({ transcript: file }), findTranscriptFile: () => null,
    readTranscriptTailAsync: async (...a) => { n.reads++; if (n.onRead) n.onRead(); return transcript.readTranscriptTailAsync(...a); },
    readTranscript: transcript.readTranscript,
    updateProject: (id, fn) => {
      const cur = memo.get(id);
      if (!cur) return null;
      const next = copy(cur);
      fn(next);
      memo.set(id, next);
      n.writes++;
      return next;
    },
    notifyProposal: () => { n.notify++; }, notifyChange: () => { },
  });
  return { fns, memo, n, copy };
}

test('attack 3 (guard): two looks at one project while its lead is read slowly adopt the block once', async () => {
  const { fns, memo, n, copy } = projectFixture();
  const r = await slowly(() => Promise.all([fns.detectManifest(copy(memo.get(PID))), fns.detectManifest(copy(memo.get(PID)))]));
  offLoop(r, 'two manifest looks');
  assert.equal(n.notify, 1, 'the proposal is announced once');
  assert.equal(memo.get(PID).manifest.rev, 1, 'the block is adopted once');
  assert.equal(memo.get(PID).status, 'proposed');
  for (const p of r.value) assert.equal(p.manifest.rev, 1, 'each look answers the adopted record');
});

test('attack 3 (guard): a project deleted during its lead read is never written back; a record that moves on every read is judged at most twice', async () => {
  const a = projectFixture();
  const r = await slowly(() => {
    const p = a.fns.detectManifest(a.copy(a.memo.get(PID)));
    setTimeout(() => a.memo.delete(PID), 100);
    return p;
  });
  assert.equal(a.memo.has(PID), false, 'the deleted project came back');
  assert.equal(a.n.writes, 0);
  assert.equal(a.n.notify, 0);
  const b = projectFixture();
  b.n.onRead = () => b.memo.set(PID, b.copy(b.memo.get(PID)));   // a refresh replaces the record on every read
  assert.equal(await within(b.fns.detectManifest(b.copy(b.memo.get(PID))), 5000), 'settled');
  assert.ok(b.n.reads <= 2, `the lead was read ${b.n.reads} times`);
  assert.equal(b.n.writes, 0);
});

// ---------------------------------------------------------------- 4. the restart sweep
test('attack 4 (finding): a session made again while the sweep gate reads the old transcript is not judged idle by the old one', async () => {
  const T1 = onDisk('gate-old', jl([user(1, 'do it', sid(7)), assistant(2, 'done', sid(7))]));
  const T2 = onDisk('gate-new', jl([user(1, 'a', sid(8)), assistant(2, 'b', sid(8)), user(3, 'a person typed this', sid(8))]));
  let cur = { transcript: T1, sessionId: sid(7), state: 'idle' };
  const fns = lifted(['checkGates', 'transcriptPath', 'transcriptBoundary', 'transcriptBoundaryAsync', 'transcriptTail', 'transcriptTailAsync'], {
    typing, log: () => { }, readSessionState: () => cur,
    run: async () => ({ err: new Error('no pane here'), stdout: '' }), startupGate: async () => false, sideLib: {},
  }, ['TAIL_WIDEN_CAP_BYTES']);
  assert.equal(fns.transcriptBoundary(T1).idle, true, 'the old run ended its turn');
  assert.equal(fns.transcriptBoundary(T2).idle, false, 'the new run is mid-turn');
  const r = await slowly(() => {
    const p = fns.checkGates('g1');
    // Resumed under the same name; the hook has not written `running` yet.
    setTimeout(() => { cur = { transcript: T2, sessionId: sid(8), state: 'idle' }; }, 100);
    return p;
  });
  const gate = r.value;
  assert.equal(gate.sessionState.transcript, T2, 'the gate hands the sweep the session as it is now');
  assert.notEqual(gate.idle, true,
    `the gate says idle from ${path.basename(gate.transcript)} while the session now runs ${path.basename(T2)}, mid-turn`);
});

// ---------------------------------------------------------------- 5. errors
const SID9 = sid(9);
function faulty(code, matcher) {
  const err = () => Object.assign(new Error(`${code}: injected`), { code });
  const held = { open: fs.promises.open, openSync: fs.openSync, readSync: fs.readSync };
  const fds = new Set();
  fs.promises.open = async (p, ...a) => {
    if (code === 'EACCES' && matcher.test(String(p))) throw err();
    const fh = await held.open(p, ...a);
    if (code === 'EIO' && matcher.test(String(p))) { fh.read = async () => { throw err(); }; fh.readFile = async () => { throw err(); }; }
    return fh;
  };
  fs.openSync = (p, ...a) => {
    if (code === 'EACCES' && matcher.test(String(p))) throw err();
    const fd = held.openSync(p, ...a);
    if (code === 'EIO' && matcher.test(String(p))) fds.add(fd);
    return fd;
  };
  fs.readSync = (fd, ...a) => { if (fds.has(fd)) throw err(); return held.readSync(fd, ...a); };
  return () => {
    fs.openSync = held.openSync;
    fs.readSync = held.readSync;
    fs.promises.open = held.open;
  };
}
/** fn()'s value, or { threw: code } — the synchronous answer, as a caller that caught would see it. */
const caught = (fn) => { try { return fn(); } catch (e) { return { threw: e.code || String(e) }; } };
const syncLeadText = (file) => {
  try {
    const t = transcript.readTranscript(file, { limit: 40 });
    return (t.events || []).filter((e) => e.kind === 'assistant' && !e.sidechain && typeof e.text === 'string').map((e) => e.text).join('\n');
  } catch { return ''; }
};

test('attack 5 (guard): ENOENT, EACCES and EIO at a transcript during each read are answered as the synchronous path answered', async () => {
  for (const code of ['ENOENT', 'EACCES', 'EIO']) {
    const name = `err-${code.toLowerCase()}`;
    const file = path.join(DISK, `${name}.jsonl`);
    if (code !== 'ENOENT') fs.writeFileSync(file, jl([user(1, 'a', SID9), assistant(2, 'b', SID9), table(3, MD)]));
    record(name, SID9, file);
    const ctx = lifted(CONTEXT_FNS, CONTEXT_STUBS, ['contextCache', 'contextLooks']);
    const gate = lifted(['transcriptBoundary', 'transcriptBoundaryAsync', 'transcriptTail', 'transcriptTailAsync'], { typing }, ['TAIL_WIDEN_CAP_BYTES']);
    const memo = new Map([[PID, { id: PID, lead: { name: 'lead1', sessionId: null } }]]);
    const lead = lifted(['leadTurnText'], {
      readSessionState: () => ({ transcript: file }), findTranscriptFile: () => null, projectsById: () => memo,
      readTranscriptTailAsync: transcript.readTranscriptTailAsync,
    });
    const restore = code === 'ENOENT' ? () => { } : faulty(code, new RegExp(`${name}\\.jsonl$`));
    try {
      // The synchronous answers over the same fault.
      let syncTable;
      try {
        const size = fs.statSync(file).size;
        const from = contextusage.coldStart(size);
        const s = contextusage.scanForward(file, from, size, { aligned: from === 0 });
        syncTable = { breakdown: s.record ? contextusage.breakdownFromRecord(s.record) : null, threw: false };
      } catch (e) { syncTable = { breakdown: null, threw: e.code !== 'ENOENT' }; }
      const syncRow = syncTable.threw
        ? statuslineLib.statusFor(STATE, name, { sessionId: SID9, windowFor: () => { throw new Error('the look failed'); } })
        : statusOver(name, SID9, { breakdown: syncTable.breakdown, from: syncTable.breakdown ? file : null, file });
      const syncGate = caught(() => gate.transcriptBoundary(file));
      const syncLead = syncLeadText(file);

      const p = ctx.liveStatusFor(name, { transcript: file, sessionId: SID9 });
      assert.equal(await within(p, 3000), 'settled', `${code}: the row look settles`);
      assert.deepEqual((await p).context, syncRow.context, `${code}: the row`);
      if (syncTable.threw) {
        await assert.rejects(ctx.contextBreakdownFor(name, { transcript: file }), `${code}: GET /context fails as the synchronous look threw`);
      } else {
        assert.deepEqual(await ctx.contextBreakdownFor(name, { transcript: file }), syncTable.breakdown, `${code}: GET /context`);
      }
      const asyncGate = await gate.transcriptBoundaryAsync(file).catch((e) => ({ threw: e.code || String(e) }));
      assert.deepEqual(asyncGate, syncGate, `${code}: the sweep gate`);
      assert.equal(await lead.leadTurnText({ id: PID, lead: { name: 'lead1', sessionId: null } }), syncLead, `${code}: the manifest look`);
    } finally { restore(); }
  }
});

test('attack 5 (finding): a FIFO at a transcript path: the /context look and the sweep gate settle and leave nothing pending', async () => {
  const fifoA = path.join(DISK, 'fifo-context.jsonl');
  const fifoB = path.join(DISK, 'fifo-gate.jsonl');
  execFileSync('mkfifo', [fifoA, fifoB]);
  const ctx = lifted(['contextBreakdownFor', 'contextLook'], { contextusage }, ['contextCache', 'contextLooks']);
  const gate = lifted(['transcriptBoundaryAsync', 'transcriptTailAsync'], { typing }, ['TAIL_WIDEN_CAP_BYTES']);
  const pA = ctx.contextBreakdownFor('f1', { transcript: fifoA });
  const pB = gate.transcriptBoundaryAsync(fifoB);
  // The name made again over an ordinary transcript: its look must not wait on the FIFO's.
  const plain = onDisk('fifo-after', jl([user(1, 'a'), assistant(2, 'b'), table(3, MD)]));
  const pC = ctx.contextBreakdownFor('f1', { transcript: plain });
  try {
    const [a, b, c] = await Promise.all([within(pA, 1500), within(pB, 1500), within(pC, 1500)]);
    assert.deepEqual([c, a, b], ['settled', 'settled', 'settled'],
      'still waiting after 1.5 s: [a later look of the same name on an ordinary transcript, the /context look on the FIFO, the sweep gate on a FIFO]');
  } finally {
    // A writer that comes and goes lets a blocked open return, so the test leaves no thread waiting.
    for (const f of [fifoA, fifoB]) {
      try { fs.closeSync(fs.openSync(f, fs.constants.O_WRONLY | fs.constants.O_NONBLOCK)); } catch { /* no reader */ }
    }
    await Promise.all([within(pA, 3000), within(pB, 3000), within(pC, 3000)]);
  }
});

test('attack 5 (guard): a 4 MB+ transcript is judged by the sweep gate as the synchronous read judges it', async () => {
  const many = [];
  for (let i = 0; i < 1100; i++) many.push(snapshot(i));
  const file = onDisk('gate-big', jl([user(1, 'a'), assistant(2, 'b'), ...many]));
  assert.ok(fs.statSync(file).size > 4 * 1024 * 1024);
  const gate = lifted(['transcriptBoundary', 'transcriptBoundaryAsync', 'transcriptTail', 'transcriptTailAsync'], { typing }, ['TAIL_WIDEN_CAP_BYTES']);
  const r = await slowly(() => gate.transcriptBoundaryAsync(file), 100);
  offLoop(r, 'the gate over 4 MB');
  assert.deepEqual(r.value, gate.transcriptBoundary(file));
});

test('attack 5 (guard): no unhandled rejection anywhere in this file', () => {
  assert.deepEqual(unhandled.map((e) => String(e && e.stack ? e.stack : e)), []);
});
