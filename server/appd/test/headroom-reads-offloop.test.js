'use strict';
// Train M, M1: the usage check's transcript reads, off the event loop.
//
// The headroom tick read every live session's transcript ON the loop: readSessionModel (a
// readTranscript of 24 events, then a 256 KB and a 32 KB tail) and noteStall's 64 KB tail, per
// session, per tick; the ten-second resume poll, resumeSession, ladderUnlessStalled and
// applyLadder (the size before `s`, the switch record after it) read the same way. On a disk
// that waits, each open waited with the whole daemon.
//
// The attack list (the order's numbers):
//   1. the loop stays free over a tick's reads on a slow disk (the slow-disk preload, as
//      loop-reads-offloop.test.js), and the tick and the poll make no synchronous transcript read;
//   2. a read that never returns is UNKNOWN: nothing is noted, typed or recorded for that session,
//      the other sessions are still read, one journal line;
//   3. the same answers as the synchronous reads for the same bytes;
//   4. at most 4 reads out at once; a second pass during the first starts no second read of a session;
//   5. a session renamed, ended or restarted while its read is out gets nothing from that read;
//   6. each converted caller acts as before on a normal read and holds on an unread.
//
// The daemon's pieces are lifted from huginn-appd.js (appd-lift.js). A piece the source does not
// define is left out of the lift, so this file also runs against the code before the change and
// goes red there. Scratch folders only; no daemon, no tmux, no real Claude dir.

const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
require('./no-owner-contact');
require('./tmux-cleanup');

const ROOT = fs.mkdtempSync(path.join(os.tmpdir(), `headroom-reads-${process.pid}-`));
const DISK = path.join(ROOT, 'disk');     // the slowed folder (test 1 arms it)
const CLAUDE = path.join(ROOT, 'claude');
fs.mkdirSync(DISK);
fs.mkdirSync(CLAUDE);
const GATE = path.join(ROOT, 'slow.gate');
const SLOW_MS = 600;
const HELD_MS = 400;   // a ticker gap this long: the loop was held
Object.assign(process.env, {
  HUGINN_USAGE_CCUSAGE: '0', HUGINN_APPD_CLAUDE_DIR: CLAUDE,
  SLOWDISK_ROOT: DISK, SLOWDISK_GATE: GATE, SLOWDISK_MS: String(SLOW_MS), SLOWDISK_ONLY: '\\.jsonl$',
});
require('./state-offloop-slowdisk');

// The libraries after the preload: every fs call they make is the slowed one.
const { SRC, piece, lift } = require('./appd-lift');
const transcript = require('../lib/transcript');
const headroomLib = require('../lib/headroom');
const resumeLib = require('../lib/resume');
const paneLib = require('../lib/pane');

after(() => { fs.rmSync(ROOT, { recursive: true, force: true }); });

const defined = (name) => [`\nfunction ${name}(`, `\nasync function ${name}(`].some((h) => SRC.includes(h));
const sleep = (ms) => new Promise((ok) => setTimeout(ok, ms));

// ---- transcripts ---------------------------------------------------------------------------
let clock = Date.parse('2026-11-02T10:00:00Z');
const at = () => new Date(clock += 1000).toISOString();
const reply = (model, text = 'done') => ({ type: 'assistant', message: { role: 'assistant', model, content: [{ type: 'text', text }] }, timestamp: at() });
const user = (text) => ({ type: 'user', message: { role: 'user', content: text }, timestamp: at() });
const command = (args) => user(`<command-name>/model</command-name>\n<command-message>model</command-message>\n<command-args>${args}</command-args>`);
const stdout = (text) => user(`<local-command-stdout>${text}</local-command-stdout>`);
const consent = () => ({ type: 'system', subtype: 'model_consent_fallback', choice: 'switch', toModel: 'claude-opus-5', persisted_as_default: true, timestamp: at() });
const limit429 = () => ({
  type: 'assistant', isApiErrorMessage: true, apiErrorStatus: 429, timestamp: at(),
  message: { role: 'assistant', model: '<synthetic>', content: [{ type: 'text', text: "You're out of usage credits. Run /usage-credits to keep using Fable 5.1 or /model to switch models." }] },
});
// Notes whose two-byte characters put every byte window (32, 64, 256 KB) mid-character somewhere.
const notes = (n, bytes) => Array.from({ length: n }, (_, i) => user(`note ${i} ${'é'.repeat(bytes >> 1)}`));
const FABLE = 'claude-fable-5-1';

function write(name, records) {
  const file = path.join(DISK, `${name}.jsonl`);
  fs.writeFileSync(file, records.length ? `${records.map((r) => JSON.stringify(r)).join('\n')}\n` : '');
  return file;
}

// ---- the lifted daemon ---------------------------------------------------------------------
const PIECES = ['headroomRead', 'headroomSessionTail', 'transcriptSliceAsync', 'transcriptPath', 'transcriptTail',
  'tailRecords', 'readSessionModel', 'lastModelRecord', 'localCommandOutput', 'noteStall', 'resumeSession',
  'ladderUnlessStalled', 'ladderSwitchRecorded'];

/**
 * The pieces over a fresh context: `setAside` is BG_SCAN_STUCK_MS there; readTranscriptTailAsync
 * never answers for a file in `never`, waits `delay(file)` first, and reports each start and end
 * to `seen(file, +1 | -1)`. `syncFs` is the fs the lifted pieces see (test 1's tripwires).
 */
function daemon({ setAside = 5000, never = new Set(), delay = null, seen = null, syncFs = fs } = {}) {
  const out = { logs: [], typed: [], queued: [], pushes: [], states: {}, stallUndecided: new WeakSet() };
  const tailAsync = async (file, st, opts) => {
    if (seen) seen(file, +1);
    if (never.has(file)) return new Promise(() => { });
    try {
      if (delay) await sleep(delay(file));
      return await transcript.readTranscriptTailAsync(file, st, opts);
    } finally { if (seen) seen(file, -1); }
  };
  const { fns } = lift(PIECES.filter(defined), {
    fs: syncFs, path,
    readTranscript: transcript.readTranscript, readTranscriptTailAsync: tailAsync,
    headroomLib, paneLib, resumeLib, stateFileLib: { RETRY_AFTER_MS: setAside },
    readSessionState: (n) => out.states[n] || null,
    log: (...a) => out.logs.push(a.join(' ')),
    stallUndecided: out.stallUndecided, REGISTRY_UNREAD: Symbol('unread'),
    nativeRegistryEntry: async () => ({ sessionId: 'x', entrypoint: 'cli' }),
    loadRegistry: () => ({}), blankStall: () => ({ at: null }), windowWords: () => '5-hour', clockOf: () => 'soon',
    deliverPush: async (p) => { out.pushes.push(p); return { sent: true }; }, deliverTelegram: async () => null,
    GLYPH: { error: '!', ok: '+' },
    applyLadder: async (n, to) => { out.typed.push(`${n}:${to}`); return { ok: true, delivery: 'confirmed', to }; },
    enqueueSend: async (n) => { out.queued.push(n); return { delivered: true }; },
    settleResume: () => { }, loadSessionMeta: () => null, resetSeenFor: () => false,
    NATIVE_GRACE_MS: 0, RESUME_QUEUE_MAX_MS: 60_000,
  }, { constants: ['LADDER_FEEDBACK_RE', 'BG_SCAN_STUCK_MS'] });
  Object.assign(out, fns);
  /** A live session as listSessions answers it, on `file`. */
  out.session = (name, file, sid = `sid-${name}`) => {
    out.states[name] = { sessionId: sid, transcript: file };
    return { name, claudeSessionId: sid };
  };
  return out;
}

const NO_OFFLOOP = 'no off-loop read at this version (headroomSessionTail)';

/** fn() with a 10 ms ticker running: its value and the ticker's longest gap. */
async function loopHeld(fn) {
  let last = Date.now();
  let worst = 0;
  const t = setInterval(() => { const n = Date.now(); worst = Math.max(worst, n - last); last = n; }, 10);
  try {
    const value = await fn();
    worst = Math.max(worst, Date.now() - last);
    return { value, worst };
  } finally { clearInterval(t); }
}

/**
 * The reads one headroom tick makes for these sessions, as the source at hand makes them: the
 * off-loop reader asked for every session at once, or (before the change) readSessionModel and
 * noteStall's tailRecords, on the loop.
 */
async function tickReads(D, sessions) {
  if (!D.headroomSessionTail) {
    return sessions.map((s) => ({ model: D.readSessionModel(s.name), records: D.tailRecords(D.states[s.name].transcript) }));
  }
  const asked = sessions.map((s) => D.headroomSessionTail(s));
  const out = [];
  for (let i = 0; i < sessions.length; i++) {
    const read = await asked[i];
    out.push(read ? { model: D.readSessionModel(sessions[i].name, read), records: read.records } : null);
  }
  return out;
}

// ---- 1 -------------------------------------------------------------------------------------
test('1. the loop stays free: a tick over several sessions on a slow disk, and no synchronous transcript read in the tick or the poll', async () => {
  const D = daemon({ setAside: 30_000 });
  const sessions = ['a', 'b', 'c'].map((n) => D.session(n, write(`slow-${n}`, [user('hi'), reply(FABLE), command('opus'), reply('claude-opus-5')])));
  fs.writeFileSync(GATE, String(SLOW_MS));
  let held;
  try { held = await loopHeld(() => tickReads(D, sessions)); } finally { fs.rmSync(GATE, { force: true }); }
  assert.ok(held.worst < HELD_MS, `the loop was held ${held.worst} ms by the tick's transcript reads`);
  assert.deepEqual(held.value, sessions.map((s) => ({ model: D.readSessionModel(s.name), records: D.tailRecords(D.states[s.name].transcript) })),
    'and the answers are the synchronous reads\'');

  // The tick and the ten-second poll read through the off-loop reader only.
  const tick = piece('headroomTickInner');
  const poll = piece('resumeTick');
  assert.ok(tick.includes('headroomSessionTail('), NO_OFFLOOP);
  assert.doesNotMatch(tick, /readSessionModel\(s\.name\)/, 'the tick reads no model synchronously');
  assert.ok(poll.includes('headroomSessionTail('), 'the poll reads its tails off the loop');
  for (const [name, src] of [['headroomTickInner', tick], ['resumeTick', poll]]) {
    assert.doesNotMatch(src, /noteStall\(rec, s, settings, activeWindows, now\)/, `${name} hands noteStall the tail it read`);
  }

  // resumeSession and ladderUnlessStalled read no tail on the loop: by what they do, not by a grep
  // of their source that a renamed variable dodges. The daemon declares the reader at the top level,
  // so their branch for a lift without it never runs there; lifted with it, and with tripwires on
  // the synchronous fs calls, neither reads a transcript synchronously.
  assert.ok(SRC.includes('\nasync function headroomRead('), 'headroomRead is a top-level declaration');
  const sync = [];
  const tripFs = { ...fs };
  for (const call of ['openSync', 'readFileSync', 'statSync']) {
    tripFs[call] = (p, ...a) => {
      if (/\.jsonl$/.test(String(p))) sync.push(`${call} ${path.basename(String(p))}`);
      return fs[call](p, ...a);
    };
  }
  const T = daemon({ setAside: 30_000, syncFs: tripFs });
  T.session('mover', write('one-stalled', [user('go'), reply(FABLE), limit429()]));
  assert.match((await T.ladderUnlessStalled('mover', 'opus')).reason || '', /stalled on a usage limit/, 'the stall decides it');
  T.session('mover', write('one-calm', [user('go'), reply(FABLE)]));
  assert.equal((await T.ladderUnlessStalled('mover', 'opus')).ok, true, 'a calm session goes on to the move');
  assert.deepEqual(T.typed, ['mover:opus']);
  const sa = T.session('answered', write('one-answered', [user('go'), reply(FABLE), limit429(), user('carry on, please')]));
  const arec = { name: 'answered', stall: { at: Date.now() - 60_000, window: 'session', resetsAt: Date.now() - 1000 } };
  await T.resumeSession(arec, sa, headroomLib.defaults(), { now: Date.now(), activeWindows: {}, resetWindows: [] });
  assert.equal(arec.stall.how, 'human', 'resumeSession sees the person who answered');
  assert.deepEqual(sync, [], 'no synchronous transcript read in resumeSession or ladderUnlessStalled');
});

// ---- 2 -------------------------------------------------------------------------------------
test('2. unknown is not nothing: a read that never returns decides nothing for its session; the others are still read; one journal line', async () => {
  const files = {
    stuck: write('stuck', [user('go'), reply(FABLE), limit429()]),
    answered: write('answered', [user('go'), reply(FABLE), limit429(), user('carry on, please')]),
    ladder: write('ladder', [user('go'), reply(FABLE)]),
    ok1: write('ok1', [user('go'), reply(FABLE), command('opus'), reply('claude-opus-5')]),
    ok2: write('ok2', [user('go'), reply(FABLE)]),
  };
  const D = daemon({ setAside: 300, never: new Set([files.stuck, files.answered, files.ladder]) });
  assert.ok(D.headroomSessionTail, NO_OFFLOOP);
  const S = Object.fromEntries(Object.entries(files).map(([n, f]) => [n, D.session(n, f)]));
  const t0 = Date.now();
  const got = await Promise.all(Object.values(S).map((s) => D.headroomSessionTail(s)));
  const took = Date.now() - t0;
  const by = Object.fromEntries(Object.keys(S).map((n, i) => [n, got[i]]));
  assert.equal(by.stuck, null, 'a read that did not come back is unknown, not an empty tail');
  assert.equal(by.answered, null);
  assert.equal(by.ladder, null);
  assert.ok(by.ok1 && by.ok2, 'the other sessions are read');
  assert.equal(D.readSessionModel('ok1', by.ok1).model, 'claude-opus-5');
  assert.ok(took < 300 + 1500, `the others were held ${took} ms: past the set-aside`);

  // Two more ticks: no second read of the stuck transcript is begun, and the journal said it once.
  assert.equal(await D.headroomSessionTail(S.stuck), null);
  assert.equal(await D.headroomSessionTail(S.stuck), null);
  assert.equal(D.logs.filter((l) => l.includes('stuck')).length, 1, `one journal line: ${JSON.stringify(D.logs)}`);

  // The callers, on that unknown.
  const rec = { name: 'stuck', stall: { at: null } };
  await D.noteStall(rec, S.stuck, {}, {}, Date.now(), null);
  assert.equal(rec.stall.at, null, 'no stall noted');
  assert.equal(D.pushes.length, 0, 'nothing pushed');
  assert.ok(D.stallUndecided.has(rec), 'and applyResumes passes the session by this turn');
  const stalled = { name: 'answered', stall: { at: Date.now() - 60_000, window: 'session', resetsAt: Date.now() - 1000 } };
  const before = JSON.stringify(stalled);
  assert.equal(await D.resumeSession(stalled, S.answered, headroomLib.defaults(), { now: Date.now(), activeWindows: {}, resetWindows: [] }), null);
  assert.equal(JSON.stringify(stalled), before, 'no resume recorded');
  assert.deepEqual(D.queued, [], 'and none typed');
  const r = await D.ladderUnlessStalled('ladder', 'opus');
  assert.equal(r.ok, false, 'no ladder move on an unread transcript');
  assert.deepEqual(D.typed, [], 'nothing typed');
});

// ---- 3 -------------------------------------------------------------------------------------
test('3. the same answers as the synchronous reads, for the same bytes', async () => {
  const D = daemon();
  assert.ok(D.headroomSessionTail, NO_OFFLOOP);
  const fixtures = {
    command: [user('go'), reply(FABLE), command('opus'), stdout('Set model to `Opus 5` for this session only'), reply('claude-opus-5')],
    // The picker's switch, further back than readTranscript's 24 events.
    far: [user('go'), reply(FABLE), command(''), stdout('Set model to `Opus 5` for this session only'), ...notes(30, 3000)],
    consent: [user('go'), reply(FABLE), ...notes(12, 2000), consent(), reply('claude-opus-5')],
    stall: [user('go'), reply(FABLE), limit429()],
    // Past every window: 256 KB, 64 KB and 32 KB all start mid-record, some mid-character.
    big: [user('go'), reply(FABLE), command('sonnet'), ...notes(70, 5001), consent(), ...notes(3, 7777), limit429()],
    empty: [],
  };
  const sessions = Object.entries(fixtures).map(([n, recs]) => D.session(n, write(`same-${n}`, recs)));
  sessions.push(D.session('missing', path.join(DISK, 'missing.jsonl')));
  sessions.push({ ...D.session('none', null) });
  for (const s of sessions) {
    const file = D.states[s.name].transcript;
    const read = await D.headroomSessionTail(s);
    assert.ok(read, `${s.name}: read`);
    assert.deepEqual(D.readSessionModel(s.name, read), D.readSessionModel(s.name), `${s.name}: the model read`);
    assert.deepEqual(read.records, D.tailRecords(file), `${s.name}: the tail's records`);
  }
  const m = (n) => D.readSessionModel(n, null);
  assert.ok(m('command').humanSetModelAt, 'the fixtures say something: a /model');
  assert.equal(headroomLib.familyOf(m('far').model), 'opus', 'a switch further back than 24 events');
  assert.ok(m('consent').consent && m('big').consent, 'a consent fallback');
  assert.ok(D.tailRecords(D.states.stall.transcript).some((x) => x.apiErrorStatus === 429), 'a stall record');
});

// ---- 4 -------------------------------------------------------------------------------------
test('4. the bound: 20 sessions on slow reads, never more than 4 out; a second pass during the first starts no second read of a session', async () => {
  let out = 0;
  let most = 0;
  const per = new Map();
  let doubled = 0;
  const seen = (file, d) => {
    out += d;
    most = Math.max(most, out);
    const n = (per.get(file) || 0) + d;
    if (n > 1) doubled++;
    per.set(file, n);
  };
  const D = daemon({ setAside: 5000, delay: () => 60, seen });
  assert.ok(D.headroomSessionTail, NO_OFFLOOP);
  const sessions = Array.from({ length: 20 }, (_, i) => D.session(`s${i}`, write(`bound-${i}`, [user('go'), reply(FABLE)])));
  const first = sessions.map((s) => D.headroomSessionTail(s));
  await sleep(10);
  const second = sessions.map((s) => D.headroomSessionTail(s));
  const [a, b] = await Promise.all([Promise.all(first), Promise.all(second)]);
  assert.ok(most <= 4, `${most} reads were out at once`);
  assert.equal(doubled, 0, 'a session never had two reads out at once');
  assert.ok(a.every(Boolean) && b.every(Boolean), 'and every ask got a read begun after it');
});

// ---- 5 -------------------------------------------------------------------------------------
test('5. a session renamed, ended or restarted while its read is out gets nothing from that read', async () => {
  const D = daemon({ setAside: 5000, delay: () => 150 });
  assert.ok(D.headroomSessionTail, NO_OFFLOOP);
  const old = write('swap-old', [user('go'), reply(FABLE), limit429()]);
  const fresh = write('swap-new', [user('go'), reply(FABLE)]);
  const swaps = {
    restarted: (n) => { D.states[n] = { sessionId: `${n}-2`, transcript: fresh }; },
    cleared: (n) => { D.states[n] = { sessionId: D.states[n].sessionId, transcript: fresh }; },
    renamed: (n) => { D.states[`${n}-renamed`] = D.states[n]; delete D.states[n]; },
    ended: (n) => { delete D.states[n]; },
  };
  for (const [how, swap] of Object.entries(swaps)) {
    const s = D.session(how, old);
    const p = D.headroomSessionTail(s);
    await sleep(40);
    swap(how);
    assert.equal(await p, null, `${how}: nothing from the read`);
  }
  // The callers, through a swap.
  const s = D.session('resume', old);
  const rec = { name: 'resume', stall: { at: Date.now() - 60_000, window: 'session', resetsAt: Date.now() - 1000 } };
  const before = JSON.stringify(rec);
  const p = D.resumeSession(rec, s, headroomLib.defaults(), { now: Date.now(), activeWindows: {}, resetWindows: [] });
  await sleep(40);
  swaps.restarted('resume');
  assert.equal(await p, null);
  assert.equal(JSON.stringify(rec), before, 'no resume recorded');
  assert.deepEqual(D.queued, []);
  D.session('mover', fresh);
  const q = D.ladderUnlessStalled('mover', 'opus');
  await sleep(40);
  swaps.restarted('mover');
  assert.equal((await q).ok, false, 'no move on a read of the session before it');
  assert.deepEqual(D.typed, []);
});

// ---- 6 -------------------------------------------------------------------------------------
test('6. each converted caller acts as before on a normal read and holds on an unread', async () => {
  const stuck = write('six-stuck', [user('go'), reply(FABLE)]);
  const D = daemon({ setAside: 300, never: new Set([stuck]) });
  // noteStall: the 429 is noted (and pushed once) on the tail it is handed.
  const stalledFile = write('six-stall', [user('go'), reply(FABLE), limit429()]);
  const ss = D.session('stall', stalledFile);
  const rec = { name: 'stall', stall: { at: null } };
  const read = D.headroomSessionTail ? await D.headroomSessionTail(ss) : { records: D.tailRecords(stalledFile) };
  await D.noteStall(rec, ss, {}, {}, Date.now(), read.records);
  assert.ok(rec.stall.at, 'noteStall notes the stall');
  assert.equal(D.pushes.length, 1);
  // resumeSession: a person's answer after the 429 is seen.
  const sa = D.session('answered', write('six-answered', [user('go'), reply(FABLE), limit429(), user('carry on, please')]));
  const arec = { name: 'answered', stall: { at: Date.now() - 60_000, window: 'session', resetsAt: Date.now() - 1000 } };
  await D.resumeSession(arec, sa, headroomLib.defaults(), { now: Date.now(), activeWindows: {}, resetWindows: [] });
  assert.equal(arec.stall.how, 'human', 'resumeSession sees the person who answered');
  // ladderUnlessStalled: no move under a 429, a move otherwise.
  D.session('mover', stalledFile);
  assert.equal((await D.ladderUnlessStalled('mover', 'opus')).ok, false);
  assert.deepEqual(D.typed, [], 'no /model after the 429');
  D.session('mover', write('six-mover', [user('go'), reply(FABLE)]));
  assert.equal((await D.ladderUnlessStalled('mover', 'opus')).ok, true);
  assert.deepEqual(D.typed, ['mover:opus']);
  // ladderSwitchRecorded: Claude Code's record after `from`, read off the loop.
  const sw = write('six-switch', [user('go'), reply(FABLE)]);
  const from = fs.statSync(sw).size;
  fs.appendFileSync(sw, `${JSON.stringify(stdout('Set model to `Opus 5` for this session only'))}\n`);
  const said = D.ladderSwitchRecorded(sw, from, 'opus');
  assert.ok(said && typeof said.then === 'function', 'ladderSwitchRecorded answers off the loop');
  assert.equal(await said, true);
  assert.equal(await D.ladderSwitchRecorded(sw, fs.statSync(sw).size, 'opus'), false);

  // On an unread, each holds.
  assert.ok(D.headroomSessionTail, NO_OFFLOOP);
  const su = D.session('unread', stuck);
  const urec = { name: 'unread', stall: { at: null } };
  await D.noteStall(urec, su, {}, {}, Date.now(), null);
  assert.equal(urec.stall.at, null);
  assert.ok(D.stallUndecided.has(urec));
  D.session('mover', stuck);
  assert.equal((await D.ladderUnlessStalled('mover', 'opus')).ok, false);
  assert.deepEqual(D.typed, ['mover:opus'], 'no second move');
  // applyLadder: the size before `s` is read off the loop BEFORE its last look at the picker
  // (so that look is fresh), an unread one sets nothing, and the record after `s` is awaited.
  const ladder = piece('applyLadder');
  assert.doesNotMatch(ladder, /transcriptSize\(/, 'no synchronous size read');
  const sized = ladder.indexOf('headroomRead(');
  assert.ok(sized > 0 && sized < ladder.indexOf('const lastLook'), 'the size is read before the last look');
  assert.match(ladder, /await ladderSwitchRecorded\(/);
});
