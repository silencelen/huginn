'use strict';
// Train L: the synchronous transcript reads left on the main thread after appd 3.30.4.
// A main-thread sampler saw the daemon held ~2.6 s in pread64 on a transcript while the app
// opened a session; a slowed-disk run of a test daemon named the routes that read on the
// loop then (GET /transcript/index: personIndex's scan; GET /suggestions: suggestionsFor's
// readTranscript) and the pump's human scan, which read on the loop at every 400 ms pass.
//
// Each site runs with the slow-disk preload (state-offloop-slowdisk.js) loaded IN THIS
// PROCESS, slowing only `.jsonl` files under a scratch folder: a synchronous fs call on one
// waits SLOW_MS in Atomics.wait (the loop held, a `sync` line logged), an fs.promises call
// waits on a timer (the loop free). A 10 ms ticker's longest gap says which. Answers are
// compared with the synchronous reads' over the same bytes. A scan whose read has not come
// back answers "unknown", and the pump types nothing on it.

const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
require('./no-owner-contact');
require('./tmux-cleanup');

const ROOT = fs.mkdtempSync(path.join(os.tmpdir(), `transcript-reads-${process.pid}-`));
const DISK = path.join(ROOT, 'disk');
const CLAUDE = path.join(ROOT, 'claude');
fs.mkdirSync(DISK);
fs.mkdirSync(CLAUDE);
const GATE = path.join(ROOT, 'slow.gate');
const LOG = path.join(ROOT, 'slow.log');
const SLOW_MS = 800;
const HELD_MS = 400;
Object.assign(process.env, {
  HUGINN_USAGE_CCUSAGE: '0', HUGINN_APPD_CLAUDE_DIR: CLAUDE,
  SLOWDISK_ROOT: DISK, SLOWDISK_GATE: GATE, SLOWDISK_LOG: LOG, SLOWDISK_MS: String(SLOW_MS), SLOWDISK_ONLY: '\\.jsonl$',
});
require('./state-offloop-slowdisk');

const { SRC, piece, lift } = require('./appd-lift');
const transcript = require('../lib/transcript');
const personindex = require('../lib/personindex');
const typing = require('../lib/typing');

after(() => { fs.rmSync(ROOT, { recursive: true, force: true }); });

const defined = (name) => [`\nfunction ${name}(`, `\nasync function ${name}(`, `\nconst ${name} = `].some((h) => SRC.includes(h));
const lifted = (names, stubs) => lift(names.filter(defined), { fs, ...stubs }, { constants: [] }).fns;
const wait = (ms) => new Promise((ok) => setTimeout(ok, ms));

/** fn() with the slow disk armed (`ms`): its value, the 10 ms ticker's longest gap, the `sync` lines logged. */
async function slowly(fn, ms = SLOW_MS) {
  const logged = () => { try { return fs.readFileSync(LOG, 'utf8'); } catch { return ''; } };
  const from = logged().length;
  // Armed before the clock begins, and disarmed after it has ended: both wait for the real disk.
  fs.writeFileSync(GATE, String(ms));
  let last = Date.now();
  let gap = 0;
  const tick = setInterval(() => { const t = Date.now(); gap = Math.max(gap, t - last); last = t; }, 10);
  let value;
  try { value = await fn(); } finally {
    gap = Math.max(gap, Date.now() - last);
    clearInterval(tick);
    fs.rmSync(GATE, { force: true });
  }
  return { value, gap, sync: logged().slice(from).split('\n').filter((l) => l.startsWith('sync ')) };
}
function offLoop(r, what) {
  assert.deepEqual(r.sync, [], `${what}: a synchronous read of a transcript on the loop`);
  assert.ok(r.gap < HELD_MS, `${what}: the loop was held ${r.gap} ms`);
}

// ---------------------------------------------------------------- fixtures
const SID = '0e1a0000-0000-4000-8000-0000000000c1';
const ts = (i) => new Date(Date.UTC(2026, 11, 1, 1, 0, 0) + i * 1000).toISOString();
const human = (i, text) => ({ type: 'user', uuid: `h${i}`, timestamp: ts(i), sessionId: SID, origin: { kind: 'human' },
  promptSource: 'typed', message: { role: 'user', content: text } });
const assistant = (i, text) => ({ type: 'assistant', uuid: `a${i}`, timestamp: ts(i), sessionId: SID, requestId: `r${i}`,
  message: { id: `m${i}`, role: 'assistant', model: 'claude-opus-4-1', content: [{ type: 'text', text }], stop_reason: 'end_turn',
    usage: { input_tokens: 10, output_tokens: 5, cache_creation_input_tokens: 0, cache_read_input_tokens: 0 } } });
const snapshot = (i) => ({ type: 'file-history-snapshot', messageId: `s${i}`, snapshot: { trackedFileBackups: {}, pad: 'p'.repeat(4096) }, isSnapshotUpdate: false });
const jl = (recs) => recs.map((r) => `${JSON.stringify(r)}\n`).join('');
const onDisk = (name, text) => { const f = path.join(DISK, `${name}.jsonl`); fs.writeFileSync(f, text); return f; };
const history = (n) => { const r = []; for (let i = 0; i < n; i++) r.push(human(2 * i, `q${i} ${'x'.repeat(1500)}`), assistant(2 * i + 1, `a${i} ${'y'.repeat(1500)}`)); return r; };

const scanStubs = (extra = {}) => ({ typing, BG_SCAN_STUCK_MS: 5000, ownPromptTest: () => null, transcriptPath: () => null, ...extra });
const SCAN_NAMES = ['humanSpokeSince', 'scanOffLoop', 'transcriptSliceAsync', 'transcriptSlice'];

// ---------------------------------------------------------------- the pump's human scan
test('the human rule reads off the loop, and answers what the synchronous scan answers for the same bytes', async () => {
  const fns = lifted(SCAN_NAMES, scanStubs());
  const base = jl(history(200));
  const cases = {
    humanAfter: base + jl([assistant(900, 'done'), human(901, 'stop, wait for me')]),
    nothingAfter: base + jl([assistant(900, 'done'), snapshot(1)]),
    partialLine: `${base}${jl([assistant(900, 'done')])}{"type":"user","origin":{"kind":"hu`,
    bigAppend: base + jl(history(400).slice(0, 700)) + jl([human(999, 'late')]),
  };
  const answers = [];
  for (const [name, text] of Object.entries(cases)) {
    const file = onDisk(`human-${name}`, text);
    const entry = { automated: true, transcript: file, transcriptAt: Buffer.byteLength(base) };
    const r = await slowly(() => fns.humanSpokeSince(entry, 's1'));
    offLoop(r, `humanSpokeSince ${name}`);
    const want = typing.scanForHuman({ at: Buffer.byteLength(base) }, (at, max) => fns.transcriptSlice(file, at, max),
      typing.HUMAN_SCAN_MAX_BYTES, { ours: null });
    assert.equal(r.value, want, name);
    answers.push(want);
  }
  assert.ok(answers.includes(true) && answers.includes(false), 'the cases cover both answers');
  // A path re-resolved for an entry queued before its transcript existed is read from byte 0.
  const file = onDisk('human-resolved', jl([human(1, 'hello'), assistant(2, 'hi')]));
  const late = lifted(SCAN_NAMES, scanStubs({ transcriptPath: () => file }));
  const r = await slowly(() => late.humanSpokeSince({ automated: true, transcript: null, transcriptAt: null }, 's1'));
  offLoop(r, 'humanSpokeSince re-resolved');
  assert.equal(r.value, typing.scanForHuman({ at: 0 }, (at, max) => late.transcriptSlice(file, at, max), typing.HUMAN_SCAN_MAX_BYTES, { ours: null }));
});

test('a human scan whose read has not come back answers unread, and a second ask waits on the same read', async () => {
  const fns = lifted(SCAN_NAMES, scanStubs({ BG_SCAN_STUCK_MS: 300 }));
  assert.equal(typeof fns.scanOffLoop, 'function', 'the scans have an off-loop reader');
  const base = jl(history(20));
  const file = onDisk('human-stuck', base + jl([human(500, 'it is me')]));
  let opens = 0;
  const realOpen = fs.promises.open;
  fs.promises.open = function open(p, ...a) { if (String(p) === file) opens++; return realOpen.call(this, p, ...a); };
  try {
    const entry = { automated: true, transcript: file, transcriptAt: Buffer.byteLength(base) };
    const r1 = await slowly(() => fns.humanSpokeSince(entry, 's1'), 1500);
    offLoop(r1, 'a stuck read');
    assert.equal(r1.value, 'unread', 'no read back in time: unknown, never "nobody spoke"');
    const r2 = await fns.humanSpokeSince(entry, 's1');
    assert.equal(r2, 'unread');
    assert.equal(opens, 1, 'one read per scan at a time: the second ask waited on the first read');
    await wait(1400);
    assert.equal(await fns.humanSpokeSince(entry, 's1'), true, 'once the read is back, the human is seen');
  } finally { fs.promises.open = realOpen; }
});

test('the pump asks the human rule before its gate, decides on the gate read after it, and holds on an unread scan', () => {
  const pump = piece('pumpQueue');
  const ask = pump.indexOf('await humanSpokeSince(entry, name)');
  assert.ok(ask > 0 && ask < pump.indexOf('await checkGates(name)'), 'the read is awaited before the gate is read');
  assert.match(pump, /humanSpoke: humanSaid === true,/);
  assert.doesNotMatch(pump, /humanSpoke: entry\.automated \? humanSpokeSince\(/, 'no scan between the gate and the paste');
  const hold = /if \(humanSaid === 'unread'\) \{([\s\S]*?)\n {6}\}/.exec(pump);
  assert.ok(hold && /\n\s*return;/.test(hold[1]), 'an unread scan holds the pass: nothing typed');
  assert.ok(pump.indexOf("humanSaid === 'unread'") < pump.indexOf('typing.releaseDecision('), 'held before any release is decided');
  for (const fn of ['humanSpokeSince', 'deliveryShownUp']) assert.doesNotMatch(piece(fn), /\btranscriptSlice\(/, `${fn} reads off the loop`);
});

// ---------------------------------------------------------------- the delivery scan
test('the delivery scan reads off the loop; an unread scan neither settles nor lets the wait lapse', async () => {
  const unseenDelivery = new Map();
  const fns = lifted(['deliveryShownUp', 'scanOffLoop', 'transcriptSliceAsync', 'transcriptSlice'],
    { typing, BG_SCAN_STUCK_MS: 300, unseenDelivery, log: () => { } });
  const base = jl(history(20));
  const file = onDisk('delivery', base + jl([snapshot(7)]));
  const old = Date.now() - 60_000;   // long past DELIVERY_SHOW_MAX_MS: the synchronous scan lapses at once
  unseenDelivery.set('s2', { file, cursor: { at: Buffer.byteLength(base) }, at: old, doneAt: old });
  const r = await slowly(async () => [fns.deliveryShownUp('s2', file, null), await wait(500), fns.deliveryShownUp('s2', file, null)], 1500);
  offLoop(r, 'deliveryShownUp');
  assert.deepEqual([r.value[0], r.value[2]], [false, false], 'held while its read is out');
  assert.ok(unseenDelivery.has('s2'), 'the mark did not lapse on an unread scan');
  await wait(1300);
  fns.deliveryShownUp('s2', file, null);   // asks again: the read set aside is scanned, then the window read afresh
  await wait(100);
  assert.equal(fns.deliveryShownUp('s2', file, null), true, 'a read that came back with nothing: the wait lapses, as before');
  // A turn start after the mark settles it: not on the pass that takes the answer, but on the next.
  fs.appendFileSync(file, jl([human(600, 'the delivered prompt')]));
  unseenDelivery.set('s2', { file, cursor: { at: Buffer.byteLength(base) }, at: Date.now(), doneAt: Date.now() });
  assert.equal(fns.deliveryShownUp('s2', file, null), false);
  await wait(100);
  assert.equal(fns.deliveryShownUp('s2', file, null), false, 'settled on this pass: the gate read before the scan');
  assert.equal(unseenDelivery.has('s2'), false);
  assert.equal(fns.deliveryShownUp('s2', file, null), true);
  assert.equal(typing.scanForTurnStart({ at: Buffer.byteLength(base) }, (at, max) => fns.transcriptSlice(file, at, max)), true,
    'the synchronous scan says the same of these bytes');
});

// ---------------------------------------------------------------- the routes of 13:33
test('GET /transcript/index: personIndex stats and scans off the loop, one scan per file', async () => {
  const file = onDisk('index', jl(history(1500)));
  assert.ok(fs.statSync(file).size > 4 * 1024 * 1024);
  let opens = 0;
  const realOpen = fs.promises.open;
  fs.promises.open = function open(p, ...a) { if (String(p) === file) opens++; return realOpen.call(this, p, ...a); };
  try {
    const r = await slowly(() => Promise.all([personindex.personIndex(file), personindex.personIndex(file)]));
    offLoop(r, 'personIndex');
    assert.strictEqual(r.value[0], r.value[1], 'callers at once share one scan');
    assert.equal(r.value[0].size, fs.statSync(file).size, 'the scan read the whole file, to its last whole record');
    assert.ok(opens <= 1, 'one scan opened the file');
  } finally { fs.promises.open = realOpen; }
});

test('GET /suggestions: suggestionsFor reads the transcript off the loop, with readTranscript\'s events', async () => {
  const file = onDisk('suggest', jl(history(300)));
  let seen = null;
  const fns = lifted(['suggestionsFor'], {
    suggestCache: new Map(), readTranscript: transcript.readTranscript, readTranscriptTailAsync: transcript.readTranscriptTailAsync,
    suggestionContext: (events) => { seen = events; return null; }, log: () => { },
  });
  const r = await slowly(() => fns.suggestionsFor(SID, file));
  offLoop(r, 'suggestionsFor');
  assert.equal(r.value.reason, 'nothing to react to');
  assert.deepEqual(seen, transcript.readTranscript(file, { limit: 60 }).events);
});
