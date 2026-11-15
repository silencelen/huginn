'use strict';
// A regression test: the fault below is described as it was found; the test holds the fix.
// B3 "a digest ... goes once later, never twice", without a
// crash. The send queue settles `{delivered:false, submitted:false}` when the
// paste DID land in the lead's pane but the submit could not be confirmed —
// enqueueSend's own comment: "a confirm that ran out on a loaded host says the
// box still held a message that had in fact gone". deliverDigests treats that
// as "did not land", puts the reports back, and types them to the lead again.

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
const FNS = ['reportsPath', 'loadReports', 'saveReports', 'addLeadNotices', 'setLeadNotices', 'liveNotices', 'forgetWatch', 'deliverDigests'];
const member = (slug, role) => ({ role, name: `${slug}-${role}`, claudeName: `${slug}/${role}`, sessionId: null, spawnedAt: 1000, endedAt: null });

test('a digest typed into the lead\'s pane is never typed again because its submit was not confirmed', async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'rp-fix-2-'));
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
      enqueueSend: (name, text, opts) => { sends.push({ name, text, opts }); return new Promise(() => { }); },
    });
    const t0 = Date.now();
    box.saveReports(p.id, [reportsLib.newReport(p.members[0], { summary: 'api: the migration is done' }, t0 - MIN)]);
    box.deliverDigests(t0);
    assert.equal(1, sends.length);
    // What pumpQueue settles for a paste that landed but whose submit was not confirmed.
    sends[0].opts.onSettle({ delivered: false, submitted: false, result: { ok: true, submitted: false } });
    box.deliverDigests(t0 + MIN);
    const typed = sends.filter((s) => s.text.includes('the migration is done')).length;
    assert.equal(1, typed, 'the same report was typed into the lead twice');
  } finally { fs.rmSync(dir, { recursive: true, force: true }); }
});
