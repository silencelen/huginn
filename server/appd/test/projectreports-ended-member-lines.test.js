'use strict';
// A member that has ENDED (asked to end, or dropped because its session is
// gone) gets its "ended" line in the lead's digest, and that line is the truth:
// a waiting `quiet`, `stalled` or `waiting` line about the same member is not
// sent beside it. `still` answering null ("could not look": the state file of a
// session that is gone is gone too) must not keep such a line for a member the
// record says is gone. G5 step 2, fix round 3.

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
const member = (slug, role) => ({ role, name: `${slug}-${role}`, claudeName: `${slug}/${role}`, sessionId: null, spawnedAt: 1000, endedAt: null });
const turnLine = (key, kind, at) => ({ key, role: 'api', name: 'one-api', claudeName: 'one/api', kind, forMs: 31 * MIN, sinceAt: at - 31 * MIN, at });
const noLoss = () => null;

test('noticesNow: an `ended` line outranks the member\'s quiet, stalled and waiting lines written before it', () => {
  const now = 100 * MIN;
  const ended = reportsLib.endedNotice(member('one', 'api'), 'p\tapi', 50 * MIN);
  for (const kind of ['quiet', 'stalled', 'waiting']) {
    const out = reportsLib.noticesNow([turnLine('p\tapi', kind, 40 * MIN), ended], noLoss, { now, still: () => null });
    assert.deepEqual(out.map((n) => n.kind), ['ended'], `${kind}: its ended line is the truth`);
  }
  // A line about the role written AFTER the end is about whoever holds it now.
  const later = reportsLib.noticesNow([ended, turnLine('p\tapi', 'quiet', 60 * MIN)], noLoss, { now });
  assert.deepEqual(later.map((n) => n.kind), ['ended', 'quiet']);
  // Another member's line is untouched.
  const other = reportsLib.noticesNow([ended, { ...turnLine('p\tweb', 'stalled', 40 * MIN), role: 'web' }], noLoss, { now, still: () => null });
  assert.deepEqual(other.map((n) => n.kind), ['ended', 'stalled']);
});

test('noticesNow: `still` answering null keeps a line only while the member is not known to be gone', () => {
  const now = 100 * MIN;
  const lines = ['quiet', 'stalled', 'waiting'].map((k) => turnLine('p\tapi', k, 40 * MIN));
  assert.equal(3, reportsLib.noticesNow(lines, noLoss, { now, still: () => null, gone: () => false }).length,
    'could not look, member still there: kept as the watch saw it');
  assert.equal(0, reportsLib.noticesNow(lines, noLoss, { now, still: () => null, gone: () => true }).length,
    'could not look, member gone: none of them is sent');
});

/** The daemon's digest path over a scratch dir, with the member's state file gone. */
function rig(dir) {
  const p = { id: crypto.randomUUID(), name: 'ONE', slug: 'one', status: 'active', lead: member('one', 'lead'), members: [member('one', 'api')] };
  const sends = [];
  const leadNotices = new Map();
  const box = lift(['reportsPath', 'loadReports', 'saveReports', 'addLeadNotices', 'setLeadNotices', 'liveNotices', 'forgetWatch',
    'handleReportRequest', 'deliverDigests'], {
    fs, path, crypto, reportsLib, projectsLib, sessreg, Buffer, process,
    REPORTS_STORE: path.join(dir, 'reports'), STATE_DIR: path.join(dir, 'state'),
    reportsCache: new Map(), leadNotices, lastNoticeDigest: new Map(), digestInFlight: new Map(), projectWatch: new Map(),
    DIGEST_SETTLE_MS: 20_000, NOTICE_GAP_MS: 15 * MIN,
    log: () => { }, listProjects: () => [p], loadRegistry: () => ({}), lastWorkAt: () => null,
    // The lead runs; the member's state file is gone with its session.
    readSessionState: (name) => (name === 'one-lead' ? { state: 'idle', transcript: null } : null), pendingSendCount: () => 0,
    reportRequester: async () => null, sendQueues: new Map(),
    enqueueSend: (name, text, opts) => { sends.push({ name, text, opts }); return new Promise(() => { }); },
  });
  return { p, box, sends };
}

test('the digest: a member asked to end, or dropped, gets its ended line and no stalled line', () => {
  for (const how of ['endedAt', 'dropped']) {
    const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'rp-ended-lines-'));
    try {
      const { p, box, sends } = rig(dir);
      const key = projectsLib.absenceKey(p.id, 'api');
      const old = Date.now() - 40 * MIN;
      box.addLeadNotices(p.id, [{ ...turnLine(key, 'stalled', old), sinceAt: old - 31 * MIN }]);
      // Precondition: while the record has it running, a line that cannot be looked at is kept.
      assert.deepEqual(['stalled'], box.liveNotices(p.id, {}, Date.now()).map((n) => n.kind));
      const gone = p.members[0];
      if (how === 'endedAt') gone.endedAt = Math.floor(Date.now() / 1000);
      else p.members = [];
      box.addLeadNotices(p.id, [reportsLib.endedNotice(gone, key, Date.now() - 2 * MIN)]);
      box.deliverDigests(Date.now());
      assert.equal(1, sends.length, how);
      assert.match(sends[0].text, /has ended/, `${how}: the ended line goes`);
      assert.doesNotMatch(sends[0].text, /has been working/, `${how}: the stalled line about the same member does not`);
    } finally { fs.rmSync(dir, { recursive: true, force: true }); }
  }
});

test('liveNotices: a member the record no longer runs is gone, even before its ended line exists', () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'rp-ended-gone-'));
  try {
    const { p, box } = rig(dir);
    const key = projectsLib.absenceKey(p.id, 'api');
    const old = Date.now() - 40 * MIN;
    box.addLeadNotices(p.id, ['quiet', 'stalled', 'waiting'].map((k) => ({ ...turnLine(key, k, old), sinceAt: old - 31 * MIN })));
    assert.equal(3, box.liveNotices(p.id, {}, Date.now()).length, 'precondition: running, could not look: kept');
    p.members[0].endedAt = Math.floor(Date.now() / 1000);
    assert.deepEqual([], box.liveNotices(p.id, {}, Date.now()), 'asked to end: none of its turn lines');
  } finally { fs.rmSync(dir, { recursive: true, force: true }); }
});
