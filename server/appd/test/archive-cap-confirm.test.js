'use strict';
// Hostile checks of the archive cap run after the end-and-archive answer (Train L, L3b): one pass
// at a time, an archive during a pass gets one more pass, and the archive list waits for a pass
// that is out inside its own set-aside. Lifted from huginn-appd.js over a scratch archive: no
// daemon, no tmux, no port.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const sessreg = require('../lib/session-registry');
const archiveLib = require('../lib/archive');
const walksLib = require('../lib/walks');
const { lift } = require('./appd-lift');

const id = (n) => `bbbbbbbb-0000-4000-8000-${String(n).padStart(12, '0')}`;
const X = id(1);
const Y = id(2);
const W = id(3);

const ARCHIVE_FNS = ['archiveAndEnd', 'updateArchive', 'listArchivesOffLoop', 'enforceArchiveCap', 'removeArchive',
  'refreshArchivedIds', 'saveArchive', 'loadArchive', 'listArchives', 'archiveDirFor', 'archiveRecordPath',
  'archiveTranscriptPath'];

const sleep = (ms) => new Promise((ok) => setTimeout(ok, ms));

function gate() {
  let open; const opened = new Promise((ok) => { open = ok; });
  let reach; const reached = new Promise((ok) => { reach = ok; });
  return { opened, open, reached, reach };
}

/** node's fs, except fs.promises.readFile: under `under` each read is slowed by `delayMs`; `holdRead` waits at gate `g`. */
function seamFs({ under, delayMs = 0, holdRead = null, g = null }) {
  const promises = {
    ...fs.promises,
    readFile: async (p, ...a) => {
      const v = await fs.promises.readFile(p, ...a);
      if (g && p === holdRead) { g.reach(); await g.opened; }
      if (delayMs && String(p).startsWith(under)) await sleep(delayMs);
      return v;
    },
  };
  return { ...fs, promises };
}

function scratch() {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'archive-cap-confirm-'));
  const DATA_DIR = path.join(root, 'data');
  const ARCHIVE_DIR = path.join(DATA_DIR, 'archive');
  const WORKDIR = path.join(root, 'work');
  fs.mkdirSync(ARCHIVE_DIR, { recursive: true });
  fs.mkdirSync(WORKDIR);
  return { root, DATA_DIR, ARCHIVE_DIR, WORKDIR, CLAUDE_DIR: path.join(root, 'claude') };
}

const row = (rid, at, more = {}) => ({ id: rid, claudeSessionId: rid, tmuxName: `s${at}`, archivedAt: at, endedAt: at, ...more });
function put(s, rec) {
  fs.mkdirSync(path.join(s.ARCHIVE_DIR, rec.id), { recursive: true });
  fs.writeFileSync(path.join(s.ARCHIVE_DIR, rec.id, 'record.json'), JSON.stringify(rec));
}
function onDisk(s, rid) {
  try { return JSON.parse(fs.readFileSync(path.join(s.ARCHIVE_DIR, rid, 'record.json'), 'utf8')); } catch { return null; }
}
const ids = (l) => ((Array.isArray(l.value) ? l.value : (l.value && l.value.recs)) || []).map((r) => r.id).sort();

/** The archive's functions and walks over scratch `s`; captureArchive saves the next row of `box.next`, the end succeeds. */
function archiveOver(s, fsSeam, { max = 2, stuckMs = 5000, logs = [] } = {}) {
  const box = { fns: null, next: [] };
  const { fns } = lift(ARCHIVE_FNS, {
    fs: fsSeam, path, sessreg, walksLib, log: (m) => logs.push(m),
    archiveLib: { ...archiveLib, MAX_ARCHIVES: max, evictions: (rows) => archiveLib.evictions(rows, max) },
    stateFileLib: { RETRY_AFTER_MS: stuckMs },
    DATA_DIR: s.DATA_DIR, ARCHIVE_DIR: s.ARCHIVE_DIR, CLAUDE_DIR: s.CLAUDE_DIR, WORKDIR: s.WORKDIR,
    archivedIds: new Map(),
    captureArchive: (name) => {
      const rec = { ...box.next.shift(), tmuxName: name, endedAt: null };
      box.fns.saveArchive(rec);
      return { rec };
    },
    hardEndSession: async () => ({}),
  }, { constants: ['WALK_STUCK_MS', 'archiveWalks'], exports: ['archiveWalks'] });
  box.fns = fns;
  return { fns, box };
}

function within(p, ms) {
  let t;
  return Promise.race([p, new Promise((ok) => { t = setTimeout(() => ok('timed out'), ms); })])
    .finally(() => clearTimeout(t));
}

async function until(cond, ms) {
  const t0 = Date.now();
  while (!cond()) {
    if (Date.now() - t0 > ms) return false;
    await sleep(20);
  }
  return true;
}

/** The list once it reads fresh (a list walk set aside answers stale until it returns), or the last stale one. */
async function freshList(fns, ms) {
  let l = null;
  for (const t0 = Date.now(); Date.now() - t0 < ms;) {
    l = await within(fns.archiveWalks.list.ask({ fresh: true }), ms);
    if (l !== 'timed out' && !l.stale) return l;
    await sleep(50);
  }
  return l;
}

async function quiet(fns) {
  if (!fns) return;
  await within(until(() => fns.archiveWalks.cap.out === null, 10000), 11000);
  await within(fns.archiveWalks.records.ask({ fresh: true, wait: true }), 10000);
  await new Promise((ok) => setImmediate(ok));
}

test('GUARD a list asked while the cap\'s pass is held answers inside its own set-aside, marked stale, at once after that, and fresh without the removed row once the pass returns', async () => {
  const s = scratch();
  const g = gate();
  const STUCK = 400;
  let fns = null;
  let end = null;
  try {
    put(s, row(X, 100)); put(s, row(Y, 200));
    let box;
    ({ fns, box } = archiveOver(s, seamFs({ under: s.ARCHIVE_DIR, holdRead: path.join(s.ARCHIVE_DIR, X, 'record.json'), g }),
      { stuckMs: STUCK }));
    box.next.push(row(W, 400));
    end = fns.archiveAndEnd('s400', {});
    assert.notEqual(await within(g.reached, 3000), 'timed out', 'a walk of the archive read X and holds');
    const r = await within(end, 2000);
    assert.notEqual(r, 'timed out', 'the end-and-archive answer does not wait for the held cap');
    assert.ok(fns.archiveWalks.cap.out, 'the cap\'s pass is out, held by its walk');
    const l1 = await within(fns.archiveWalks.list.ask({ fresh: true }), STUCK + 3000);
    assert.notEqual(l1, 'timed out', 'a list asked while the pass is held answers within its own set-aside');
    assert.equal(l1.stale, true, 'a list that could not be read after the pass says it is stale');
    const t1 = Date.now();
    const l2 = await within(fns.archiveWalks.list.ask({ fresh: true }), 3000);
    assert.notEqual(l2, 'timed out', 'a later list while the pass is still held answers');
    assert.equal(l2.stale, true);
    assert.ok(Date.now() - t1 < 1000, `a later list while the pass is still held answers at once (${Date.now() - t1} ms)`);
    assert.ok(onDisk(s, X), 'nothing is removed while the pass is held');
    g.open();
    assert.ok(await until(() => onDisk(s, X) === null, 5000), 'the cap removed the oldest row (X, 100) once its walk returned');
    const l = await freshList(fns, 5000);
    assert.equal(l.stale, false, 'the list reads fresh once the pass returned');
    assert.deepEqual(ids(l), [W, Y].sort(), 'the fresh list never shows the row the cap removed');
  } finally {
    g.open();
    if (end) await within(end, 5000);
    await quiet(fns);
    fs.rmSync(s.root, { recursive: true, force: true });
  }
});

test('GUARD a steady stream of archives chains the cap\'s passes: every answer and every list stays bounded, the chain ends with the stream, the newest rows stay (one archived again mid-stream), a deleted row stays gone', async () => {
  const s = scratch();
  const STUCK = 400;
  const MAX = 3;
  const logs = [];
  let fns = null;
  const ends = [];
  const lists = [];
  try {
    put(s, row(X, 100)); put(s, row(Y, 200));
    let box;
    ({ fns, box } = archiveOver(s, seamFs({ under: s.ARCHIVE_DIR, delayMs: 25 }), { max: MAX, stuckMs: STUCK, logs }));
    const A = [];
    let chained = false;
    for (let i = 1; i <= 10; i++) {
      const a = id(0x100 + i);
      A.push(a);
      box.next.push(row(a, 1000 + i));
      if (fns.archiveWalks.cap.out) chained = true;
      const t = Date.now();
      ends.push(within(fns.archiveAndEnd(`s${1000 + i}`, {}), 2000).then((r) => ({ r, ms: Date.now() - t })));
      const tl = Date.now();
      lists.push(within(fns.archiveWalks.list.ask({ fresh: true }), STUCK + 3000).then((l) => ({ l, ms: Date.now() - tl })));
      if (i === 4) fns.saveArchive(row(X, 5000, { tmuxName: 's100' }));   // X revived and archived again: now the newest row
      if (i === 6) fns.removeArchive(Y);                                 // Y deleted by hand mid-stream
      await sleep(40);
    }
    assert.ok(chained, 'archives came while a pass was out (the passes chained)');
    for (const e of await Promise.all(ends)) {
      assert.notEqual(e.r, 'timed out', 'no end-and-archive answer waits for the chained cap');
      assert.ok(e.r.rec && !e.r.err, 'each archive answers its row');
    }
    for (const x of await Promise.all(lists)) assert.notEqual(x.l, 'timed out', 'no list waits past its own set-aside');
    assert.ok(await until(() => fns.archiveWalks.cap.out === null, 15000), 'the chain of passes ends once the stream stops');
    const l = await freshList(fns, 8000);
    assert.equal(l.stale, false, 'the list reads fresh once the chain ended');
    const want = [X, A[9], A[8]].sort();
    assert.deepEqual(ids(l), want, 'the newest rows by their archive time, the one archived again mid-stream among them');
    assert.equal(onDisk(s, X) && onDisk(s, X).archivedAt, 5000, 'the row archived again mid-stream is kept at its new time');
    assert.equal(onDisk(s, Y), null, 'the row deleted by hand stays gone');
    assert.deepEqual(fs.readdirSync(s.ARCHIVE_DIR).sort(), want, 'the store holds exactly the newest rows');
  } finally {
    await Promise.all(ends.concat(lists));
    await quiet(fns);
    fs.rmSync(s.root, { recursive: true, force: true });
  }
});
