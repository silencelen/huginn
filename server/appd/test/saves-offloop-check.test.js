'use strict';
// A hostile check of the off-loop saves: lib/statefile.js saveSoon, pending,
// landed and flushAll, and the session notes functions of huginn-appd.js that
// use them. Each test is a FINDING (red until the code changes) or a GUARD
// (green now; it holds what is right against a later change).
//
// Records, not timings: every write and rename the queue makes goes through a
// stand-in for fs.promises that records it, and the notes functions are the
// daemon's own, lifted out of huginn-appd.js (test/lift-appd.js).
//
// No daemon is started here: no port, no tmux, no Claude directory.

const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
require('./no-owner-contact');
require('./tmux-cleanup');
const statefile = require('../lib/statefile');
const { lift } = require('./lift-appd');

const ROOT = fs.mkdtempSync(path.join(os.tmpdir(), 'saves-offloop-check-'));
after(() => { fs.rmSync(ROOT, { recursive: true, force: true }); });

const sleep = (ms) => new Promise((r) => { setTimeout(r, ms); });
let dirs = 0;
function scratch() {
  const d = path.join(ROOT, String(++dirs));
  fs.mkdirSync(d);
  return d;
}
function read(file) {
  try { return fs.readFileSync(file, 'utf8'); } catch { return null; }
}

/** fs.promises as the queue uses it, recording each call; hold(op, n) is awaited before the n-th call of op. */
function recordingFsp(records, hold = async () => { }) {
  const n = { writeFile: 0 };
  return {
    async writeFile(p, data, o) {
      await hold('writeFile', ++n.writeFile);
      await fs.promises.writeFile(p, data, o);
      records.push(['write', path.basename(p), String(data)]);
    },
    async rename(a, b) {
      const text = fs.readFileSync(a, 'utf8');
      await fs.promises.rename(a, b);
      records.push(['rename', path.basename(a), path.basename(b), text]);
    },
    mkdir: (p, o) => fs.promises.mkdir(p, o),
  };
}

/** The daemon's notes functions over [dir], with [readFile] standing in for fs.promises.readFile. */
function notesBox(dir, readFile) {
  return lift(['sessionMetaPath', 'loadSessionMeta', 'loadSessionMetaAsync', 'saveSessionMeta', 'updateSessionMeta'], {
    fs: { readFileSync: fs.readFileSync, promises: { readFile } },
    path,
    stateFileLib: statefile,
    SESSION_META_DIR: dir,
    log: () => { },
  });
}

test('FINDING flushAll: a save made while the stop flushes is written too or named, never "all landed" with a newer text unwritten', async (t) => {
  const file = path.join(scratch(), 'active-sessions.json');
  const records = [];
  const fsp = recordingFsp(records, async () => { await sleep(150); });
  const log = (...a) => records.push(['log', a.join(' ')]);
  statefile.saveSoon(file, 'first', { fsp, log, label: 'check' });
  const flushing = statefile.flushAll(2000);
  // The first write is out. The stop's flush lasts up to 2 s, and the daemon's
  // timers (the registry tick) and its requests still run during it.
  await sleep(40);
  statefile.saveSoon(file, 'second', { fsp, log, label: 'check' });
  const ok = await flushing;
  const onDisk = read(file);
  const left = statefile.pending(file);
  t.diagnostic(`flushAll -> ${ok}; on disk ${JSON.stringify(onDisk)}; still only in memory ${left ? JSON.stringify(left.text) : 'nothing'}; ${JSON.stringify(records)}`);
  await statefile.landed(file, 30_000); // settled before the next test
  if (ok) {
    assert.strictEqual(onDisk, 'second', 'flushAll said every file landed (the stop exits next) while the newest text of this file was only in memory, and nothing named it');
  } else {
    assert.ok(records.some((r) => r[0] === 'log' && r[1].includes('NOT SAVED') && r[1].includes(file)), 'a file left behind at the stop is named');
  }
});

test('FINDING loadSessionMetaAsync: a list read out while a notes save lands never returns notes older than that save', async (t) => {
  const dir = scratch();
  let release;
  const held = new Promise((r) => { release = r; });
  // fs.promises.readFile is an open, an fstat, a read and a close, each a trip
  // to the pool: the open takes the file as it is then, and the save's rename
  // can land before the read is answered. Stood in for by reading the file at
  // the call and answering once released.
  const box = notesBox(dir, async (p, enc) => {
    const text = fs.readFileSync(p, enc);
    await held;
    return text;
  });
  const id = 'check-notes-1';
  const file = path.join(dir, `${id}.json`);
  box.updateSessionMeta(id, (m) => { m.notes = 'older notes'; });
  assert.strictEqual(await statefile.landed(file, 3000), true);
  box.updateSessionMeta(id, (m) => { m.notes = 'newer notes'; }); // POST /v1/sessions/<name>/meta
  const row = box.loadSessionMetaAsync(id); // a list of sessions, its per-row read
  const answered = await statefile.landed(file, 3000); // the route answers 200 here
  const onDisk = JSON.parse(read(file)).notes;
  release();
  const got = await row;
  t.diagnostic(`newer notes answered as saved: ${answered} (on disk ${JSON.stringify(onDisk)}); the list read returned after it with ${JSON.stringify(got && got.notes)}`);
  assert.strictEqual(answered, true);
  assert.strictEqual(onDisk, 'newer notes');
  assert.strictEqual(got && got.notes, 'newer notes', 'a reader returned older notes than a save already answered as saved');
});

test('GUARD a write set aside past its bound lands before the newer text, never over it; the newer save is told saved only once its own text is on disk; the file changes only by renaming a whole tmp', async (t) => {
  const file = path.join(scratch(), 'notes.json');
  const records = [];
  const fsp = recordingFsp(records, async (op, n) => { await sleep(n === 1 ? 300 : 30); });
  const log = (...a) => records.push(['log', a.join(' ')]);
  const opts = { fsp, log, label: 'check', boundMs: 100 };
  statefile.saveSoon(file, 'A', opts);
  const toldA = statefile.landed(file, 2000);
  await sleep(150); // A is out and past its bound
  // B's own bound is wide: a loaded disk must not set B aside too.
  statefile.saveSoon(file, 'B', { ...opts, boundMs: 30_000 });
  const toldB = statefile.landed(file, 30_000).then((ok) => ({ ok, disk: read(file) }));
  const a = await toldA;
  const b = await toldB;
  await statefile.landed(file, 30_000);
  t.diagnostic(`A told ${a}; B told ${b.ok} with ${JSON.stringify(b.disk)} on disk; ${JSON.stringify(records)}`);
  assert.strictEqual(a, false, 'the waiter of a write past its bound is told no');
  assert.strictEqual(b.ok, true);
  assert.strictEqual(b.disk, 'B', 'a save is told saved only once its own text is on disk');
  const renames = records.filter((r) => r[0] === 'rename');
  assert.deepStrictEqual(renames.map((r) => r[3]), ['A', 'B'], 'each text lands once, the late one first, never over the newer');
  assert.ok(records.filter((r) => r[0] === 'write').every((r) => r[1] === 'notes.json.tmp'), 'writes go to the tmp, never to the file');
  assert.ok(renames.every((r) => r[1] === 'notes.json.tmp' && r[2] === 'notes.json'), 'the file changes only by a rename');
  assert.strictEqual(records.filter((r) => r[0] === 'log' && r[1].includes('has not returned')).length, 1, 'the late write is said once');
  assert.strictEqual(read(file), 'B');
});

test('GUARD four held writes hold every save slot: a notes save waits its turn, readers take it from memory meanwhile, and it lands after (a not-yet-saved answer loses nothing)', async (t) => {
  const dir = scratch();
  const records = [];
  let open;
  const gate = new Promise((r) => { open = r; });
  const fsp = recordingFsp(records, async () => { await gate; });
  assert.strictEqual(statefile.SAVE_SLOTS, 4);
  const others = [0, 1, 2, 3].map((i) => path.join(dir, `other-${i}.json`));
  for (const f of others) statefile.saveSoon(f, `held ${path.basename(f)}`, { fsp, label: 'check' });
  const box = notesBox(dir, (p, enc) => fs.promises.readFile(p, enc));
  const id = 'check-notes-2';
  const file = path.join(dir, `${id}.json`);
  box.updateSessionMeta(id, (m) => { m.notes = 'queued notes'; });
  const inTime = await statefile.landed(file, 300); // the route with every slot held: 503
  const fromList = await box.loadSessionMetaAsync(id);
  const fromSync = box.loadSessionMeta(id);
  const onDiskWhileHeld = read(file);
  open();
  const landedAfter = await statefile.landed(file, 30_000);
  const othersLanded = await Promise.all(others.map((f) => statefile.landed(f, 30_000)));
  t.diagnostic(`in time ${inTime}; on disk while held ${JSON.stringify(onDiskWhileHeld)}; list ${JSON.stringify(fromList && fromList.notes)}; then landed ${landedAfter}; ${JSON.stringify(records)}`);
  assert.strictEqual(inTime, false);
  assert.strictEqual(onDiskWhileHeld, null, 'no fifth write was out while four held every slot');
  assert.strictEqual(fromList && fromList.notes, 'queued notes');
  assert.strictEqual(fromSync && fromSync.notes, 'queued notes');
  assert.strictEqual(landedAfter, true);
  assert.deepStrictEqual(othersLanded, [true, true, true, true]);
  assert.strictEqual(JSON.parse(read(file)).notes, 'queued notes');
});
