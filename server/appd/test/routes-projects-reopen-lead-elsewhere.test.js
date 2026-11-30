'use strict';
// POST /v1/projects/<id>/reopen (2026-11-29) when a conversation of the
// project runs already in another session.
//
// restoreEntries refuses a second Claude on it, but the reopen had already
// written the project `active` and did not say the lead was not started (it
// was in none of `restored`, `missing`, `notResumable`, `failed`), and with no
// lead session the projects reconcile archived the project again moments
// later: a 200 "reopened" that ended as "archived — the lead session is gone".
// The reopen now looks BEFORE it writes: the LEAD's conversation running
// elsewhere is a 409 that leaves the record as it was, naming where; a
// MEMBER's is not brought back and is named in the answer's `elsewhere`.
//
// SAFETY: test/lost-restore-harness.js.

require('./no-owner-contact'); // before any daemon is spawned
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const { harness, wait } = require('./lost-restore-harness');

const SOCK = `huginn-chkr3b-${process.pid}`;
const PFX = `c32${process.pid}`;
const SLUG = `${PFX}p`;
const HAND = `${PFX}-hand`;     // a plain session the person resumed the lead's conversation in
const ID_LEAD = crypto.randomUUID();
const ID_API = crypto.randomUUID();
const SLUG2 = `${PFX}q`;
const HAND2 = `${PFX}-hand2`;   // one the person resumed the second project's MEMBER's conversation in
const ID_LEAD2 = crypto.randomUUID();
const ID_API2 = crypto.randomUUID();
const ACT_MS = 30_000;

let h, d, rec, rec2;
const projectFile = (id) => path.join(h.dataDir, 'projects', `${id}.json`);
const readRecord = (id) => JSON.parse(fs.readFileSync(projectFile(id), 'utf8'));

before(async () => {
  h = harness('chkr3b', SOCK);
  h.rememberUnit('huginn-tmux.service');
  const X = h.startServer();
  h.units.unit('huginn-tmux.service', 'loaded', 'active', X.pid);
  // Written a day ago, before any session here was born: no session without a
  // state file can take one up as "the newest transcript in its folder".
  h.transcript(ID_LEAD, h.tmp, 2000, 1);
  h.transcript(ID_API, h.tmp, 1000, 1);
  h.transcript(ID_LEAD2, h.tmp, 1500, 1);
  h.transcript(ID_API2, h.tmp, 900, 1);
  h.newSession(`${PFX}-keeper`);   // the server is never empty (see routes-projects-reopen.test.js)
  h.newSession(HAND);
  h.stateFile(HAND, ID_LEAD, h.tmp); // its title hook: it runs the lead's conversation
  h.newSession(HAND2);
  h.stateFile(HAND2, ID_API2, h.tmp);
  const t = Math.floor(Date.now() / 1000);
  rec = {
    id: crypto.randomUUID(), name: 'Reopen check', slug: SLUG, kind: 'software', status: 'archived', brief: 'a seeded record', cwd: h.tmp,
    lead: { role: 'lead', name: `${SLUG}-lead`, claudeName: `${SLUG}/lead`, sessionId: ID_LEAD, spawnedAt: t - 900, endedAt: null },
    members: [],
    formerMembers: [{
      role: 'api', name: `${SLUG}-api`, claudeName: `${SLUG}/api`, sessionId: ID_API, cwd: h.tmp, model: 'sonnet', effort: 'low',
      mode: null, firstPrompt: 'the api part', spawnedAt: t - 800, endedAt: null, droppedAt: t - 30, reason: 'gone',
    }],
    manifest: {
      tag: crypto.randomBytes(5).toString('hex'), rev: 1, receivedAt: t - 850, type: 'software', scope: '', summary: null,
      sessions: [{ role: 'api', firstPrompt: 'the api part', cwd: null, model: null, effort: null, mode: null }],
      untaggedSeen: false, spawnedRev: 1,
    },
    endedReason: 'the lead session is gone', endedAt: t - 60, createdAt: t - 900, updatedAt: t - 60, rev: 5,
  };
  // The second: its lead free, its api member's conversation running in HAND2.
  rec2 = JSON.parse(JSON.stringify(rec));
  rec2.id = crypto.randomUUID();
  rec2.name = 'Reopen check two';
  rec2.slug = SLUG2;
  rec2.lead = { ...rec2.lead, name: `${SLUG2}-lead`, claudeName: `${SLUG2}/lead`, sessionId: ID_LEAD2 };
  rec2.formerMembers = [{ ...rec2.formerMembers[0], name: `${SLUG2}-api`, claudeName: `${SLUG2}/api`, sessionId: ID_API2 }];
  rec2.manifest = { ...rec2.manifest, tag: crypto.randomBytes(5).toString('hex') };
  fs.mkdirSync(path.join(h.dataDir, 'projects'), { recursive: true });
  fs.writeFileSync(projectFile(rec.id), JSON.stringify(rec, null, 2));
  fs.writeFileSync(projectFile(rec2.id), JSON.stringify(rec2, null, 2));
  h.meminfo(12);
  d = await h.boot();
});

after(async () => { if (h) await h.cleanup(); });

test('reopening a project whose lead\'s conversation runs elsewhere: 409, naming where, the record untouched, no second Claude', async () => {
  await h.until(() => h.registry()[HAND] && h.registry()[HAND].claudeSessionId === ID_LEAD, ACT_MS, 'the hand session recorded on the lead\'s conversation');
  const r = await d.post(`/v1/projects/${rec.id}/reopen`, {});
  assert.equal(r.status, 409, JSON.stringify(r.body));
  assert.match(r.body.error, new RegExp(`lead's conversation runs in the session ${HAND} already`));
  await wait(1000);
  assert.ok(!(await h.settledCalls()).some((c) => c.args.split(' ').includes(ID_LEAD)), 'no second Claude on the lead\'s conversation');
  assert.deepEqual(readRecord(rec.id), rec, 'a refusal leaves the record exactly as it was');
  assert.ok(!h.hasSession(`${SLUG}-lead`) && !h.hasSession(`${SLUG}-api`), 'nothing of it was started');
});

test('a MEMBER whose conversation runs elsewhere is not brought back and is named in `elsewhere`; the project reopens and stays open', async () => {
  await h.until(() => h.registry()[HAND2] && h.registry()[HAND2].claudeSessionId === ID_API2, ACT_MS, 'the hand session recorded on the member\'s conversation');
  const r = await d.post(`/v1/projects/${rec2.id}/reopen`, {});
  assert.equal(r.status, 200, JSON.stringify(r.body));
  assert.deepEqual(r.body.elsewhere, [`${SLUG2}-api`]);
  assert.deepEqual(r.body.restored, [`${SLUG2}-lead`]);
  assert.deepEqual(r.body.failed, []);
  // Past the confirm window (1.5 s here) and a few reconcile passes.
  await wait(5000);
  assert.ok(!(await h.settledCalls()).some((c) => c.args.split(' ').includes(ID_API2)), 'no second Claude on the member\'s conversation');
  assert.ok((await h.settledCalls()).some((c) => c.args.split(' ').includes(ID_LEAD2)), 'the lead resumed');
  const after = readRecord(rec2.id);
  assert.equal(after.status, 'active', `${after.status} (${after.endedReason})`);
  assert.ok(!(after.members || []).some((m) => m.role === 'api'), 'the member is not on the roster');
  const kept = (after.formerMembers || []).find((m) => m.role === 'api');
  assert.ok(kept && kept.sessionId === ID_API2, `kept whole, its conversation id included: ${JSON.stringify(after.formerMembers)}`);
  assert.ok(!h.hasSession(`${SLUG2}-api`) && h.hasSession(HAND2), 'the person\'s own session is untouched');
});
