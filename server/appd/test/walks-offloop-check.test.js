'use strict';
// HOSTILE CHECKS OF THE FOLDER WALKS MOVED OFF THE MAIN THREAD (Train L).
//
// The archive cap (enforceArchiveCap) and the archived set (refreshArchivedIds)
// now decide on a walk of the archive read on libuv's pool, one record at a
// time, inside lib/walks' bound; the create dialog's folders walk the same way.
// Each test says whether it is a FINDING (red on the change it checks) or a
// GUARD (green, and must stay green).
//
//   1 FINDING  a conversation archived again (the same id: a revived session
//              ended again) while the cap's walk is out: the cap decides on
//              the row as its walk read it, the oldest, and deletes the record
//              just written, the newest one, transcript copy and all. Every
//              order of the synchronous cap and that save keeps it.
//   2 GUARD    a revive while an older rebuild of the archived set is out:
//              that rebuild never lands over it, the revived session is not
//              hidden.
//   3 GUARD    a recent-folders walk hung on one folder's stat (a dead mount)
//              holds one of the bound's two places and starts no second walk
//              of its kind: the cap's walk still runs, recent-dirs answers
//              stale at once.
//
// The daemon's own functions and walk constants, lifted into a sandbox
// (test/appd-lift.js) over a scratch archive. The seam is the sandbox's fs:
// a test holds one fs.promises call. No daemon, no tmux, no port.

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
const Z = 'aaaaaaaa-0000-4000-8000-000000000003';

const ARCHIVE_FNS = ['listArchivesOffLoop', 'enforceArchiveCap', 'removeArchive', 'refreshArchivedIds',
  'saveArchive', 'loadArchive', 'listArchives', 'archiveDirFor', 'archiveRecordPath', 'archiveTranscriptPath'];

/** A gate: `reached` once a held call waits at it, `open()` lets it go. */
function gate() {
  let open; const opened = new Promise((ok) => { open = ok; });
  let reach; const reached = new Promise((ok) => { reach = ok; });
  return { opened, open, reached, reach };
}

/**
 * The sandbox's fs: node's, except fs.promises.readFile of `holdRead` reads the file and
 * then waits at the gate before it answers (the content is what was on disk when the
 * walk read it), and fs.promises.stat of `hangStat` waits at the gate before it looks.
 */
function seamFs({ holdRead = null, hangStat = null, g, stats = [] }) {
  const promises = {
    ...fs.promises,
    readFile: async (p, ...a) => {
      const v = await fs.promises.readFile(p, ...a);
      if (p === holdRead) { g.reach(); await g.opened; }
      return v;
    },
    stat: async (p, ...a) => {
      stats.push(p);
      if (p === hangStat) { g.reach(); await g.opened; }
      return fs.promises.stat(p, ...a);
    },
  };
  return { ...fs, promises };
}

function scratch() {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'walks-check-'));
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

/** The archive's functions and walks over scratch `s`, the cap at `max` rows. */
function archiveOver(s, fsSeam, { max = 2, stuckMs = 5000, extraFns = [], extraConsts = [], more = {} } = {}) {
  const archivedIds = new Map();
  const { fns } = lift([...ARCHIVE_FNS, ...extraFns], {
    fs: fsSeam, path, sessreg, walksLib, log: () => { },
    archiveLib: { ...archiveLib, MAX_ARCHIVES: max, evictions: (rows) => archiveLib.evictions(rows, max) },
    stateFileLib: { RETRY_AFTER_MS: stuckMs },
    DATA_DIR: s.DATA_DIR, ARCHIVE_DIR: s.ARCHIVE_DIR, CLAUDE_DIR: s.CLAUDE_DIR, WORKDIR: s.WORKDIR,
    archivedIds, ...more,
  }, { constants: ['WALK_STUCK_MS', 'archiveWalks', ...extraConsts], exports: ['archiveWalks', ...extraConsts] });
  return { fns, archivedIds };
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

test('FINDING 1 cap: a conversation archived again while the cap\'s walk is out is deleted on the row the walk read', async () => {
  const s = scratch();
  try {
    put(s, row(X, 100)); put(s, row(Y, 200)); put(s, row(Z, 300));
    const g = gate();
    const { fns } = archiveOver(s, seamFs({ holdRead: path.join(s.ARCHIVE_DIR, X, 'record.json'), g }));
    const cap = fns.enforceArchiveCap();     // three rows, a cap of two
    await g.reached;                         // its walk has read X as it was: archived at 100, the oldest
    fns.saveArchive(row(X, 400));            // X archived again (captureArchive keeps the id): the newest row now
    g.open();
    const dropped = await within(cap, 10_000);
    await settle(fns);
    const x = onDisk(s, X);
    assert.ok(x && x.archivedAt === 400,
      `FINDING: the cap (dropped ${dropped}) deleted X's record archived at 400, the newest row, deciding on the row its walk read at 100`);
    assert.ok(onDisk(s, Z), 'Z (300) is newer than Y (200) and stays');
  } finally { fs.rmSync(s.root, { recursive: true, force: true }); }
});

test('GUARD 2 archived set: a rebuild asked before a revive never lands over it; the revived session is not hidden', async () => {
  const s = scratch();
  try {
    put(s, row(X, 100)); put(s, row(Y, 200));
    const g = gate();
    const { fns, archivedIds } = archiveOver(s, seamFs({ holdRead: path.join(s.ARCHIVE_DIR, X, 'record.json'), g }), { max: 10 });
    fns.refreshArchivedIds();                // at start, synchronous: X and Y hidden
    assert.deepEqual([...archivedIds.keys()].sort(), [X, Y]);
    fns.saveArchive(row(Z, 300));            // a change: its rebuild's walk reads X archived, and waits
    await g.reached;
    fns.saveArchive(row(X, 100, { revivedAt: 350, revivedAs: 'back' }));   // X revived while that walk is out
    assert.equal(archivedIds.has(X), false, 'the revive applies at once');
    g.open();
    await within(settle(fns), 10_000);
    assert.equal(archivedIds.has(X), false, 'an older rebuild landed over the revive: the live session would be hidden');
    assert.deepEqual([...archivedIds.keys()].sort(), [Y, Z]);
  } finally { fs.rmSync(s.root, { recursive: true, force: true }); }
});

test('GUARD 3 bound: a recent-folders walk hung on a dead folder holds one place; the cap still walks, recent-dirs answers stale', async () => {
  const s = scratch();
  const g = gate();
  const stats = [];
  const dead = path.join(s.root, 'dead-mount');
  fs.mkdirSync(dead);
  const regFile = path.join(s.root, 'active-sessions.json');
  fs.writeFileSync(regFile, JSON.stringify({ sessions: { s1: { name: 's1', createdAt: 1, cwd: dead } } }));
  let fns = null;
  try {
    put(s, row(X, 100)); put(s, row(Y, 200)); put(s, row(Z, 300));
    ({ fns } = archiveOver(s, seamFs({ hangStat: dead, g, stats }), {
      max: 2, stuckMs: 200, extraFns: ['recentDirsOffLoop'], extraConsts: ['recentDirsWalk'],
      more: { SESSION_REGISTRY_FILE: regFile },
    }));
    const first = fns.recentDirsWalk.ask({ fresh: true });
    await g.reached;                         // its stat of the dead folder holds a place
    assert.equal(await within(fns.enforceArchiveCap(), 3000), 1, 'the cap\'s walk ran on the place the hung walk left');
    assert.equal(onDisk(s, X), null, 'the oldest row went');
    const a = await within(first, 3000);
    assert.equal(a.stale, true, 'past the set-aside: stale');
    const b = await within(fns.recentDirsWalk.ask({ fresh: true }), 100);
    assert.equal(b.stale, true, 'a walk set aside answers the next ask stale at once');
    assert.equal(stats.filter((p) => p === dead).length, 1, 'one walk of a kind: no second stat of the dead folder');
  } finally {
    g.open();
    if (fns) await within(fns.recentDirsWalk.ask({ wait: true }), 3000);   // the hung walk returns its place
    fs.rmSync(s.root, { recursive: true, force: true });
  }
});
