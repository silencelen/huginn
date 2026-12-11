'use strict';
// THE ARCHIVE CAP OFF THE ANSWER PATH (Train L, L3b).
//
// Ending and archiving a session answers once the archive row is captured and the
// session ended. The cap (enforceArchiveCap) is housekeeping that runs after the
// answer, one pass at a time, with every rule it has kept: it waits for a walk
// begun after its ask, walks again while the store moved, and reads each row on
// disk again right before removing it. Each test is a FINDING (red at 76db2226a,
// where the answer waited for the cap's walk, however long).
//
//   1 FINDING  a walk of the archive held (a disk that hangs): the end-and-archive
//              answer comes anyway, nothing is removed on the walk that has not
//              returned, and once it returns the cap removes the oldest row, the
//              right one; a list asked while the cap was out lands after it.
//   2 FINDING  three archives while that walk is held: each answers, the held cap
//              is logged once (not once per archive), and once the walk returns a
//              later pass brings the store back to the cap, oldest rows first.
//
// The daemon's own functions lifted into a sandbox (test/appd-lift.js) over a
// scratch archive, as walks-offloop-check does; the seam is the sandbox's fs, and
// the session end itself is a stub that succeeds. No daemon, no tmux, no port.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const sessreg = require('../lib/session-registry');
const archiveLib = require('../lib/archive');
const walksLib = require('../lib/walks');
const { lift } = require('./appd-lift');

const X = 'aaaaaaaa-0000-4000-8000-000000000001';
const Y = 'aaaaaaaa-0000-4000-8000-000000000002';
const W = 'aaaaaaaa-0000-4000-8000-00000000000a';
const W1 = 'aaaaaaaa-0000-4000-8000-00000000000b';
const W2 = 'aaaaaaaa-0000-4000-8000-00000000000c';
const W3 = 'aaaaaaaa-0000-4000-8000-00000000000d';

const ARCHIVE_FNS = ['archiveAndEnd', 'updateArchive', 'listArchivesOffLoop', 'enforceArchiveCap', 'removeArchive',
  'refreshArchivedIds', 'saveArchive', 'loadArchive', 'listArchives', 'archiveDirFor', 'archiveRecordPath',
  'archiveTranscriptPath'];

/** A gate: `reached` once a held call waits at it, `open()` lets it go (and every later one). */
function gate() {
  let open; const opened = new Promise((ok) => { open = ok; });
  let reach; const reached = new Promise((ok) => { reach = ok; });
  return { opened, open, reached, reach };
}

/** The sandbox's fs: node's, except fs.promises.readFile of `holdRead` reads the file, then waits at the gate. */
function seamFs({ holdRead, g }) {
  const promises = {
    ...fs.promises,
    readFile: async (p, ...a) => {
      const v = await fs.promises.readFile(p, ...a);
      if (p === holdRead) { g.reach(); await g.opened; }
      return v;
    },
  };
  return { ...fs, promises };
}

function scratch() {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'archive-cap-offpath-'));
  const DATA_DIR = path.join(root, 'data');
  const ARCHIVE_DIR = path.join(DATA_DIR, 'archive');
  const WORKDIR = path.join(root, 'work');
  fs.mkdirSync(ARCHIVE_DIR, { recursive: true });
  fs.mkdirSync(WORKDIR);
  return { root, DATA_DIR, ARCHIVE_DIR, WORKDIR, CLAUDE_DIR: path.join(root, 'claude') };
}

const row = (id, at, more = {}) => ({ id, claudeSessionId: id, tmuxName: `s${at}`, archivedAt: at, endedAt: at, ...more });
function put(s, rec) {
  fs.mkdirSync(path.join(s.ARCHIVE_DIR, rec.id), { recursive: true });
  fs.writeFileSync(path.join(s.ARCHIVE_DIR, rec.id, 'record.json'), JSON.stringify(rec));
}
function onDisk(s, id) {
  try { return JSON.parse(fs.readFileSync(path.join(s.ARCHIVE_DIR, id, 'record.json'), 'utf8')); } catch { return null; }
}

/**
 * The archive's functions and walks over scratch `s`, the cap at `max` rows. captureArchive is a
 * stub that writes the next row of `box.next` as the real one does (not yet ended); the session end
 * succeeds at once.
 */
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

/** Every records walk asked so far has landed (a walk begun now ends after them). */
async function settle(fns) {
  await fns.archiveWalks.records.ask({ fresh: true, wait: true });
  await new Promise((ok) => setImmediate(ok));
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
    await new Promise((ok) => setTimeout(ok, 20));
  }
  return true;
}

test('FINDING 1 end-and-archive answers while the cap\'s walk is held; the cap removes the oldest row once it returns', async () => {
  const s = scratch();
  const g = gate();
  let fns = null;
  let end = null;
  try {
    put(s, row(X, 100)); put(s, row(Y, 200));
    let box;
    ({ fns, box } = archiveOver(s, seamFs({ holdRead: path.join(s.ARCHIVE_DIR, X, 'record.json'), g })));
    box.next.push(row(W, 400));
    end = fns.archiveAndEnd('s400', {});
    assert.notEqual(await within(g.reached, 3000), 'timed out', 'a walk of the archive read X and holds');
    const r = await within(end, 2000);
    assert.notEqual(r, 'timed out', 'FINDING: the end-and-archive answer waited for the cap\'s walk, held by the disk');
    assert.equal(r.rec && r.rec.id, W, 'the answer names the row just archived');
    assert.ok(onDisk(s, W) && onDisk(s, W).endedAt, 'the archive record is captured and finished before the answer');
    assert.ok(onDisk(s, X), 'nothing is removed on a walk that has not returned');
    const listed = fns.archiveWalks.list.ask({ fresh: true });   // the archive list, asked while the cap is out
    g.open();
    assert.ok(await until(() => onDisk(s, X) === null, 5000), 'the cap removed the oldest row (X, 100) once its walk returned');
    assert.ok(onDisk(s, Y), 'Y (200) stays: the store is back at the cap of 2');
    assert.ok(onDisk(s, W), 'the row just archived stays');
    const l = await within(listed, 5000);
    assert.notEqual(l, 'timed out', 'the list answers once the walk returned');
    const rows = Array.isArray(l.value) ? l.value : l.value.recs;
    assert.deepEqual(rows.map((a) => a.id).sort(), [Y, W].sort(),
      'a list asked while the cap was out lands after it: it never shows the row the cap removed');
  } finally {
    g.open();
    if (end) await within(end, 5000);
    if (fns) await within(settle(fns), 5000);
    fs.rmSync(s.root, { recursive: true, force: true });
  }
});

test('FINDING 2 archives while the cap\'s walk is held: each answers, the held cap is logged once, a later pass restores the cap', async () => {
  const s = scratch();
  const g = gate();
  const logs = [];
  const ends = [];
  let fns = null;
  try {
    put(s, row(X, 100)); put(s, row(Y, 200));
    let box;
    ({ fns, box } = archiveOver(s, seamFs({ holdRead: path.join(s.ARCHIVE_DIR, X, 'record.json'), g }), { stuckMs: 200, logs }));
    box.next.push(row(W1, 400), row(W2, 500), row(W3, 600));
    ends.push(fns.archiveAndEnd('s400', {}));
    assert.notEqual(await within(g.reached, 3000), 'timed out', 'a walk of the archive read X and holds');
    assert.notEqual(await within(ends[0], 2000), 'timed out', 'FINDING: the first answer waited for the held walk');
    await new Promise((ok) => setTimeout(ok, 300));   // the cap's pass is out past the set-aside now
    ends.push(fns.archiveAndEnd('s500', {}));
    assert.notEqual(await within(ends[1], 2000), 'timed out', 'the second answer waited for the held walk');
    ends.push(fns.archiveAndEnd('s600', {}));
    assert.notEqual(await within(ends[2], 2000), 'timed out', 'the third answer waited for the held walk');
    const held = logs.filter((m) => /^archive: the cap's last pass is still waiting/.test(m));
    assert.equal(held.length, 1, `the held cap is logged once, not once per archive: ${JSON.stringify(held)}`);
    assert.ok(onDisk(s, X) && onDisk(s, Y), 'nothing is removed while the walk is held');
    g.open();
    assert.ok(await until(() => [X, Y, W1].every((id) => onDisk(s, id) === null), 5000),
      'the three oldest rows went once the walk returned');
    assert.ok(onDisk(s, W2) && onDisk(s, W3), 'the two newest stay: the store is back at the cap of 2');
    assert.equal(logs.filter((m) => /the cap kept/.test(m)).length, 0, 'no row was chosen on a walk the store moved under');
  } finally {
    g.open();
    for (const e of ends) await within(e, 5000);
    if (fns) await within(settle(fns), 5000);
    fs.rmSync(s.root, { recursive: true, force: true });
  }
});
