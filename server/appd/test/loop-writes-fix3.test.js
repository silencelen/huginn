'use strict';
// Tests of the third piece on the every-tick writes (P10b, 2026-12-09), the
// two findings of loop-writes-check.test.js (FINDING 5 and 8):
//
//   fable-sessions  written again when the file on disk is not the one this
//                   process wrote last (its inode, size and mtime), not only
//                   when the list changed or the file went.
//   usage ledger    a stop waits for a ledger write in flight within the stop's
//                   ceiling (the writer's flush, the daemon's flushAtStop), and
//                   the ledger's load removes the `ledger.json.<pid>.tmp` files
//                   a stopped writer left: regular files of that exact name, in
//                   that folder only, never the file of a write in flight here.
//
// A GUARD test passes before the fix too and must keep passing.

const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { spawnSync } = require('node:child_process');
require('./no-owner-contact');
require('./tmux-cleanup');

const scratchDirs = [];
const scratch = (prefix) => { const d = fs.mkdtempSync(path.join(os.tmpdir(), prefix)); scratchDirs.push(d); return d; };
after(() => { for (const d of scratchDirs) fs.rmSync(d, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 }); });

/** Calls of fs[name] whose argument [argIndex] passes [match], while [fn] runs. */
async function counting(name, match, fn, { argIndex = 0 } = {}) {
  const real = fs[name];
  let n = 0;
  fs[name] = function spy(...a) { if (match(String(a[argIndex]))) n++; return real.apply(this, a); };
  try { await fn(); } finally { fs[name] = real; }
  return n;
}

// ---- fable-sessions -----------------------------------------------------------

test('fable-sessions: a list edited in place to another list of the same size (same inode, a later mtime) is written again by the next tick', () => {
  const s = require('../lib/sentinels');
  const dir = path.join(scratch('lwf-fable-'), 'headroom');
  const file = path.join(dir, 'fable-sessions');
  s.writeFableSessions(dir, ['sid-fable-1']);
  const was = fs.statSync(file);
  fs.writeFileSync(file, 'sid-fable-2\n'); // another writer, in place: the gate now binds the wrong session
  fs.utimesSync(file, was.atime, new Date(was.mtimeMs + 1000)); // a second later, as an edit would be
  const now = fs.statSync(file);
  assert.equal(now.ino, was.ino, 'the edit kept the inode');
  assert.equal(now.size, was.size, 'the edit kept the size');
  s.writeFableSessions(dir, ['sid-fable-1']);
  assert.equal(fs.readFileSync(file, 'utf8'), 'sid-fable-1\n', 'another writer\'s list outlived a tick with the same list');
});

test('fable-sessions: a list replaced by another file of the same size (renamed over it) is written again by the next tick', () => {
  const s = require('../lib/sentinels');
  const dir = path.join(scratch('lwf-fable-'), 'headroom');
  const file = path.join(dir, 'fable-sessions');
  s.writeFableSessions(dir, ['sid-fable-1', 'sid-fable-2']);
  const other = path.join(dir, 'other-writer');
  fs.writeFileSync(other, 'sid-fable-3\nsid-fable-4\n');
  fs.renameSync(other, file);
  s.writeFableSessions(dir, ['sid-fable-1', 'sid-fable-2']);
  assert.equal(fs.readFileSync(file, 'utf8'), 'sid-fable-1\nsid-fable-2\n');
  // And the tick after that, with the file as written, writes nothing.
  const n = fs.statSync(file).ino;
  s.writeFableSessions(dir, ['sid-fable-1', 'sid-fable-2']);
  assert.equal(fs.statSync(file).ino, n, 'a file as written was written again');
});

test('fable-sessions (GUARD): ticks with the same list and the file as written write nothing; a changed list is written at once; a file that went is written again', async () => {
  const s = require('../lib/sentinels');
  const dir = path.join(scratch('lwf-fable-'), 'headroom');
  const file = path.join(dir, 'fable-sessions');
  s.writeFableSessions(dir, ['sid-a', 'sid-b']);
  const quiet = await counting('renameSync', (p) => p === file, async () => {
    // The same list, now and then with a repeated id (dropped: the same lines).
    for (let i = 0; i < 20; i++) s.writeFableSessions(dir, i % 2 ? ['sid-a', 'sid-b', 'sid-a'] : ['sid-a', 'sid-b']);
  }, { argIndex: 1 });
  assert.equal(quiet, 0, `${quiet} writes for twenty ticks of the same list`);
  const moved = await counting('renameSync', (p) => p === file, async () => { s.writeFableSessions(dir, ['sid-a']); }, { argIndex: 1 });
  assert.equal(moved, 1);
  assert.equal(fs.readFileSync(file, 'utf8'), 'sid-a\n');
  fs.unlinkSync(file);
  s.writeFableSessions(dir, ['sid-a']);
  assert.equal(fs.readFileSync(file, 'utf8'), 'sid-a\n');
  // An empty list is a file with no lines, and it too is kept as written.
  s.writeFableSessions(dir, []);
  assert.equal(fs.readFileSync(file, 'utf8'), '');
  const still = await counting('renameSync', (p) => p === file, async () => { s.writeFableSessions(dir, []); }, { argIndex: 1 });
  assert.equal(still, 0);
});

// ---- headroom.json: a hand edit (lifted, as loop-writes-offloop lifts it) ------

const { lift: liftLadder } = require('./ladder-lift');
const stateFileLib = require('../lib/statefile');
const planLib = require('../lib/plan');
const headroomLib = require('../lib/headroom');

function headroomBox(dataDir, clock) {
  const lines = [];
  const FakeDate = class extends Date { static now() { return clock.now; } };
  const box = liftLadder(['hstate', 'saveHeadroomState', 'normalizeHeadroomState'], {
    fs, path, stateFileLib, sentinelsLib: require('../lib/sentinels'), keepAwakeLib: require('../lib/keepawake'),
    DATA_DIR: dataDir,
    HEADROOM_DIR: path.join(dataDir, 'headroom'),
    HEADROOM_STATE_FILE: path.join(dataDir, 'headroom.json'),
    log: (...a) => lines.push(a.join(' ')),
    Date: FakeDate,
  }, { extra: 'let headroomStateCache = null;' });
  // Written off the loop (lib/statefile saveSoon): each save is waited for until it is on disk.
  const file = path.join(dataDir, 'headroom.json');
  const saveHeadroomState = async (st) => { box.saveHeadroomState(st); assert.equal(await stateFileLib.landed(file), true, 'the save has not landed'); };
  return { hstate: box.hstate, saveHeadroomState, lines, file };
}

const usageBody = (frac) => ({
  limits: [
    { kind: 'session', group: 'session', percent: 17, severity: 'normal', resets_at: `2026-08-27T07:50:00.${frac}+00:00`, scope: null },
    { kind: 'weekly_all', group: 'weekly', percent: 50, severity: 'normal', resets_at: `2026-08-31T17:00:00.${frac}+00:00`, scope: null },
  ],
});

function stampTick(st, clock, windows) {
  st.accounts['acct-a'] = { email: null, readAt: clock.now, live: true, windows, red: { session: null, weekly_all: null, weekly_fable: null } };
  st.keepAwake = { ...st.keepAwake, why: 'a 5-hour window is already running', evaluatedAt: clock.now };
}

test('headroom.json (lifted, GUARD): a hand edit is overwritten by the next real change, and by the stamps within five minutes when nothing else changes', async () => {
  const dataDir = scratch('lwf-hr-');
  const clock = { now: Date.parse('2026-12-09T02:10:00Z') };
  const d = headroomBox(dataDir, clock);
  const st = d.hstate();
  const windows = headroomLib.windowsOf(planLib.normalizePlan(usageBody('296172')).limits);
  stampTick(st, clock, windows);
  await d.saveHeadroomState(st);
  fs.writeFileSync(d.file, '{"hand":"edit"}\n');
  st.sentinels.STOP = { account: 'acct-a', reason: 'weekly_all 99%' };
  clock.now += 20_000;
  stampTick(st, clock, windows);
  await d.saveHeadroomState(st);
  let disk = JSON.parse(fs.readFileSync(d.file, 'utf8'));
  assert.ok(!('hand' in disk), 'a hand edit outlived a real change');
  assert.deepEqual(disk.sentinels.STOP, { account: 'acct-a', reason: 'weekly_all 99%' });
  fs.writeFileSync(d.file, '{"hand":"edit"}\n');
  for (let i = 0; i < 16; i++) { clock.now += 20_000; stampTick(st, clock, windows); await d.saveHeadroomState(st); }
  disk = JSON.parse(fs.readFileSync(d.file, 'utf8'));
  assert.ok(!('hand' in disk), 'a hand edit outlived five minutes of ticks');
  assert.ok(clock.now - disk.accounts['acct-a'].readAt <= 5 * 60_000);
});

// ---- the usage ledger: load removes what a stopped writer left ---------------

test('usage ledger: load removes the ledger.json.<pid>.tmp files stopped writers left (this pid too, with no write in flight), with or without a ledger, and nothing else', () => {
  const ul = require('../lib/usageledger');
  const root = scratch('lwf-usage-');
  const dir = path.join(root, 'usage');
  const file = path.join(dir, 'ledger.json');
  fs.mkdirSync(path.join(dir, 'sub'), { recursive: true });
  fs.mkdirSync(path.join(root, 'outside'));
  const l = ul.emptyLedger();
  l.files['/t/a.jsonl'] = { size: 1 };
  fs.writeFileSync(file, JSON.stringify(l));
  const strays = ['ledger.json.4242.tmp', 'ledger.json.1.tmp', `ledger.json.${process.pid}.tmp`];
  for (const n of strays) fs.writeFileSync(path.join(dir, n), '{"v":1,"days":{},"fi');
  const keep = ['ledger.json.tmp', 'ledger.json.abc.tmp', 'ledger.json..tmp', 'ledger.json.12.tmp.bak', 'xledger.json.12.tmp',
    'other.json.12.tmp', 'ccusage-2026-12-06.json', 'correlation-attempts.json.tmp'];
  for (const n of keep) fs.writeFileSync(path.join(dir, n), 'x');
  fs.writeFileSync(path.join(dir, 'sub', 'ledger.json.775.tmp'), 'x'); // another folder
  fs.mkdirSync(path.join(dir, 'ledger.json.776.tmp')); // a folder of that name
  const target = path.join(root, 'outside', 'ledger.json.778.tmp');
  fs.writeFileSync(target, 'not ours');
  fs.symlinkSync(target, path.join(dir, 'ledger.json.777.tmp')); // a link of that name

  assert.deepEqual(ul.load(file).files, { '/t/a.jsonl': { size: 1 } }, 'the ledger reads as before');
  const left = fs.readdirSync(dir).sort();
  for (const n of strays) assert.ok(!left.includes(n), `${n} was left`);
  for (const n of keep) assert.ok(left.includes(n), `${n} was removed`);
  assert.ok(fs.existsSync(path.join(dir, 'sub', 'ledger.json.775.tmp')), 'a file in another folder was removed');
  assert.ok(fs.statSync(path.join(dir, 'ledger.json.776.tmp')).isDirectory(), 'a folder of that name was removed');
  assert.ok(fs.lstatSync(path.join(dir, 'ledger.json.777.tmp')).isSymbolicLink(), 'a link of that name was removed');
  assert.equal(fs.readFileSync(target, 'utf8'), 'not ours', 'the link was followed');
  assert.ok(left.includes('ledger.json'));

  // The first write of all stopped: a leftover and no ledger yet. A corrupt ledger too.
  const dir2 = path.join(root, 'usage2');
  fs.mkdirSync(dir2);
  fs.writeFileSync(path.join(dir2, 'ledger.json.99.tmp'), '{"v":1');
  assert.deepEqual(ul.load(path.join(dir2, 'ledger.json')), ul.emptyLedger());
  assert.deepEqual(fs.readdirSync(dir2), []);
  fs.writeFileSync(path.join(dir2, 'ledger.json'), '{"v":1,"da');
  fs.writeFileSync(path.join(dir2, 'ledger.json.98.tmp'), '{"v":1');
  assert.deepEqual(ul.load(path.join(dir2, 'ledger.json')), ul.emptyLedger());
  assert.deepEqual(fs.readdirSync(dir2), ['ledger.json']);
  // No folder at all: an empty ledger, nothing thrown.
  assert.deepEqual(ul.load(path.join(root, 'nowhere', 'ledger.json')), ul.emptyLedger());
});

/** fs.promises.writeFile held after a first part of the bytes, until [release] (in this process). */
function stallWrites() {
  const real = fs.promises.writeFile;
  let release;
  const gate = new Promise((ok) => { release = ok; });
  let started;
  const writing = new Promise((ok) => { started = ok; });
  fs.promises.writeFile = async (p, data, opts) => {
    await real(p, String(data).slice(0, 10), opts);
    started();
    await gate;
    return real(p, data, opts);
  };
  return { writing, release: () => release(), restore: () => { fs.promises.writeFile = real; } };
}

test('usage ledger (GUARD): load never removes the temporary file of a write this process has in flight', async () => {
  const ul = require('../lib/usageledger');
  const file = path.join(scratch('lwf-usage-fly-'), 'usage', 'ledger.json');
  const stall = stallWrites();
  let p;
  try {
    const w = ul.writer(file);
    const l = ul.emptyLedger();
    l.files['/t/new.jsonl'] = { size: 9 };
    p = w.save(l);
    await stall.writing;
    const tmp = `${file}.${process.pid}.tmp`;
    assert.ok(fs.existsSync(tmp), 'the write is in flight');
    ul.load(file);
    ul.load(path.relative(process.cwd(), file)); // the same file by another spelling
    assert.ok(fs.existsSync(tmp), 'load removed the temporary file of a write in flight');
    stall.release();
    assert.equal(await p, true);
  } finally {
    stall.release();
    stall.restore();
  }
  assert.deepEqual(ul.load(file).files, { '/t/new.jsonl': { size: 9 } });
  assert.deepEqual(fs.readdirSync(path.dirname(file)), ['ledger.json']);
});

// ---- the usage ledger: a stop waits for a write in flight ---------------------

test('usage ledger writer: flush answers true at once with nothing pending, false when its ceiling passes first, and true once the writes in flight (and any saved while it waits) have landed', async () => {
  const ul = require('../lib/usageledger');
  const file = path.join(scratch('lwf-usage-flush-'), 'usage', 'ledger.json');
  const w = ul.writer(file);
  assert.equal(await w.flush(100), true, 'nothing pending');
  const stall = stallWrites();
  try {
    const l = ul.emptyLedger();
    l.files['/t/one.jsonl'] = { size: 1 };
    const p1 = w.save(l);
    await stall.writing;
    const t0 = Date.now();
    assert.equal(await w.flush(300), false, 'a write held by the disk: the ceiling passes first');
    const took = Date.now() - t0;
    assert.ok(took >= 290 && took < 5000, `the ceiling of 300 ms took ${took} ms`);
    const f = w.flush(60_000);
    const l2 = ul.emptyLedger();
    l2.files['/t/two.jsonl'] = { size: 2 };
    const p2 = w.save(l2); // saved while the stop waits
    setTimeout(() => stall.release(), 150);
    assert.equal(await f, true);
    assert.deepEqual(JSON.parse(fs.readFileSync(file, 'utf8')).files, { '/t/two.jsonl': { size: 2 } }, 'flush answered before the save made while it waited');
    assert.deepEqual(await Promise.all([p1, p2]), [true, true]);
    assert.equal(await w.flush(100), true);
  } finally {
    stall.release();
    stall.restore();
  }
  // A failed write settles too (flush is not held by it).
  const bad = ul.writer(path.join(file, 'not-a-folder', 'ledger.json'));
  const pb = bad.save(ul.emptyLedger());
  assert.equal(await bad.flush(5000), true);
  await assert.rejects(pb);
});

test('usage ledger, the stop modelled: SIGTERM during a write held by the disk waits for it within the ceiling (the new ledger lands, nothing left); a stall past the ceiling does not hold the stop, and the next load removes what it left', () => {
  const ul = require('../lib/usageledger');
  const lib = path.join(__dirname, '..', 'lib', 'usageledger.js');
  // The SIGTERM comes once the temporary file is made and partly written.
  const code = [
    "const fs = require('node:fs'); const ul = require(process.argv[1]); const real = fs.promises.writeFile;",
    'const stallMs = Number(process.argv[3]); const ceiling = Number(process.argv[4]);',
    'fs.promises.writeFile = async (p, data, opts) => { await real(p, String(data).slice(0, 10), opts);',
    "  process.kill(process.pid, 'SIGTERM'); await new Promise((ok) => setTimeout(ok, stallMs)); return real(p, data, opts); };",
    "const w = ul.writer(process.argv[2]); const l = ul.emptyLedger(); l.files['/t/new.jsonl'] = { size: 9 };",
    "process.on('SIGTERM', async () => { const at = Date.now(); const ok = await w.flush(ceiling);",
    '  process.stdout.write(JSON.stringify({ ok, ms: Date.now() - at })); process.exit(0); });',
    'w.save(l).catch(() => {});',
  ].join('\n');
  const run = (file, stallMs, ceiling) => {
    const r = spawnSync(process.execPath, ['-e', code, lib, file, String(stallMs), String(ceiling)], { timeout: 60_000 });
    assert.equal(r.status, 0, `the modelled daemon did not stop cleanly: ${String(r.stderr).slice(-300)}`);
    return JSON.parse(String(r.stdout));
  };
  const seed = (file) => {
    const old = ul.emptyLedger();
    old.files['/t/old.jsonl'] = { size: 5 };
    fs.mkdirSync(path.dirname(file), { recursive: true });
    fs.writeFileSync(file, JSON.stringify(old));
  };

  const a = path.join(scratch('lwf-stop-a-'), 'usage', 'ledger.json');
  seed(a);
  const ra = run(a, 400, 30_000);
  assert.equal(ra.ok, true, 'the stop did not see the write land');
  assert.deepEqual(fs.readdirSync(path.dirname(a)), ['ledger.json'], 'the stop left a temporary file');
  assert.deepEqual(JSON.parse(fs.readFileSync(a, 'utf8')).files, { '/t/new.jsonl': { size: 9 } }, 'the write the stop waited for is not on disk');

  const b = path.join(scratch('lwf-stop-b-'), 'usage', 'ledger.json');
  seed(b);
  const rb = run(b, 5000, 300);
  assert.equal(rb.ok, false);
  assert.ok(rb.ms < 3000, `a stall of 5 s held the stop ${rb.ms} ms (ceiling 300 ms)`);
  assert.equal(fs.readdirSync(path.dirname(b)).filter((n) => n.endsWith('.tmp')).length, 1, 'the stalled write left its temporary file');
  assert.deepEqual(ul.load(b).files, { '/t/old.jsonl': { size: 5 } }, 'the ledger on disk is the last whole one');
  assert.deepEqual(fs.readdirSync(path.dirname(b)), ['ledger.json'], 'the next load kept the leftover');
});

// ---- the daemon's stop: flushAtStop (lifted) ---------------------------------

const { lift: liftAppd, sourceOf } = require('./lift-appd');

test('the daemon\'s stop (lifted flushAtStop): the state files and the usage ledger\'s write in flight are waited for together, within one ceiling; a ledger that did not land is one log line', async () => {
  const calls = [];
  const lines = [];
  const gates = {};
  const held = (name, answer) => (ms) => {
    calls.push(`${name}:${ms}`);
    return new Promise((ok) => { gates[name] = () => ok(answer); });
  };
  const box = liftAppd(['flushAtStop'], {
    stateFileLib: { flushAll: held('files', true) },
    usageState: { writer: { flush: held('ledger', false) } },
    log: (...a) => lines.push(a.join(' ')),
  });
  const p = box.flushAtStop(2000);
  await new Promise((ok) => setImmediate(ok));
  assert.deepEqual(calls.sort(), ['files:2000', 'ledger:2000'], 'both waits start at once, with the same ceiling');
  gates.files();
  gates.ledger();
  assert.equal(await p, false);
  assert.equal(lines.length, 1);
  assert.match(lines[0], /ledger/);

  // No ledger writer yet (no sweep ran): the state files alone, no line.
  const box2 = liftAppd(['flushAtStop'], {
    stateFileLib: { flushAll: async () => true },
    usageState: { writer: null },
    log: (...a) => lines.push(a.join(' ')),
  });
  assert.equal(await box2.flushAtStop(2000), true);
  // A wait that throws is a wait that failed, never a stop that does not exit.
  const box3 = liftAppd(['flushAtStop'], {
    stateFileLib: { flushAll: async () => { throw new Error('EIO'); } },
    usageState: { writer: { flush: async () => { throw new Error('EIO'); } } },
    log: (...a) => lines.push(a.join(' ')),
  });
  assert.equal(await box3.flushAtStop(2000), false);
  // The stop handler calls it, before it exits.
  const src = fs.readFileSync(path.join(__dirname, '..', 'huginn-appd.js'), 'utf8');
  const at = src.indexOf("for (const sig of ['SIGTERM', 'SIGINT'])");
  assert.ok(at > 0, 'the stop handler is gone');
  const handler = src.slice(at, src.indexOf('process.exit(0)', at));
  assert.match(handler, /await flushAtStop\(2000\)/, 'the stop handler does not wait for flushAtStop');
  assert.ok(sourceOf('flushAtStop').length > 0);
});
