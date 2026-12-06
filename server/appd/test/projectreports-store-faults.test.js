'use strict';
// The report store on a disk that misbehaves (G5 step 2, fix round 4). Each
// fault is said as it was found; the tests hold the fix.
//
//   1. A read error that may pass — out of descriptors (EMFILE, ENFILE), a
//      permission, an I/O error, EAGAIN — was kept under the store's stat key
//      as `unreadable`: every report of that project was refused until a
//      restart. Only a STRUCTURAL problem (past the cap, not a plain file, a
//      link, no line that parses) is kept; any other error is read again at
//      the next look, and said at most once a minute. An lstat that failed was
//      worse: taken for NO store, and the next report written over the store.
//   2. A store that could not be read looked EMPTY to the lead: a pull answered
//      ok with nothing, a digest dropped its `unsure` line as no longer true,
//      and the watch told the lead that a member which had reported "has not
//      reported".
//   3. A stamp that could not be written after a digest landed (a full or
//      read-only disk, or a hand-written store a stamp would push past the
//      cap) left its reports waiting, and the same digest was typed to the lead
//      again every settle period. A pull whose stamp could not be written
//      threw, and was never answered; so did a report that could not be filed.
//
// No disk is filled or remounted: the daemon's functions run lifted
// (lift-appd) over a scratch store whose fs refuses writes under the store
// with EROFS when a test says so; read errors come from node:test's mock of fs,
// limited to the store's own file and restored after each test.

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

const MIN = 60_000;
const FNS = ['reportsPath', 'loadReports', 'saveReports', 'addLeadNotices', 'setLeadNotices', 'liveNotices', 'forgetWatch',
  'handleReportRequest', 'deliverDigests', 'watchProject'];
const member = (slug, role) => ({ role, name: `${slug}-${role}`, claudeName: `${slug}/${role}`, sessionId: null, spawnedAt: 1000, endedAt: null });
const project = (slug) => ({
  id: crypto.randomUUID(), name: slug.toUpperCase(), slug, status: 'active',
  lead: member(slug, 'lead'), members: [member(slug, 'api'), member(slug, 'web')],
});
const errno = (code) => Object.assign(new Error(`${code}: simulated by the test`), { code });
const UNSURE = /may not have arrived/;
// Pasted, its submit not confirmed: the uncertain way (sendTypedNothing false).
const UNCONFIRMED = { delivered: false, submitted: false, result: { ok: true, submitted: false } };

function scratch(t) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'rp-store-faults-'));
  t.after(() => fs.rmSync(dir, { recursive: true, force: true }));
  return dir;
}

/**
 * The daemon's store, request handler, digests and watch over a scratch dir.
 * `w.ro`: every write under the store fails EROFS; `w.full`: a write under the
 * store gets a few bytes out, then fails ENOSPC (both in the sandbox's fs only).
 * `w.state`: each session's state word (none: no session state).
 */
function daemon(dir, p, w = {}) {
  w.reg = w.reg || {};
  w.state = w.state || { [p.lead.name]: 'idle' };
  const logs = [];
  const sends = [];
  const store = path.join(dir, 'reports');
  const under = (f) => path.resolve(String(f)).startsWith(`${store}${path.sep}`);
  const writes = {
    writeFileSync: (f, data, ...a) => {
      if (w.ro && under(f)) throw errno('EROFS');
      if (w.full && under(f)) { fs.writeFileSync(f, String(data).slice(0, 10), ...a); throw errno('ENOSPC'); }
      return fs.writeFileSync(f, data, ...a);
    },
    renameSync: (a, b) => { if (w.ro && under(b)) throw errno('EROFS'); return fs.renameSync(a, b); },
  };
  // Every other call goes to fs as it is at that moment: a test's mock included.
  const sandboxFs = new Proxy(fs, { get: (target, k) => (Object.hasOwn(writes, k) ? writes[k] : Reflect.get(target, k)) });
  const box = lift(FNS, {
    fs: sandboxFs, path, crypto, reportsLib, projectsLib, sessreg, Buffer, process,
    REPORTS_STORE: store, STATE_DIR: path.join(dir, 'state'),
    reportsCache: new Map(), leadNotices: new Map(), lastNoticeDigest: new Map(), digestInFlight: new Map(), projectWatch: new Map(),
    DIGEST_SETTLE_MS: 20_000, NOTICE_GAP_MS: 15 * MIN, WATCH_QUIET_MS: 10 * MIN, WATCH_STALL_MS: 30 * MIN, WATCH_WAITING_MS: 15 * MIN,
    WATCH_STARTED_S: 5000, sessionBorn: new Map(), lastWorkAt: () => null, lastWorkAtAsync: async () => null, sendQueues: new Map(),
    sentMessageSinceAsync: require('../lib/transcript').sentMessageSinceAsync,
    log: (l) => logs.push(String(l)), listProjects: () => [p], loadRegistry: () => w.reg,
    readSessionState: (n) => (w.state[n] ? { state: w.state[n], transcript: null } : null), pendingSendCount: () => 0,
    reportRequester: async () => null,
    enqueueSend: (name, text, opts) => { sends.push({ name, text, opts }); return new Promise(() => { }); },
  });
  let n = 0;
  /** One request through the daemon's own handler: its answer (null: none was written). */
  const ask = async (session, kind, args = {}) => {
    n += 1;
    const r = { session, id: `${Date.now()}${String(n).padStart(3, '0')}-1`, kind, args, ts: Date.now(), pid: 4242 };
    fs.mkdirSync(path.join(dir, 'state', reportsLib.REPORTS_DIRNAME, session), { recursive: true });
    await box.handleReportRequest(r, w.reg);
    return reportsLib.claimAnswer(path.join(dir, 'state'), session, r.id);
  };
  const file = (summary, at) => box.saveReports(p.id,
    reportsLib.addReport(box.loadReports(p.id), reportsLib.newReport(p.members[0], { summary }, at)));
  const onDisk = () => reportsLib.parseStore(fs.readFileSync(box.reportsPath(p.id), 'utf8')).reports;
  return { box, logs, sends, ask, file, onDisk };
}

/**
 * Faults on the store's own file, while set: `open` (its open fails with that
 * code), `read` (a read fails), `lstat`. node:test's mock, restored after the test.
 */
function storeFaults(t, file) {
  const fault = { open: null, read: null, lstat: null, opens: 0 };
  const realOpen = fs.openSync;
  const realRead = fs.readSync;
  const realLstat = fs.lstatSync;
  t.mock.method(fs, 'openSync', function openSync(f, ...a) {
    if (String(f) === file) {
      fault.opens += 1;
      if (fault.open) throw errno(fault.open);
    }
    return realOpen.call(fs, f, ...a);
  });
  t.mock.method(fs, 'readSync', function readSync(...a) {
    if (fault.read) throw errno(fault.read);
    return realRead.apply(fs, a);
  });
  t.mock.method(fs, 'lstatSync', function lstatSync(f, ...a) {
    if (fault.lstat && String(f) === file) throw errno(fault.lstat);
    return realLstat.call(fs, f, ...a);
  });
  return fault;
}

// ------------------------------------------------------------------- item 1

test('1: a read error that may pass is not kept: the next look reads the store again, and a report is filed', async (t) => {
  const p = project('one');
  const d = daemon(scratch(t), p);
  d.file('first', Date.now() - 5 * MIN);
  d.file('second', Date.now() - 4 * MIN);
  const fault = storeFaults(t, d.box.reportsPath(p.id));
  const cases = [...['EMFILE', 'ENFILE', 'EACCES', 'EIO', 'EAGAIN'].map((c) => ['open', c]), ['read', 'EIO'], ['read', 'EAGAIN']];
  for (const [where, code] of cases) {
    d.box.reportsCache.delete(p.id);   // a fresh look at the same file, as after a write
    fault[where] = code;
    let blind;
    try { blind = d.box.loadReports(p.id); } finally { fault[where] = null; }
    assert.ok(blind.unreadable, `${where} ${code}: precondition: the read failed (${JSON.stringify(blind)})`);
    assert.ok(blind.unreadable.includes(code), `${where} ${code}: the reason names the error: ${blind.unreadable}`);
    // The same file, the same stat key: only a remembered answer could differ.
    const again = d.box.loadReports(p.id);
    assert.deepEqual(again.map((r) => r.summary), ['first', 'second'],
      `${where} ${code}: the error passed, but the store is still answered ${JSON.stringify(again.unreadable || again)}: `
      + 'kept under its stat key, every report of the project is refused until a restart');
  }
  const ans = await d.ask('one-api', 'report', { summary: 'third' });
  assert.equal(true, ans && ans.filed, `a report after the error passed: ${JSON.stringify(ans)}`);
  assert.deepEqual(d.box.loadReports(p.id).map((r) => r.summary), ['first', 'second', 'third']);
});

test('1: an lstat that fails is not "no store": nothing is filed over it, and the next look reads it', async (t) => {
  const p = project('one');
  const d = daemon(scratch(t), p);
  d.file('first', Date.now() - 5 * MIN);
  d.file('second', Date.now() - 4 * MIN);
  const fault = storeFaults(t, d.box.reportsPath(p.id));
  fault.lstat = 'EIO';
  let blind;
  let ans;
  try {
    blind = d.box.loadReports(p.id);
    ans = await d.ask('one-api', 'report', { summary: 'third' });
  } finally { fault.lstat = null; }
  assert.ok(blind.unreadable, `an lstat that failed (EIO) answered ${JSON.stringify(blind)}: an EMPTY store`);
  assert.equal(false, ans && ans.filed, `filed over a store nobody could look at: ${JSON.stringify(ans)}`);
  assert.match(ans.reason, /could not be read/);
  assert.deepEqual(d.box.loadReports(p.id).map((r) => r.summary), ['first', 'second'], 'the store is as it was');
});

test('1: a structural problem is still kept under its key (one open, said once); a passing error is said at most once a minute', (t) => {
  const p = project('one');
  const d = daemon(scratch(t), p);
  const file = d.box.reportsPath(p.id);
  fs.mkdirSync(path.dirname(file), { recursive: true });
  fs.writeFileSync(file, Buffer.alloc(reportsLib.STORE_MAX_BYTES + 1, 0x78));
  const fault = storeFaults(t, file);
  for (let i = 0; i < 4; i++) assert.ok(d.box.loadReports(p.id).unreadable, 'past the cap: not read');
  assert.equal(1, fault.opens, 'a store past the cap is looked at once per change of the file, not every tick');
  assert.equal(1, d.logs.filter((l) => l.includes(p.id)).length, `said once: ${d.logs.join('\n')}`);

  // A plain store, then an error that may pass, at every tick for a while: said once.
  fs.writeFileSync(file, reportsLib.serializeStore([reportsLib.newReport(p.members[0], { summary: 'kept' })]));
  d.logs.length = 0;
  fault.open = 'EMFILE';
  try { for (let i = 0; i < 5; i++) assert.ok(d.box.loadReports(p.id).unreadable); } finally { fault.open = null; }
  const said = d.logs.filter((l) => l.includes('EMFILE'));
  assert.equal(1, said.length, `said once, not per look: ${d.logs.join('\n')}`);
  assert.deepEqual(['kept'], d.box.loadReports(p.id).map((r) => r.summary));
  // The minute, on the clock the daemon passes.
  const id = crypto.randomUUID();
  const t0 = 1_000_000;
  assert.equal(true, reportsLib.readErrorDue(id, t0));
  assert.equal(false, reportsLib.readErrorDue(id, t0 + 59_999));
  assert.equal(true, reportsLib.readErrorDue(id, t0 + 60_000));
  assert.equal(true, reportsLib.readErrorDue(crypto.randomUUID(), t0 + 60_001), 'per project');
});

// ------------------------------------------------------------------- item 2

test('2: a pull of a store that cannot be read says so, with the reason, and marks nothing read', async (t) => {
  const p = project('one');
  const d = daemon(scratch(t), p);
  d.file('first', Date.now() - 2 * MIN);
  const fault = storeFaults(t, d.box.reportsPath(p.id));
  fault.open = 'EMFILE';
  let got;
  try { got = await d.ask('one-lead', 'pull'); } finally { fault.open = null; }
  assert.equal(false, got.ok, `answered ${JSON.stringify(got)}: a store that could not be read looked empty to the lead`);
  assert.match(got.reason, /EMFILE/, 'the reason is said');
  assert.match(got.reason, /cannot be read/);
  assert.equal(undefined, got.reports, 'no list that reads as "nothing waits"');
  assert.deepEqual(['first'], reportsLib.unread(d.box.loadReports(p.id)).map((r) => r.summary), 'nothing was marked read');

  // A structural one: the same, and what to expect.
  const q = project('two');
  const e = daemon(scratch(t), q);
  fs.mkdirSync(path.dirname(e.box.reportsPath(q.id)), { recursive: true });
  fs.writeFileSync(e.box.reportsPath(q.id), Buffer.alloc(reportsLib.STORE_MAX_BYTES + 1, 0x78));
  const big = await e.ask('two-lead', 'pull');
  assert.equal(false, big.ok, JSON.stringify(big));
  assert.match(big.reason, /cap/);
});

test('2: while the store cannot be read, the digest neither drops nor says its `unsure` line', async (t) => {
  const p = project('one');
  const d = daemon(scratch(t), p);
  const fault = storeFaults(t, d.box.reportsPath(p.id));
  d.file('first', Date.now() - 3 * MIN);
  d.box.deliverDigests(Date.now());
  assert.equal(1, d.sends.length);
  d.sends[0].opts.onSettle(UNCONFIRMED);   // typed, not confirmed: `first` is unread, an `unsure` line waits

  // The store cannot be read; a member's `ended` line makes a digest of notices go.
  d.box.addLeadNotices(p.id, [{ key: `${p.id}\tgone`, role: 'gone', name: 'one-gone', claudeName: 'one/gone', kind: 'ended', forMs: 0, at: Date.now() - 2 * MIN }]);
  d.box.reportsCache.delete(p.id);   // a fresh look at the file, as after a write
  const opens = fault.opens;
  fault.open = 'EMFILE';
  try { d.box.deliverDigests(Date.now()); } finally { fault.open = null; }
  assert.ok(fault.opens > opens, 'precondition: the digest read the store, and the read failed');
  assert.equal(2, d.sends.length, 'the notice goes');
  assert.doesNotMatch(d.sends[1].text, UNSURE, 'said while the store could not tell whether it still holds');
  d.sends[1].opts.onSettle({ delivered: true });

  // Readable again, `first` still unread: the next digest opens with the line.
  d.file('second', Date.now() - MIN);
  d.box.deliverDigests(Date.now());
  assert.equal(3, d.sends.length);
  assert.match(d.sends[2].text, UNSURE,
    'the `unsure` line was dropped while the store could not be read: `first` is unread and the lead is never told');
  d.sends[2].opts.onSettle({ delivered: true });
  assert.deepEqual(['first'], (await d.ask('one-lead', 'pull')).reports.map((r) => r.summary), 'and `reports` lists it');
});

test('2: the watch never tells the lead "has not reported" from a store it could not read', async (t) => {
  const p = project('one');
  const w = { reg: {}, state: { 'one-api': 'idle', 'one-web': 'idle' } };
  const d = daemon(scratch(t), p, w);
  const fault = storeFaults(t, d.box.reportsPath(p.id));
  const t0 = Date.now() - 60 * MIN;
  const look = (at) => d.box.watchProject(p, at, w.reg);
  const said = () => d.box.liveNotices(p.id, w.reg).map((n) => `${n.role}:${n.kind}`);
  await look(t0);
  // Both run; api files its report in that run, web does not.
  d.box.saveReports(p.id, [reportsLib.newReport(p.members[0], { summary: 'api: done' }, t0 + 20_000)]);
  w.state['one-api'] = 'running';
  w.state['one-web'] = 'running';
  await look(t0 + MIN);
  w.state['one-api'] = 'idle';
  w.state['one-web'] = 'idle';
  await look(t0 + 2 * MIN);
  d.box.reportsCache.delete(p.id);   // a fresh look at the file, as after a write
  const opens = fault.opens;
  fault.open = 'EMFILE';
  try { await look(t0 + 13 * MIN); } finally { fault.open = null; }
  assert.ok(fault.opens > opens, 'precondition: the look read the store, and the read failed');
  assert.deepEqual(said(), [], 'from a store that could not be read, the lead is told a member "has not reported"');
  await look(t0 + 14 * MIN);
  assert.deepEqual(said(), ['web:quiet'], 'once it can be read: the member that did not report, and only it');
});

// ------------------------------------------------------------------- item 3

test('3: a digest that landed is never typed again when its stamp cannot be written; said once; kept by the next write', async (t) => {
  const p = project('one');
  const w = {};
  const d = daemon(scratch(t), p, w);
  d.file('alpha result', Date.now() - 3 * MIN);
  d.box.deliverDigests(Date.now());
  assert.equal(1, d.sends.length);
  d.file('beta result', Date.now() - 2 * MIN);   // filed while that digest is in flight
  w.ro = true;
  d.sends[0].opts.onSettle({ delivered: true }); // landed; its stamp cannot be written
  d.box.deliverDigests(Date.now() + 30_000);
  assert.equal(2, d.sends.length, 'the next report goes');
  assert.doesNotMatch(d.sends[1].text, /alpha/, 'the report of the digest that landed was typed AGAIN');
  assert.match(d.sends[1].text, /beta result/);
  d.sends[1].opts.onSettle({ delivered: true }); // landed; its stamp cannot be written either
  for (let i = 1; i <= 3; i++) d.box.deliverDigests(Date.now() + i * MIN);
  assert.equal(2, d.sends.length, `typed again:\n${d.sends.slice(2).map((s) => s.text).join('\n---\n')}`);
  assert.deepEqual([], (await d.ask('one-lead', 'pull')).reports.map((r) => r.summary), 'both were read');
  assert.equal(1, d.logs.filter((l) => /EROFS/.test(l)).length, `the write failure said once:\n${d.logs.join('\n')}`);

  // Writable again: the next write keeps those stamps.
  w.ro = false;
  const ans = await d.ask('one-api', 'report', { summary: 'gamma result' });
  assert.equal(true, ans.filed, JSON.stringify(ans));
  assert.deepEqual(['alpha result', 'beta result'], d.onDisk().filter((r) => r.deliveredAt).map((r) => r.summary), 'persisted');
  assert.deepEqual(['gamma result'], reportsLib.undelivered(d.onDisk()).map((r) => r.summary));
});

test('3: an unconfirmed digest is never typed again when its stamp would not fit the store; a pull still hands it over', async (t) => {
  const p = project('one');
  const d = daemon(scratch(t), p);
  const file = d.box.reportsPath(p.id);
  // A store this daemon did not write, just under the cap: stamping its reports unconfirmed passes it.
  const list = [0, 1, 2, 3].map((i) => reportsLib.newReport(p.members[0], { summary: `big ${i}` }, Date.now() - 5 * MIN + i));
  const pad = reportsLib.STORE_MAX_BYTES - 16 - Buffer.byteLength(reportsLib.serializeStore(list));
  list[0] = { ...list[0], summary: `big 0${'x'.repeat(pad)}` };
  fs.mkdirSync(path.dirname(file), { recursive: true });
  fs.writeFileSync(file, reportsLib.serializeStore(list));
  const size = fs.statSync(file).size;
  const stamped = Buffer.byteLength(reportsLib.serializeStore(reportsLib.markDelivered(list, list.map((r) => r.id), Date.now(), { unconfirmed: true })));
  assert.ok(size <= reportsLib.STORE_MAX_BYTES && stamped > reportsLib.STORE_MAX_BYTES, `precondition: ${size} B, ${stamped} B stamped`);

  d.box.deliverDigests(Date.now());
  assert.equal(1, d.sends.length);
  d.sends[0].opts.onSettle(UNCONFIRMED);       // uncertain: never to be typed again
  for (let i = 1; i <= 3; i++) d.box.deliverDigests(Date.now() + i * MIN);
  assert.equal(1, d.sends.length, `a digest that may have arrived was typed again:\n${d.sends.slice(1).map((s) => s.text.slice(0, 300)).join('\n---\n')}`);
  const got = await d.ask('one-lead', 'pull');
  assert.deepEqual(['big 0', 'big 1', 'big 2', 'big 3'], got.reports.map((r) => r.summary.slice(0, 5)), 'still unread: a pull hands them over');
});

test('3: a pull whose stamp cannot be written still answers, and no digest types what it handed over', async (t) => {
  const p = project('one');
  const w = {};
  const d = daemon(scratch(t), p, w);
  d.file('first', Date.now() - 3 * MIN);
  w.ro = true;
  let got;
  await assert.doesNotReject(async () => { got = await d.ask('one-lead', 'pull'); }, 'the pull threw on its stamp write');
  assert.ok(got && got.ok, `the pull was not answered: ${JSON.stringify(got)}`);
  assert.deepEqual(['first'], got.reports.map((r) => r.summary));
  for (let i = 1; i <= 3; i++) d.box.deliverDigests(Date.now() + i * MIN);
  assert.equal(0, d.sends.length, 'what the pull handed over was typed to the lead');
});

test('3: a report the store cannot take is refused, saying why — not thrown and left in the spool, no tmp left', async (t) => {
  const p = project('one');
  const w = {};
  const d = daemon(scratch(t), p, w);
  d.file('first', Date.now() - 3 * MIN);
  w.full = true;
  let ans;
  await assert.doesNotReject(async () => { ans = await d.ask('one-api', 'report', { summary: 'second' }); }, 'the request threw');
  assert.equal(false, ans && ans.filed, JSON.stringify(ans));
  assert.match(ans.reason, /ENOSPC/);
  assert.match(ans.reason, /not filed/);
  w.full = false;
  assert.deepEqual(['first'], d.box.loadReports(p.id).map((r) => r.summary));
  assert.deepEqual([], fs.readdirSync(path.dirname(d.box.reportsPath(p.id))).filter((f) => f.endsWith('.tmp')),
    'a half-written tmp is left on the full disk');
});
