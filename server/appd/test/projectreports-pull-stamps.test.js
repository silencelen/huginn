'use strict';
// A regression test: the fault below is described as it was found; the test holds the fix.
// a lead's pull returns at most PULL_MAX reports, but stamps
// EVERY undelivered one delivered. With more than PULL_MAX waiting, the oldest
// are marked delivered without the lead ever being shown them, and no digest
// brings them later: filed, kept, never handed to the lead.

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

test('a pull never stamps delivered a report it did not return', async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'rp-fix-1-'));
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
      reportRequester: async () => null,
      enqueueSend: (name, text, opts) => { sends.push({ name, text, opts }); return new Promise(() => { }); },
    });
    const t0 = Date.now() - 10 * MIN;
    let list = [];
    for (let i = 0; i < reportsLib.PULL_MAX + 10; i++) list = reportsLib.addReport(list, reportsLib.newReport(p.members[0], { summary: `result ${i}` }, t0 + i));
    box.saveReports(p.id, list);
    const r = { session: 'one-lead', id: `${Date.now()}001-1`, kind: 'pull', args: {}, ts: Date.now(), pid: 4242 };
    fs.mkdirSync(path.join(dir, 'state', reportsLib.REPORTS_DIRNAME, r.session), { recursive: true });
    await box.handleReportRequest(r, {});
    const got = reportsLib.claimAnswer(path.join(dir, 'state'), r.session, r.id);
    const shown = new Set(got.reports.map((x) => x.summary));
    // The oldest waiting first, none passed over; the answer says how many still wait.
    assert.equal(reportsLib.PULL_MAX, got.reports.length);
    assert.equal('result 0', got.reports[0].summary);
    assert.equal(10, got.more);
    const after = box.loadReports(p.id);
    const lostToLead = after.filter((x) => x.deliveredAt && !shown.has(x.summary)).map((x) => x.summary);
    // And no digest will ever bring them.
    box.deliverDigests(Date.now());
    assert.deepEqual(lostToLead, [], `stamped delivered, never shown to the lead (${lostToLead.length}); digests sent after: ${sends.length}`);
  } finally { fs.rmSync(dir, { recursive: true, force: true }); }
});
