'use strict';
// A digest typed but not confirmed stamps its reports delivered-unconfirmed:
// never typed again, and still UNREAD — a plain pull hands over waiting and
// unconfirmed reports alike, oldest first, 50 at a time with `more`, and stamps
// them confirmed. The next digest's line says exactly that ("`reports` lists
// what you have not read yet"); `all: true` keeps its meaning (the newest 50).
//
// From a hostile check (G5 step 2, fix round 2): a lead busy long
// enough to collect more than 50 got one digest; its send was unconfirmed, and
// the line pointed at `all: true`, which answers only the newest 50: the oldest
// were never typed again and no pull could list them. The check asserted that
// `all: true` lists all 60; the order keeps `all: true` as "the newest 50" and
// makes the PLAIN pull reach them, so the lead here does what the new line says.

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
  'handleReportRequest', 'deliverDigests'];
const member = (slug, role) => ({ role, name: `${slug}-${role}`, claudeName: `${slug}/${role}`, sessionId: null, spawnedAt: 1000, endedAt: null });

test('every report of an unconfirmed digest can still be listed, as its line says', async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'rp-unconfirmed-pull-'));
  try {
    const p = { id: crypto.randomUUID(), name: 'ONE', slug: 'one', status: 'active', lead: member('one', 'lead'), members: [member('one', 'api')] };
    const sends = [];
    const box = lift(FNS, {
      fs, path, crypto, reportsLib, projectsLib, sessreg, Buffer, process,
      REPORTS_STORE: path.join(dir, 'reports'), STATE_DIR: path.join(dir, 'state'),
      reportsCache: new Map(), leadNotices: new Map(), lastNoticeDigest: new Map(), digestInFlight: new Map(), projectWatch: new Map(),
      DIGEST_SETTLE_MS: 20_000, NOTICE_GAP_MS: 15 * MIN,
      log: () => { }, listProjects: () => [p], loadRegistry: () => ({}),
      readSessionState: () => ({ state: 'idle', transcript: null }), pendingSendCount: () => 0,
      reportRequester: async () => null, sendQueues: new Map(),
      enqueueSend: (name, text, opts) => { sends.push({ name, text, opts }); return new Promise(() => { }); },
    });
    // The lead was busy for a long while: 60 reports wait.
    const t0 = Date.now() - 30 * MIN;
    let list = [];
    for (let i = 0; i < reportsLib.PULL_MAX + 10; i++) list = reportsLib.addReport(list, reportsLib.newReport(p.members[0], { summary: `result ${i}` }, t0 + i));
    box.saveReports(p.id, list);

    box.deliverDigests(Date.now());
    assert.equal(1, sends.length);
    assert.match(sends[0].text, /result 0\b/, 'the one digest carries all 60');
    // Pasted, submit not confirmed: counted delivered, unconfirmed; never typed again.
    sends[0].opts.onSettle({ delivered: false, submitted: false, result: { ok: true, submitted: false } });
    assert.ok(box.loadReports(p.id).every((r) => r.deliveredAt && r.unconfirmed === true));

    let n = 0;
    const pull = async (args) => {
      n += 1;
      const r = { session: 'one-lead', id: `${Date.now()}${String(n).padStart(3, '0')}-1`, kind: 'pull', args, ts: Date.now(), pid: 4242 };
      fs.mkdirSync(path.join(dir, 'state', reportsLib.REPORTS_DIRNAME, r.session), { recursive: true });
      await box.handleReportRequest(r, {});
      return reportsLib.claimAnswer(path.join(dir, 'state'), r.session, r.id);
    };

    // The next digest goes with a fresh report, and says what is true.
    box.saveReports(p.id, reportsLib.addReport(box.loadReports(p.id), reportsLib.newReport(p.members[0], { summary: 'fresh one' }, Date.now() - MIN)));
    box.deliverDigests(Date.now());
    assert.equal(2, sends.length);
    assert.match(sends[1].text, /may not have arrived/);
    assert.match(sends[1].text, /`reports` lists what you have not read yet/);
    assert.doesNotMatch(sends[1].text, /"all"|all: ?true/, 'no promise about all: true');
    assert.doesNotMatch(sends[1].text, /result \d+/, 'the unconfirmed ones are never typed again');
    sends[1].opts.onSettle({ delivered: true, submitted: true });

    // The lead does what the line says: `reports`, and again while `more`.
    const first = await pull({});
    assert.deepEqual(Array.from({ length: 50 }, (_, i) => `result ${i}`), first.reports.map((x) => x.summary), 'oldest first, 50');
    assert.equal(10, first.more);
    assert.ok(first.reports.every((x) => x.unconfirmed === true), 'said as they stood: in a digest not confirmed');
    const second = await pull({});
    assert.deepEqual(Array.from({ length: 10 }, (_, i) => `result ${i + 50}`), second.reports.map((x) => x.summary));
    assert.equal(0, second.more);
    assert.deepEqual([], (await pull({})).reports, 'read once');

    const shown = new Set([...first.reports, ...second.reports].map((x) => x.summary));
    const unreachable = box.loadReports(p.id).filter((x) => x.summary !== 'fresh one' && !shown.has(x.summary)).map((x) => x.summary);
    assert.deepEqual([], unreachable, 'reports of the unconfirmed digest no pull can list (and none will be typed again)');
    assert.ok(box.loadReports(p.id).every((r) => r.deliveredAt && r.unconfirmed !== true), 'a pull stamps them confirmed');
    box.deliverDigests(Date.now() + 60 * MIN);
    assert.equal(2, sends.length, 'nothing is typed again');

    // all:true keeps its meaning: the newest 50, whatever they are.
    const recent = await pull({ all: true });
    assert.deepEqual([...Array.from({ length: 49 }, (_, i) => `result ${i + 11}`), 'fresh one'], recent.reports.map((x) => x.summary));
    assert.equal(0, recent.more);
  } finally { fs.rmSync(dir, { recursive: true, force: true }); }
});

test('all:true hands over the newest 50 and stamps the unread among them; `more` counts the unread it left', async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'rp-unconfirmed-all-'));
  try {
    const p = { id: crypto.randomUUID(), name: 'ONE', slug: 'one', status: 'active', lead: member('one', 'lead'), members: [member('one', 'api')] };
    const box = lift(FNS, {
      fs, path, crypto, reportsLib, projectsLib, sessreg, Buffer, process,
      REPORTS_STORE: path.join(dir, 'reports'), STATE_DIR: path.join(dir, 'state'),
      reportsCache: new Map(), leadNotices: new Map(), lastNoticeDigest: new Map(), digestInFlight: new Map(), projectWatch: new Map(),
      log: () => { }, listProjects: () => [p], reportRequester: async () => null,
    });
    const t0 = Date.now() - 30 * MIN;
    let list = [];
    for (let i = 0; i < 60; i++) list = reportsLib.addReport(list, reportsLib.newReport(p.members[0], { summary: `result ${i}` }, t0 + i));
    box.saveReports(p.id, reportsLib.markDelivered(list, list.map((r) => r.id), t0 + 100, { unconfirmed: true }));
    let n = 0;
    const pull = async (args) => {
      n += 1;
      const r = { session: 'one-lead', id: `${Date.now()}${String(n).padStart(3, '0')}-1`, kind: 'pull', args, ts: Date.now(), pid: 4242 };
      fs.mkdirSync(path.join(dir, 'state', reportsLib.REPORTS_DIRNAME, r.session), { recursive: true });
      await box.handleReportRequest(r, {});
      return reportsLib.claimAnswer(path.join(dir, 'state'), r.session, r.id);
    };
    const recent = await pull({ all: true });
    assert.deepEqual(Array.from({ length: 50 }, (_, i) => `result ${i + 10}`), recent.reports.map((x) => x.summary));
    assert.equal(10, recent.more, 'the ten oldest are still unread');
    const rest = await pull({});
    assert.deepEqual(Array.from({ length: 10 }, (_, i) => `result ${i}`), rest.reports.map((x) => x.summary), 'nothing handed twice');
    assert.equal(0, rest.more);
  } finally { fs.rmSync(dir, { recursive: true, force: true }); }
});
