'use strict';
// The report store's byte cap (a hostile check of G5 step 2, fix round 2, and
// what fix round 3 made true).
//
// The first test is the check as it was found: a lone surrogate is ONE code unit
// that JSON writes as SIX bytes (\ud800). argsProblem accepts a summary of
// SUMMARY_MAX and a path of PATH_MAX of them, and the request fits
// REQ_MAX_BYTES; KEEP such lines were ~4.6 MB, past the 4 MiB cap. loadReports
// then refused the store as "past the cap" and answered [], and
// handleReportRequest filed the next report as addReport([], it): the store was
// rewritten with that one line, and every earlier report, unread ones included,
// was gone.
//
// The fix, one test each below: (a) text and path are made well-formed where
// they are accepted (a lone surrogate becomes U+FFFD, 3 bytes); (b) the daemon
// never WRITES a store it could not read back: the oldest reports the lead has
// read go first, an unread one never, and a report that would not fit beside
// the unread ones is refused, saying so; (c) a store that cannot be read (too
// big, every line corrupt, not a plain file) is never taken for an empty one:
// nothing new is filed for that project, it is said once, and the file is kept.

require('./no-owner-contact');
const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');
const reportsLib = require('../lib/projectreports');
const projectsLib = require('../lib/projects');
const sessreg = require('../lib/session-registry');
const { lift } = require('./lift-appd');

const FNS = ['reportsPath', 'loadReports', 'saveReports', 'handleReportRequest'];
const member = (slug, role) => ({ role, name: `${slug}-${role}`, claudeName: `${slug}/${role}`, sessionId: null, spawnedAt: 1000, endedAt: null });

test('reports the daemon accepted are read back, and one more report never wipes the store', async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'rp-check-s2fix2-1-'));
  try {
    const p = { id: crypto.randomUUID(), name: 'ONE', slug: 'one', status: 'active', lead: member('one', 'lead'), members: [member('one', 'api')] };
    const box = lift(FNS, {
      fs, path, crypto, reportsLib, projectsLib, sessreg, Buffer, process,
      REPORTS_STORE: path.join(dir, 'reports'), STATE_DIR: path.join(dir, 'state'),
      reportsCache: new Map(), digestInFlight: new Map(),
      log: () => { }, listProjects: () => [p], reportRequester: async () => null,
    });
    // Within every limit the daemon sets on a report.
    const args = { summary: '\ud800'.repeat(reportsLib.SUMMARY_MAX), path: `/${'\ud800'.repeat(reportsLib.PATH_MAX - 1)}` };
    assert.equal(null, reportsLib.argsProblem('report', args), 'accepted by argsProblem');
    const req = JSON.stringify({ v: 1, kind: 'report', args, ts: Date.now(), pid: 4242 });
    assert.ok(Buffer.byteLength(req) <= reportsLib.REQ_MAX_BYTES, `the request (${Buffer.byteLength(req)} B) fits the spool cap`);

    // The store as the daemon writes it, one accepted report at a time (built in
    // memory here: KEEP real round trips would rewrite ~4 MB each time).
    let list = [];
    for (let i = 0; i < reportsLib.KEEP; i++) list = reportsLib.addReport(list, reportsLib.newReport(p.members[0], args, Date.now() - 10_000 + i));
    box.saveReports(p.id, list);
    const bytes = fs.statSync(box.reportsPath(p.id)).size;

    // One more report, filed through the daemon's own handler.
    const r = { session: 'one-api', id: `${Date.now()}001-1`, kind: 'report', args: { summary: 'the real result' }, ts: Date.now(), pid: 4242 };
    fs.mkdirSync(path.join(dir, 'state', reportsLib.REPORTS_DIRNAME, r.session), { recursive: true });
    await box.handleReportRequest(r, {});
    assert.equal(true, reportsLib.claimAnswer(path.join(dir, 'state'), r.session, r.id).filed);

    const after = box.loadReports(p.id);
    assert.equal(reportsLib.KEEP, after.length,
      `a store of ${bytes} B of accepted reports (cap ${reportsLib.STORE_MAX_BYTES} B) was refused, and filing one more `
      + `left ${after.length} report(s) of ${reportsLib.KEEP}`);
  } finally { fs.rmSync(dir, { recursive: true, force: true }); }
});

// ---------------------------------------------------------------- fix round 3

const HI = String.fromCharCode(0xd800);           // a lone high surrogate
const LO = String.fromCharCode(0xdc00);           // a lone low surrogate
const REPL = String.fromCharCode(0xfffd);         // what either becomes
const PAIR = String.fromCodePoint(0x1f600);       // a real pair: kept
const CAP = reportsLib.STORE_MAX_BYTES;

/** The daemon's store and request handler over a scratch dir; `logs` is what it said. */
function daemonBox(dir, p) {
  const logs = [];
  const box = lift(FNS, {
    fs, path, crypto, reportsLib, projectsLib, sessreg, Buffer, process,
    REPORTS_STORE: path.join(dir, 'reports'), STATE_DIR: path.join(dir, 'state'),
    reportsCache: new Map(), digestInFlight: new Map(),
    log: (l) => logs.push(l), listProjects: () => [p], reportRequester: async () => null,
  });
  return { box, logs };
}
let asked = 0;
/** One request through the daemon's own handler: its answer. */
async function ask(box, dir, session, kind, args) {
  asked += 1;
  const r = { session, id: `${Date.now()}${String(asked).padStart(3, '0')}-1`, kind, args, ts: Date.now(), pid: 4242 };
  fs.mkdirSync(path.join(dir, 'state', reportsLib.REPORTS_DIRNAME, session), { recursive: true });
  await box.handleReportRequest(r, {});
  return reportsLib.claimAnswer(path.join(dir, 'state'), session, r.id);
}
const lineBytes = (r) => Buffer.byteLength(JSON.stringify(r)) + 1;
const storeBytes = (list) => list.reduce((n, r) => n + lineBytes(r), 0);
/**
 * A line as a store written before the cleaning (or edited by hand) holds it:
 * lone surrogates, six bytes each in JSON. `units` sets its size.
 */
const legacy = (i, units, extra = {}) => ({
  id: `old${i}`, role: 'api', name: 'one-api', claudeName: 'one/api', at: 1000 + i,
  summary: HI.repeat(units), path: null, urgent: false, deliveredAt: null, ...extra,
});
/**
 * Legacy lines filled to between `low` and `high` bytes, the last one sized to
 * land there. ~15 KB a line (a summary and a path of lone surrogates), so a
 * store near the cap holds fewer than KEEP and the count cap never comes in.
 */
function fillTo(low, high, extra = () => ({})) {
  const full = (k) => legacy(k, reportsLib.SUMMARY_MAX, { path: `/${LO.repeat(reportsLib.PATH_MAX - 1)}`, ...extra(k) });
  const list = [];
  let i = 0;
  while (storeBytes(list) + lineBytes(full(i)) <= low) { list.push(full(i)); i += 1; }
  const room = high - storeBytes(list);
  let best = null;
  for (const v of [0, reportsLib.PATH_MAX - 1]) {
    for (let u = reportsLib.SUMMARY_MAX; u >= 0; u--) {
      const r = legacy(i, u, { ...(v ? { path: `/${LO.repeat(v)}` } : {}), ...extra(i) });
      if (lineBytes(r) <= room) { if (!best || lineBytes(r) > lineBytes(best)) best = r; break; }
    }
  }
  list.push(best);
  const n = storeBytes(list);
  assert.ok(n > low && n <= high && list.length < reportsLib.KEEP, `filled to ${n} B in ${list.length} lines, wanted (${low}, ${high}]`);
  return list;
}
const newProject = () => ({ id: crypto.randomUUID(), name: 'ONE', slug: 'one', status: 'active', lead: member('one', 'lead'), members: [member('one', 'api')] });

test('(a) a lone surrogate is stored as U+FFFD: in a summary, in a path, and where the length cap splits a pair', () => {
  assert.equal(reportsLib.cleanSummary(`a${HI}b${LO}c`), `a${REPL}b${REPL}c`);
  assert.equal(reportsLib.cleanPath(`/x/${LO}/y${HI}`), `/x/${REPL}/y${REPL}`);
  assert.equal(reportsLib.cleanSummary(`kept whole: ${PAIR}`), `kept whole: ${PAIR}`, 'a real pair stays a pair');
  const split = reportsLib.cleanSummary(`${'x'.repeat(reportsLib.SUMMARY_MAX - 1)}${PAIR}`);
  assert.equal(split.length, reportsLib.SUMMARY_MAX);
  assert.equal(split[split.length - 1], REPL, 'the half of a pair the cap leaves is not stored as a lone surrogate');
  const r = reportsLib.newReport(member('one', 'api'), { summary: HI.repeat(reportsLib.SUMMARY_MAX), path: `/${LO.repeat(reportsLib.PATH_MAX - 1)}` });
  assert.ok(r.summary.isWellFormed() && r.path.isWellFormed(), 'the report as stored is well-formed');
  const bytes = lineBytes(r);
  assert.ok(bytes <= 3 * (reportsLib.SUMMARY_MAX + reportsLib.PATH_MAX) + 512, `${bytes} B: 3 bytes a code unit at worst`);
  assert.ok(reportsLib.KEEP * bytes < CAP, `KEEP of the largest accepted line (${reportsLib.KEEP} x ${bytes} B) fit under the cap`);
});

test('(b) the daemon never writes a store past the cap: the oldest READ reports go first, an unread one never', () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'rp-cap-b1-'));
  try {
    const p = newProject();
    const { box, logs } = daemonBox(dir, p);
    // Past the cap by ~4 lines; the first 10 were read by the lead (confirmed), 10 more are unconfirmed.
    const list = fillTo(CAP + 50_000, CAP + 60_000, (i) => (i < 10 ? { deliveredAt: 5000 + i }
      : i < 20 ? { deliveredAt: 6000 + i, unconfirmed: true } : {}));
    box.saveReports(p.id, list);
    const size = fs.statSync(box.reportsPath(p.id)).size;
    assert.ok(size <= CAP, `written ${size} B, past the ${CAP} B cap: the next read refuses the store`);
    const back = box.loadReports(p.id);
    const gone = list.filter((r) => !back.some((x) => x.id === r.id)).map((r) => r.id);
    assert.ok(gone.length >= 1 && gone.length <= 10, `dropped ${JSON.stringify(gone)}`);
    assert.deepEqual(gone, list.slice(0, gone.length).map((r) => r.id), 'the OLDEST read ones went, in order');
    assert.equal(0, reportsLib.unread(list).filter((r) => !back.some((x) => x.id === r.id)).length, 'no unread report was dropped');
    assert.ok(logs.some((l) => /dropped|cap/.test(l)), `it said so: ${logs}`);
  } finally { fs.rmSync(dir, { recursive: true, force: true }); }
});

test('(b) a store of UNREAD reports that would pass the cap is not written, and a report that would push it there is refused, saying so', async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'rp-cap-b2-'));
  try {
    const p = newProject();
    const { box, logs } = daemonBox(dir, p);
    // Unread only, just under the cap: the daemon wrote nothing of this, but it reads it.
    const near = fillTo(CAP - 3_000, CAP - 1_000);
    fs.mkdirSync(path.join(dir, 'reports'), { recursive: true });
    fs.writeFileSync(box.reportsPath(p.id), reportsLib.serializeStore(near));
    const before = fs.readFileSync(box.reportsPath(p.id));
    assert.equal(near.length, box.loadReports(p.id).length, 'precondition: readable');

    // A written store past the cap would be refused at the next read: not written at all.
    const over = [...near, legacy(9999, 1500)];
    assert.equal(false, box.saveReports(p.id, over), 'saveReports says it did not write');
    assert.ok(before.equals(fs.readFileSync(box.reportsPath(p.id))), 'the store on disk is as it was');

    // One more report from a member: it does not fit beside the unread ones.
    const ans = await ask(box, dir, 'one-api', 'report', { summary: `the real result ${'r'.repeat(1400)}`, path: `/${'p'.repeat(900)}` });
    assert.equal(false, ans.filed, JSON.stringify(ans));
    assert.match(ans.reason, /not filed/, 'the answer says it was not filed');
    assert.match(ans.reason, /not read/, 'and why: the lead has not read what fills the store');
    assert.ok(before.equals(fs.readFileSync(box.reportsPath(p.id))), 'nothing was dropped to make room');
    assert.equal(near.length, box.loadReports(p.id).length);
    assert.ok(logs.some((l) => /not filed|full/.test(l)), `the daemon said so: ${logs}`);
  } finally { fs.rmSync(dir, { recursive: true, force: true }); }
});

test('(c) a store that cannot be read is never taken for an empty one: nothing is filed, it is said once, the file is kept', async () => {
  const kinds = {
    'too big': (file) => fs.writeFileSync(file, `${JSON.stringify(legacy(1, 10))}\n${'x'.repeat(CAP)}\n`),
    'every line corrupt': (file) => fs.writeFileSync(file, 'not a report\n{"half":\n'),
    'a folder': (file) => { fs.mkdirSync(file); fs.writeFileSync(path.join(file, 'inside'), 'theirs'); },
  };
  for (const [kind, make] of Object.entries(kinds)) {
    const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'rp-cap-c-'));
    try {
      const p = newProject();
      const { box, logs } = daemonBox(dir, p);
      fs.mkdirSync(path.join(dir, 'reports'), { recursive: true });
      const file = box.reportsPath(p.id);
      make(file);
      const snap = () => (fs.statSync(file).isDirectory() ? fs.readdirSync(file).join(',') : fs.readFileSync(file).toString('base64'));
      const before = snap();
      for (let k = 0; k < 2; k++) {
        const ans = await ask(box, dir, 'one-api', 'report', { summary: `result ${k}` });
        assert.equal(false, ans.filed, `${kind}: ${JSON.stringify(ans)}`);
        assert.match(ans.reason, /could not be read/, `${kind}: the answer says why`);
        assert.match(ans.reason, /not filed/, `${kind}: and that nothing was filed`);
      }
      assert.equal(before, snap(), `${kind}: the store is kept exactly as it was`);
      assert.equal(1, logs.filter((l) => l.includes(p.id)).length, `${kind}: said once, not per request: ${logs}`);
    } finally { fs.rmSync(dir, { recursive: true, force: true }); }
  }
});

test('(c) a store with SOME bad lines is still read: the good ones are kept and the next report is filed', async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'rp-cap-c2-'));
  try {
    const p = newProject();
    const { box } = daemonBox(dir, p);
    fs.mkdirSync(path.join(dir, 'reports'), { recursive: true });
    fs.writeFileSync(box.reportsPath(p.id), `${JSON.stringify(legacy(1, 3))}\nhalf a li\n${JSON.stringify(legacy(2, 3))}\n`);
    const ans = await ask(box, dir, 'one-api', 'report', { summary: 'the next result' });
    assert.equal(true, ans.filed, JSON.stringify(ans));
    assert.deepEqual(['old1', 'old2', ans.id], box.loadReports(p.id).map((r) => r.id));
  } finally { fs.rmSync(dir, { recursive: true, force: true }); }
});
