'use strict';
// A regression test: the fault below is described as it was found; the test holds the fix.
// B5, "never a stale 'quiet' line about it" for a
// member lost with the tmux server. When the SERVER dies, the lead is lost with
// its members. deliverDigests skips a lost lead BEFORE liveNotices prunes, so a
// 'quiet' line queued before the loss is never dropped while the member is lost;
// the member comes back (a first sight), the lead comes back, and the lead is
// typed the pre-loss "finished a turn 10 min ago" line about it.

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
  'deliverDigests', 'watchProject'];
const member = (slug, role) => ({ role, name: `${slug}-${role}`, claudeName: `${slug}/${role}`, sessionId: null, spawnedAt: 1000, endedAt: null });

test('a quiet line queued before the server died is not typed to the lead after both are restored', async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'rp-fix-4-'));
  try {
    const p = { id: crypto.randomUUID(), name: 'ONE', slug: 'one', status: 'active', lead: member('one', 'lead'), members: [member('one', 'api')] };
    const w = { reg: {}, state: { 'one-lead': 'running', 'one-api': 'idle' }, born: new Map([['one-api', 4000], ['one-lead', 4000]]) };
    const sends = [];
    const box = lift(FNS, {
      fs, path, crypto, reportsLib, projectsLib, sessreg, Buffer, process,
      REPORTS_STORE: path.join(dir, 'reports'), STATE_DIR: path.join(dir, 'state'),
      reportsCache: new Map(), leadNotices: new Map(), lastNoticeDigest: new Map(), digestInFlight: new Map(), projectWatch: new Map(),
      DIGEST_SETTLE_MS: 20_000, NOTICE_GAP_MS: 15 * MIN, WATCH_QUIET_MS: 10 * MIN, WATCH_STALL_MS: 30 * MIN, WATCH_WAITING_MS: 15 * MIN,
      WATCH_STARTED_S: 5000, log: () => { }, listProjects: () => [p], loadRegistry: () => w.reg,
      readSessionState: (n) => (w.state[n] ? { state: w.state[n], transcript: null } : null), pendingSendCount: () => 0,
      sessionBorn: w.born, lastWorkAt: () => null, lastWorkAtAsync: async () => null,
      sentMessageSinceAsync: require('../lib/transcript').sentMessageSinceAsync,
      enqueueSend: (name, text, opts) => { sends.push({ name, text, opts }); return new Promise(() => { }); },
    });
    const t0 = Date.now() - 400 * MIN;
    const look = (t) => box.watchProject(p, t, w.reg);
    await look(t0);
    w.state['one-api'] = 'running'; await look(t0 + MIN);
    w.state['one-api'] = 'idle'; await look(t0 + 2 * MIN);
    await look(t0 + 13 * MIN);                      // quiet: queued for the (busy) lead
    box.deliverDigests(t0 + 13 * MIN);
    assert.equal(0, sends.length, 'busy lead: held');
    // The tmux server dies: the lead and the member are lost together; both are restored.
    w.reg['one-api'] = { name: 'one-api', lostAt: 77, lostCause: 'oom', restorePending: true };
    w.reg['one-lead'] = { name: 'one-lead', lostAt: 77, lostCause: 'oom', restorePending: true };
    for (let t = 14; t < 40; t += 2) { await look(t0 + t * MIN); box.deliverDigests(t0 + t * MIN); }
    w.reg['one-api'] = { name: 'one-api' }; w.born.set('one-api', 9000); w.state['one-api'] = 'idle';
    await look(t0 + 41 * MIN); box.deliverDigests(t0 + 41 * MIN);
    w.reg['one-lead'] = { name: 'one-lead' }; w.born.set('one-lead', 9000); w.state['one-lead'] = 'idle';
    box.deliverDigests(t0 + 42 * MIN);
    const typed = sends.map((s) => s.text).join('\n---\n');
    assert.doesNotMatch(typed, /one\/api finished a turn/, `a stale pre-loss line reached the lead:\n${typed}`);
  } finally { fs.rmSync(dir, { recursive: true, force: true }); }
});
