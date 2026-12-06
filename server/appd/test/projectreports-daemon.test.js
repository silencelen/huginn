'use strict';
// Reports and the watch, the daemon's half, against main's lost / restore /
// reopen states (G5 step 2 on R-lost, R-restore, R-revive).
//
// The real functions are lifted out of huginn-appd.js (lift-appd.js) and run
// against a scratch store with the world stubbed: the project list, the session
// registry (where `lostAt`, `lostCause` and `restorePending` live), the state
// words and the send queue. What is asserted is who may file and read (B1),
// when the lead is typed (B3), what the watch says about a member lost with its
// server or brought back (B5), and what the store keeps (B6). No tmux, no
// daemon, no /proc.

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

const MIN = 60_000;
const FNS = ['reportsPath', 'loadReports', 'saveReports', 'addLeadNotices', 'setLeadNotices', 'liveNotices', 'forgetWatch',
  'handleReportRequest', 'deliverDigests', 'watchProject'];

const member = (slug, role, extra = {}) => ({ role, name: `${slug}-${role}`, claudeName: `${slug}/${role}`, sessionId: null, spawnedAt: 1000, endedAt: null, ...extra });
function project(slug, status, roles, extra = {}) {
  return {
    id: crypto.randomUUID(), name: slug.toUpperCase(), slug, status,
    lead: member(slug, 'lead'), members: roles.map((r) => (typeof r === 'string' ? member(slug, r) : member(slug, r.role, r))),
    ...extra,
  };
}

/** One daemon process's worth of state over a store [dir] (a second call over the same dir = a restart). */
function daemon(dir, w) {
  const sends = [];
  const logs = [];
  const box = lift(FNS, {
    fs, path, crypto, reportsLib, projectsLib, sessreg, Buffer, process,
    REPORTS_STORE: path.join(dir, 'reports'),
    STATE_DIR: path.join(dir, 'state'),
    reportsCache: new Map(),
    leadNotices: new Map(),
    lastNoticeDigest: new Map(),
    digestInFlight: new Map(),
    projectWatch: new Map(),
    DIGEST_SETTLE_MS: 20_000,
    NOTICE_GAP_MS: 15 * MIN,
    WATCH_QUIET_MS: 10 * MIN,
    WATCH_STALL_MS: 30 * MIN,
    WATCH_WAITING_MS: 15 * MIN,
    WATCH_STARTED_S: 5000,
    log: (l) => logs.push(l),
    listProjects: () => w.projects,
    loadRegistry: () => w.reg,
    readSessionState: (name) => (w.state[name] ? { state: w.state[name], transcript: null } : null),
    pendingSendCount: () => 0,
    sessionBorn: w.born || new Map(),
    lastWorkAt: () => null, lastWorkAtAsync: async () => null,
    sentMessageSinceAsync: require('../lib/transcript').sentMessageSinceAsync,
    reportRequester: async (req) => (w.forged && w.forged.has(req.id) ? 'the request did not come from inside the session its spool names' : null),
    enqueueSend: (name, text, opts) => { const s = { name, text, opts }; sends.push(s); return new Promise((resolve) => { s.resolve = resolve; }); },
  });
  return { box, sends, logs };
}

function world(projects) {
  return { projects, reg: {}, state: {}, forged: new Set() };
}

let n = 0;
function req(session, kind, args = {}) {
  n += 1;
  return { session, id: `${Date.now()}${String(n).padStart(3, '0')}-1`, kind, args, ts: Date.now(), pid: 4242 };
}

/** Run one request through the lifted handler; the answer the spool would carry. */
async function file(d, dir, w, r) {
  fs.mkdirSync(path.join(dir, 'state', reportsLib.REPORTS_DIRNAME, r.session), { recursive: true });
  await d.box.handleReportRequest(r, w.reg);
  return reportsLib.claimAnswer(path.join(dir, 'state'), r.session, r.id);
}

test('B1: only a member of a running project files, only its lead reads; nothing stored for a refusal', async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'rpd-b1-'));
  try {
    const p1 = project('one', 'active', ['api', { role: 'old', endedAt: 1234 }, 'lost']);
    const p2 = project('two', 'active', ['x']);
    const p3 = project('three', 'archived', ['z']);
    const p4 = project('four', 'paused', ['p']);
    const w = world([p1, p2, p3, p4]);
    w.reg['one-lost'] = { name: 'one-lost', lostAt: 100, lostCause: 'oom', restorePending: true };
    const d = daemon(dir, w);
    const refusedFiling = [
      req('stranger', 'report', { summary: 'hi' }),
      req('one-old', 'report', { summary: 'an ended member' }),
      req('one-lost', 'report', { summary: 'lost with the server' }),
      req('one-lead', 'report', { summary: 'the lead filing' }),
      req('three-z', 'report', { summary: 'an archived project' }),
    ];
    for (const r of refusedFiling) {
      const a = await file(d, dir, w, r);
      assert.equal(false, a.filed, `${r.session}: ${JSON.stringify(a)}`);
      assert.ok(a.reason, r.session);
    }
    const forged = req('one-api', 'report', { summary: 'written by somebody else into one-api\'s spool' });
    w.forged.add(forged.id);
    assert.deepEqual({ filed: false, reason: 'the request did not come from inside the session its spool names' }, await file(d, dir, w, forged));
    const pull = req('one-api', 'pull');
    assert.equal(false, (await file(d, dir, w, pull)).ok, 'a member reading');
    for (const p of [p1, p2, p3, p4]) assert.deepEqual([], d.box.loadReports(p.id), `${p.slug}: nothing stored`);

    assert.equal(true, (await file(d, dir, w, req('one-api', 'report', { summary: 'api done' }))).filed);
    assert.equal(true, (await file(d, dir, w, req('two-x', 'report', { summary: 'x done' }))).filed);
    assert.equal(true, (await file(d, dir, w, req('four-p', 'report', { summary: 'paused, still running' }))).filed);
    assert.deepEqual(['api done'], d.box.loadReports(p1.id).map((r) => r.summary), 'no item of another project');
    assert.deepEqual(['x done'], d.box.loadReports(p2.id).map((r) => r.summary));
    // The lead of one project reads its own, never another's.
    const got = await file(d, dir, w, req('one-lead', 'pull'));
    assert.deepEqual(['api done'], got.reports.map((r) => r.summary));
    // Restored: the lost member files again.
    w.reg['one-lost'] = { name: 'one-lost' };
    assert.equal(true, (await file(d, dir, w, req('one-lost', 'report', { summary: 'back' }))).filed);
  } finally { fs.rmSync(dir, { recursive: true, force: true }); }
});

test('B3: a lead lost with its server or being restored is typed nothing; back and idle, ONE digest with everything', async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'rpd-b3-'));
  try {
    const p = project('one', 'active', ['api', 'web']);
    const w = world([p]);
    const d = daemon(dir, w);
    w.state['one-lead'] = 'idle';
    const t0 = Date.now();
    d.box.saveReports(p.id, [
      { ...reportsLib.newReport(p.members[0], { summary: 'api done' }, t0 - MIN) },
      { ...reportsLib.newReport(p.members[1], { summary: 'web blocked', urgent: true }, t0 - MIN) },
    ]);
    d.box.addLeadNotices(p.id, [{ key: `${p.id}\tweb`, role: 'web', name: 'one-web', claudeName: 'one/web', kind: 'ended', forMs: 0, at: t0 - MIN }]);
    w.reg['one-lead'] = { name: 'one-lead', lostAt: 50 };                       // lost, cause not read yet
    d.box.deliverDigests(t0);
    w.reg['one-lead'] = { name: 'one-lead', lostAt: 50, lostCause: 'oom', restorePending: true };   // being restored
    d.box.deliverDigests(t0 + 1000);
    w.reg['one-lead'] = { name: 'one-lead', lostAt: 50, lostCause: 'normal' };  // kept for the route
    d.box.deliverDigests(t0 + 2000);
    assert.equal(0, d.sends.length, 'nothing typed at a lead that is not there, urgent or not');
    w.reg['one-lead'] = { name: 'one-lead' };                                    // back
    d.box.deliverDigests(t0 + 3000);
    d.box.deliverDigests(t0 + 4000);
    assert.equal(1, d.sends.length, 'one digest');
    assert.match(d.sends[0].text, /Project digest: 2 reports and 1 notice/);
    assert.match(d.sends[0].text, /api done/);
    assert.match(d.sends[0].text, /web blocked/);
    assert.match(d.sends[0].text, /one\/web has ended/);
  } finally { fs.rmSync(dir, { recursive: true, force: true }); }
});

test('B3: a busy lead is held; a digest that does not land is put back and goes ONCE later, never twice', async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'rpd-b3b-'));
  try {
    const p = project('one', 'active', ['api', 'web']);
    const w = world([p]);
    const d = daemon(dir, w);
    w.state['one-lead'] = 'running';
    const t0 = Date.now();
    d.box.saveReports(p.id, [reportsLib.newReport(p.members[0], { summary: 'a' }, t0 - MIN), reportsLib.newReport(p.members[1], { summary: 'b' }, t0 - MIN)]);
    d.box.deliverDigests(t0);
    assert.equal(0, d.sends.length, 'busy: held');
    w.state['one-lead'] = 'idle';
    d.box.deliverDigests(t0 + 1000);
    assert.equal(1, d.sends.length, 'two members, one digest');
    d.box.deliverDigests(t0 + 2000);
    assert.equal(1, d.sends.length, 'nothing more while it is in flight');
    assert.deepEqual([], (await file(d, dir, w, req('one-lead', 'pull'))).reports, 'a pull does not take what is in flight');
    d.sends[0].opts.onSettle({ delivered: false, dropped: 'timeout' });
    assert.equal(2, reportsLib.undelivered(d.box.loadReports(p.id)).length, 'put back');
    d.box.deliverDigests(t0 + 3000);
    assert.equal(2, d.sends.length, 'goes once later');
    d.sends[1].opts.onSettle({ delivered: true });
    d.sends[1].opts.onSettle({ delivered: false });   // a late second word changes nothing
    assert.equal(0, reportsLib.undelivered(d.box.loadReports(p.id)).length);
    d.box.deliverDigests(t0 + 60_000);
    assert.equal(2, d.sends.length, 'never twice');
  } finally { fs.rmSync(dir, { recursive: true, force: true }); }
});

test('B6: a restart keeps what was not delivered, a digest in flight included; a corrupt line costs only itself', async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'rpd-b6-'));
  try {
    const p = project('one', 'active', ['api']);
    const w = world([p]);
    w.state['one-lead'] = 'idle';
    const t0 = Date.now();
    const a = daemon(dir, w);
    a.box.saveReports(p.id, [reportsLib.newReport(p.members[0], { summary: 'kept across a restart' }, t0 - MIN)]);
    a.box.deliverDigests(t0);
    assert.equal(1, a.sends.length);   // in flight when the daemon stops: never settled
    // A half-written line (a torn write by hand), a stray tmp beside the store.
    fs.appendFileSync(a.box.reportsPath(p.id), '{"id":"half","summ');
    fs.writeFileSync(`${a.box.reportsPath(p.id)}.123.tmp`, 'garbage');
    const b = daemon(dir, w);
    assert.deepEqual(['kept across a restart'], b.box.loadReports(p.id).map((r) => r.summary));
    b.box.deliverDigests(t0 + 1000);
    assert.equal(1, b.sends.length, 'the restarted daemon delivers it');
    b.sends[0].opts.onSettle({ delivered: true });
    b.box.saveReports(p.id, reportsLib.addReport(b.box.loadReports(p.id), reportsLib.newReport(p.members[0], { summary: 'next' }, t0)));
    assert.deepEqual(['kept across a restart', 'next'], b.box.loadReports(p.id).map((r) => r.summary), 'the corrupt line lost nothing else');
  } finally { fs.rmSync(dir, { recursive: true, force: true }); }
});

test('B5/B6: the watch on main\'s lost, restored and reopened members; old items never re-delivered', async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'rpd-b5-'));
  try {
    const p = project('one', 'active', ['api', 'web']);
    const w = world([p]);
    w.born = new Map([['one-api', 4000], ['one-web', 4000], ['one-lead', 4000]]);
    const d = daemon(dir, w);
    const t0 = Date.now();
    const look = (t) => d.box.watchProject(p, t, w.reg);
    w.state['one-api'] = 'idle'; w.state['one-web'] = 'idle'; w.state['one-lead'] = 'running';
    await look(t0);
    w.state['one-api'] = 'running'; w.state['one-web'] = 'running';
    await look(t0 + MIN);
    // The server dies: both lost; api's restore is under way, web is kept for the route.
    w.reg['one-api'] = { name: 'one-api', lostAt: 77, lostCause: 'oom', restorePending: true };
    w.reg['one-web'] = { name: 'one-web', lostAt: 77, lostCause: 'normal' };
    for (let t = 2; t < 90; t += 5) await look(t0 + t * MIN);
    const said = (d.box.liveNotices(p.id, w.reg)).map((x) => `${x.role}:${x.kind}`).sort();
    assert.deepEqual(['api:lost', 'web:kept'], said, 'once each, never quiet, stalled or gone');
    // api comes back (a new incarnation) before the lead hears: its line is no longer true.
    w.reg['one-api'] = { name: 'one-api' };
    w.born.set('one-api', 9000);
    w.state['one-api'] = 'idle';
    await look(t0 + 91 * MIN);
    await look(t0 + 200 * MIN);
    assert.deepEqual(['web:kept'], d.box.liveNotices(p.id, w.reg).map((x) => `${x.role}:${x.kind}`), 'back: first seen again, not news');
    w.state['one-lead'] = 'idle';
    w.reg['one-lead'] = { name: 'one-lead' };
    d.box.saveReports(p.id, [reportsLib.newReport(p.members[0], { summary: 'filed before the archive' }, t0)]);
    d.box.deliverDigests(t0 + 201 * MIN);
    assert.equal(1, d.sends.length);
    assert.match(d.sends[0].text, /one\/web was lost with the tmux server and stays down until the owner restores it/);
    assert.doesNotMatch(d.sends[0].text, /one\/api (was lost|finished|has ended)/);
    d.sends[0].opts.onSettle({ delivered: true });
    // Archived and reopened: the watch forgets the project; what was delivered stays delivered.
    d.box.forgetWatch(p.id);
    assert.equal(0, [...d.box.projectWatch.keys()].filter((k) => k.startsWith(`${p.id}\t`)).length);
    w.born.set('one-api', 9500); w.born.set('one-web', 9500);
    w.reg['one-web'] = { name: 'one-web' };
    w.state['one-api'] = 'running'; w.state['one-web'] = 'running';
    await look(t0 + 300 * MIN);
    w.state['one-api'] = 'idle'; w.state['one-web'] = 'idle';
    await look(t0 + 301 * MIN);
    await look(t0 + 400 * MIN);
    d.box.deliverDigests(t0 + 401 * MIN);
    assert.equal(1, d.sends.length, 'nothing re-delivered, and a reopened member first seen running is not news');
  } finally { fs.rmSync(dir, { recursive: true, force: true }); }
});
