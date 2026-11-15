'use strict';
// The files beside the report store are read without trusting what is there:
// the waiting notices (reportsLib.loadNotices, read once at daemon START, at
// module load of huginn-appd.js) and a project's reports (loadReports, read on
// the tick). A link planted in place of one is never followed, a FIFO never
// waited on, a file past STORE_MAX_BYTES never read, and a notices file whose id
// is no project is skipped and said once. A refused file never stops the
// daemon starting, nor the other files loading.
//
// The first two tests are a hostile check (G5 step 2, fix round 2).

// Child mode: only load the notices (or one project's reports) of the store named, then exit.
if (process.env.RP_LOADERS_NOTICES_STORE) {
  require('../lib/projectreports').loadNotices(process.env.RP_LOADERS_NOTICES_STORE);
  process.exit(0);
}
if (process.env.RP_LOADERS_REPORTS_STORE) {
  const store = process.env.RP_LOADERS_REPORTS_STORE;
  const box = require('./lift-appd').lift(['reportsPath', 'loadReports'], {
    fs: require('node:fs'), path: require('node:path'), reportsLib: require('../lib/projectreports'),
    REPORTS_STORE: store, reportsCache: new Map(), log: () => { },
  });
  box.loadReports('projF');
  process.exit(0);
}

require('./no-owner-contact');
const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { spawnSync } = require('node:child_process');
const reportsLib = require('../lib/projectreports');
const { lift } = require('./lift-appd');

const notice = (key, kind) => ({ key, role: 'api', name: 'one-api', claudeName: 'one/api', kind, forMs: 0, at: 1 });
const scratch = (tag) => fs.mkdtempSync(path.join(os.tmpdir(), `rp-loaders-${tag}-`));

test('a link planted in place of a notices file is not followed', () => {
  const store = scratch('link');
  try {
    assert.ok(reportsLib.saveNotices(store, 'projA', [notice('A\tapi', 'quiet')]));
    // Something else plants projB's file as a link to another file.
    fs.symlinkSync(reportsLib.noticesPath(store, 'projA'), reportsLib.noticesPath(store, 'projB'));
    const got = reportsLib.loadNotices(store);
    assert.equal(false, got.has('projB'), 'the link was followed: projB now carries what the link points at');
  } finally { fs.rmSync(store, { recursive: true, force: true }); }
});

test('a FIFO planted as a notices file does not hold the daemon start', () => {
  const store = scratch('fifo');
  try {
    const fifo = reportsLib.noticesPath(store, 'projC');
    if (spawnSync('mkfifo', [fifo]).status !== 0) return;   // no mkfifo: nothing to show
    const r = spawnSync(process.execPath, [__filename], {
      env: { ...process.env, RP_LOADERS_NOTICES_STORE: store }, timeout: 3000, encoding: 'utf8',
    });
    assert.equal(null, r.signal, 'loadNotices blocked on the FIFO until it was killed (the daemon would never start)');
    assert.equal(0, r.status);
  } finally { fs.rmSync(store, { recursive: true, force: true }); }
});

test('notices: too large, a directory, or no such project — each skipped and said once; the good file still loads', () => {
  const store = scratch('skip');
  try {
    assert.ok(reportsLib.saveNotices(store, 'good', [notice('good\tapi', 'quiet')]));
    assert.ok(reportsLib.saveNotices(store, 'orphan', [notice('orphan\tapi', 'quiet')]));
    fs.writeFileSync(reportsLib.noticesPath(store, 'huge'), `[${' '.repeat(reportsLib.STORE_MAX_BYTES)}]`);
    fs.mkdirSync(reportsLib.noticesPath(store, 'adir'));
    const said = [];
    const got = reportsLib.loadNotices(store, {
      known: (id) => id !== 'orphan',
      onBad: (file, why) => said.push(`${file}: ${why}`),
    });
    assert.deepEqual(['good'], [...got.keys()]);
    assert.equal(1, said.filter((l) => l.startsWith('orphan.notices.json')).length, `the orphan said once: ${said}`);
    assert.match(said.find((l) => l.startsWith('orphan.')), /no such project/);
    assert.match(said.find((l) => l.startsWith('huge.')), /bytes/);
    assert.match(said.find((l) => l.startsWith('adir.')), /not a plain file/);
    assert.equal(3, said.length, `nothing else said: ${said}`);
    // A `known` that throws costs only its file.
    const again = reportsLib.loadNotices(store, { known: (id) => { if (id === 'good') throw new Error('x'); return true; } });
    assert.equal(true, again.has('orphan'));
  } finally { fs.rmSync(store, { recursive: true, force: true }); }
});

/** The daemon's loadReports/saveReports over a scratch store; `logs` collects what it says. */
function reportsBox(store) {
  const logs = [];
  const crypto = require('node:crypto');
  const box = lift(['reportsPath', 'loadReports', 'saveReports'], {
    fs, path, crypto, reportsLib, process, REPORTS_STORE: store, reportsCache: new Map(), log: (l) => logs.push(l),
  });
  return { box, logs };
}

test('reports: a link in place of a store is not followed, said once, and the next write replaces the link, not its target', () => {
  const store = scratch('rlink');
  try {
    const outside = path.join(store, 'outside.txt');
    const theirs = `${JSON.stringify({ id: 'x', at: 1, summary: 'not this project\'s' })}\n`;
    fs.writeFileSync(outside, theirs);
    fs.symlinkSync(outside, path.join(store, 'projL.jsonl'));
    const { box, logs } = reportsBox(store);
    assert.deepEqual([], box.loadReports('projL'), 'the link was followed');
    assert.deepEqual([], box.loadReports('projL'));
    assert.deepEqual([], box.loadReports('projL'));
    assert.equal(1, logs.filter((l) => /projL/.test(l)).length, `said once, not every tick: ${logs}`);
    box.saveReports('projL', [{ id: 'mine', at: 2, summary: 'ours' }]);
    assert.equal(theirs, fs.readFileSync(outside, 'utf8'), 'written through the link');
    assert.equal(false, fs.lstatSync(path.join(store, 'projL.jsonl')).isSymbolicLink());
    assert.deepEqual(['mine'], box.loadReports('projL').map((r) => r.id));
  } finally { fs.rmSync(store, { recursive: true, force: true }); }
});

test('reports: a store past STORE_MAX_BYTES is not read; a FIFO in its place does not hold the tick', () => {
  const store = scratch('rbig');
  try {
    fs.writeFileSync(path.join(store, 'projB.jsonl'), 'x'.repeat(reportsLib.STORE_MAX_BYTES + 1));
    const { box, logs } = reportsBox(store);
    assert.deepEqual([], box.loadReports('projB'));
    assert.equal(1, logs.filter((l) => /projB/.test(l) && /bytes/.test(l)).length, `${logs}`);
    const fifo = path.join(store, 'projF.jsonl');
    if (spawnSync('mkfifo', [fifo]).status !== 0) return;
    const r = spawnSync(process.execPath, [__filename], {
      env: { ...process.env, RP_LOADERS_REPORTS_STORE: store }, timeout: 3000, encoding: 'utf8',
    });
    assert.equal(null, r.signal, 'loadReports blocked on the FIFO until it was killed (the report tick would hang)');
    assert.equal(0, r.status, r.stderr);
  } finally { fs.rmSync(store, { recursive: true, force: true }); }
});

test('the KEEP cap: what is read but unconfirmed outlives what was confirmed read', () => {
  // A digest whose arrival could not be confirmed leaves its reports unread
  // (a plain pull still hands them over), so the cap takes the confirmed first.
  const mk = (id, extra) => ({ id, at: 1, summary: id, deliveredAt: null, ...extra });
  const list = [mk('unsure1', { deliveredAt: 5, unconfirmed: true }), mk('read1', { deliveredAt: 6 }), mk('wait1')];
  const out = reportsLib.addReport(list, mk('new'), 3);
  assert.deepEqual(['unsure1', 'wait1', 'new'], out.map((r) => r.id));
});
