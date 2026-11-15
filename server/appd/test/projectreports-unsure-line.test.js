'use strict';
// The `unsure` line is true when it is TYPED (a hostile check of G5 step 2, fix
// round 2, and what fix round 3 made true): it goes only while reports of the
// digest it speaks of are still unread, and never after a digest of notices
// alone, whose lines no `reports` call lists. The first test is the check as
// it was found:
//
// A digest settles typed-but-unconfirmed: its reports are unread-unconfirmed and
// an `unsure` notice waits for the next digest. The lead pulls in between (the
// tool is there to be used at any time): those reports are now READ. The next
// digest still opens with "`reports` lists what you have not read yet, that
// digest's reports included" — and a plain pull lists none of them. Nothing
// re-checks the `unsure` line against the reports it is about (noticesNow keeps
// it as it is). The same line goes after a NOTICE-only digest that settled
// unconfirmed, whose lines no `reports` call lists at all.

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

test('after a pull read the unconfirmed digest\'s reports, the next digest does not say `reports` lists them', async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'rp-check-s2fix2-2-'));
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
    const file = (summary, at) => box.saveReports(p.id, reportsLib.addReport(box.loadReports(p.id), reportsLib.newReport(p.members[0], { summary }, at)));
    let n = 0;
    const pull = async (args) => {
      n += 1;
      const r = { session: 'one-lead', id: `${Date.now()}${String(n).padStart(3, '0')}-1`, kind: 'pull', args, ts: Date.now(), pid: 4242 };
      fs.mkdirSync(path.join(dir, 'state', reportsLib.REPORTS_DIRNAME, r.session), { recursive: true });
      await box.handleReportRequest(r, {});
      return reportsLib.claimAnswer(path.join(dir, 'state'), r.session, r.id);
    };

    file('first result', Date.now() - 2 * MIN);
    box.deliverDigests(Date.now());
    assert.equal(1, sends.length);
    // Pasted, its submit not confirmed: unread-unconfirmed, an `unsure` line waits.
    sends[0].opts.onSettle({ delivered: false, submitted: false, result: { ok: true, submitted: false } });

    // The lead reads them anyway.
    assert.deepEqual(['first result'], (await pull({})).reports.map((x) => x.summary));

    file('second result', Date.now() - MIN);
    box.deliverDigests(Date.now());
    assert.equal(2, sends.length);
    const promised = /that digest's reports included/.test(sends[1].text);
    const listed = (await pull({})).reports.map((x) => x.summary);
    assert.ok(!promised || listed.includes('first result'),
      `the digest says "\`reports\` lists what you have not read yet, that digest's reports included"; `
      + `a plain pull now lists ${JSON.stringify(listed)} — that digest's reports were read before the line was typed`);
  } finally { fs.rmSync(dir, { recursive: true, force: true }); }
});

// ---------------------------------------------------------------- fix round 3

/** The daemon's digest path over a scratch dir: what it typed (`sends`), a member's report (`file`), the lead's pull. */
function rig(dir) {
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
  const file = (summary, at) => box.saveReports(p.id, reportsLib.addReport(box.loadReports(p.id), reportsLib.newReport(p.members[0], { summary }, at)));
  let n = 0;
  const pull = async (args) => {
    n += 1;
    const r = { session: 'one-lead', id: `${Date.now()}${String(n).padStart(3, '0')}-1`, kind: 'pull', args, ts: Date.now(), pid: 4242 };
    fs.mkdirSync(path.join(dir, 'state', reportsLib.REPORTS_DIRNAME, r.session), { recursive: true });
    await box.handleReportRequest(r, {});
    return reportsLib.claimAnswer(path.join(dir, 'state'), r.session, r.id);
  };
  return { p, box, sends, file, pull };
}
/** Pasted, its submit not confirmed (sendTypedNothing false): the digest settles `unsure`. */
const UNSURE = { delivered: false, submitted: false, result: { ok: true, submitted: false } };
const UNSURE_LINE = /may not have arrived/;

test('while the unconfirmed digest\'s reports are still unread, the next digest says so — once', async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'rp-unsure-kept-'));
  try {
    const { p, box, sends, file, pull } = rig(dir);
    file('first result', Date.now() - 2 * MIN);
    box.deliverDigests(Date.now());
    sends[0].opts.onSettle(UNSURE);
    file('second result', Date.now() - MIN);
    box.deliverDigests(Date.now());
    assert.equal(2, sends.length);
    assert.match(sends[1].text, UNSURE_LINE, 'nothing read it yet: the line is true, and it goes');
    assert.deepEqual((await pull({})).reports.map((x) => x.summary), ['first result'],
      'and `reports` does list that digest\'s report (the one in flight comes in its own digest)');
    sends[1].opts.onSettle({ delivered: true });
    file('third result', Date.now() - MIN);
    box.deliverDigests(Date.now());
    assert.equal(3, sends.length);
    assert.doesNotMatch(sends[2].text, UNSURE_LINE, 'said once, not in every digest after');
    assert.ok(p);
  } finally { fs.rmSync(dir, { recursive: true, force: true }); }
});

test('a digest of NOTICES alone that may not have arrived gets no `unsure` line: `reports` lists no notices', async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'rp-unsure-notices-'));
  try {
    const { p, box, sends, file } = rig(dir);
    const old = Date.now() - 2 * MIN;
    box.addLeadNotices(p.id, [reportsLib.endedNotice(p.members[0], projectsLib.absenceKey(p.id, 'api'), old)]);
    box.deliverDigests(Date.now());
    assert.equal(1, sends.length, 'precondition: a digest of one notice');
    assert.match(sends[0].text, /has ended/);
    sends[0].opts.onSettle(UNSURE);
    file('a later result', Date.now() - MIN);
    box.deliverDigests(Date.now());
    assert.equal(2, sends.length);
    assert.doesNotMatch(sends[1].text, UNSURE_LINE,
      'the line would point at `reports` for a digest whose lines `reports` never lists');
  } finally { fs.rmSync(dir, { recursive: true, force: true }); }
});
