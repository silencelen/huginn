'use strict';
// A regression test: the fault below is described as it was found; the test holds the fix.
// B5 "no line for a member that reported or messaged since its
// work began". The watch looks once per reconcile pass (60 s), and a run's
// clock (`runAt`, and `runOffset` for SendMessage) starts at the LOOK that first
// sees it running, not where the run began. A member that reports early in a
// run, before the next look, is later told to the lead as having finished a
// turn "and has not reported or messaged since it started that work".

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
const FNS = ['reportsPath', 'loadReports', 'saveReports', 'addLeadNotices', 'setLeadNotices', 'liveNotices', 'forgetWatch', 'watchProject'];
const member = (slug, role) => ({ role, name: `${slug}-${role}`, claudeName: `${slug}/${role}`, sessionId: null, spawnedAt: 1000, endedAt: null });

test('a member that reported during the run is not called quiet because the watch saw the run late', async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'rp-fix-6-'));
  try {
    const p = { id: crypto.randomUUID(), name: 'ONE', slug: 'one', status: 'active', lead: member('one', 'lead'), members: [member('one', 'api')] };
    const w = { reg: {}, state: { 'one-api': 'idle' }, born: new Map([['one-api', 4000]]) };
    const box = lift(FNS, {
      fs, path, crypto, reportsLib, projectsLib, sessreg, Buffer, process,
      REPORTS_STORE: path.join(dir, 'reports'), STATE_DIR: path.join(dir, 'state'),
      reportsCache: new Map(), leadNotices: new Map(), lastNoticeDigest: new Map(), digestInFlight: new Map(), projectWatch: new Map(),
      WATCH_QUIET_MS: 10 * MIN, WATCH_STALL_MS: 30 * MIN, WATCH_WAITING_MS: 15 * MIN, WATCH_STARTED_S: 5000,
      log: () => { }, listProjects: () => [p], loadRegistry: () => w.reg,
      readSessionState: (n) => (w.state[n] ? { state: w.state[n], transcript: null } : null),
      sessionBorn: w.born, lastWorkAt: () => null, lastWorkAtAsync: async () => null,
      sentMessageSinceAsync: require('../lib/transcript').sentMessageSinceAsync,
    });
    const t0 = Date.now() - 60 * MIN;
    const look = (t) => box.watchProject(p, t, w.reg);
    await look(t0);                                   // idle
    // t0+10 s: the lead's task starts a run (between looks). t0+20 s: it files its report.
    box.saveReports(p.id, [reportsLib.newReport(p.members[0], { summary: 'api: done, details in the file' }, t0 + 20_000)]);
    w.state['one-api'] = 'running';
    await look(t0 + MIN);                             // the first look that sees the run
    w.state['one-api'] = 'idle';
    await look(t0 + 2 * MIN);
    await look(t0 + 13 * MIN);
    const said = box.liveNotices(p.id, w.reg).map((n) => `${n.role}:${n.kind}`);
    assert.deepEqual(said, [], 'it reported in that run, yet the lead is told it did not');
  } finally { fs.rmSync(dir, { recursive: true, force: true }); }
});
