'use strict';
// A reopen answers with the project as it stands once its sessions are back
// (G5 step 1, hostile check), never with a record that is already out of date.
//
// reopenProjectHeld writes the project `active` (`saved`), runs the restore loop,
// and answered with publicProject(saved) (the bug this guards). The restore loop calls recordCeiling
// after each launch, and that is an updateProject: a NEW rev, and a new
// `contextCeiling`, written after `saved` was taken. Whenever a reopened session
// comes back on another ceiling than its row says — the owner moved the
// project's window while it ran (the docs: "applies to sessions launched after
// it"), or the CLI crossed 2.1.304 — the 200 says the old ceiling and a rev the
// record has left behind, and the owner's next PATCH with that rev is a 409.
// A control project whose ceiling does not move shows the answer is right then.
// SAFETY: see test/lost-restore-harness.js (stand-in claude, private tmux socket).
// Run: node --test test/routes-projects-reopen-ceiling.test.js

require('./no-owner-contact'); // before any daemon is spawned
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const { harness, OOM_JOURNAL } = require('./lost-restore-harness');

const SOCK = `huginn-reopenceil-${process.pid}`;
const PFX = `ck${process.pid}`;
const ACT_MS = 30_000;
const uuid = () => crypto.randomUUID();
const nowS = () => Math.floor(Date.now() / 1000);

let h, d;
const file = (id) => path.join(h.dataDir, 'projects', `${id}.json`);
const read = (id) => JSON.parse(fs.readFileSync(file(id), 'utf8'));

/** An archived project whose sessions were last launched under `launchedAt`; its window is now `contextWindow`. */
function archived(slug, { contextWindow, launchedAt, leadId, apiId }) {
  const id = uuid();
  const t = nowS();
  const rec = {
    id, name: `Reopen ${slug}`, slug, kind: 'software', status: 'archived', brief: 'a seeded record', cwd: h.tmp,
    contextWindow,
    lead: { role: 'lead', name: `${slug}-lead`, claudeName: `${slug}/lead`, sessionId: leadId, contextCeiling: launchedAt, spawnedAt: t - 900, endedAt: null },
    members: [],
    formerMembers: [{
      role: 'api', name: `${slug}-api`, claudeName: `${slug}/api`, sessionId: apiId, cwd: h.tmp,
      model: 'sonnet', effort: 'low', mode: null, context: null, contextCeiling: launchedAt,
      firstPrompt: 'the api part', spawnedAt: t - 800, endedAt: null, droppedAt: t - 30, reason: 'gone',
    }],
    manifest: {
      tag: crypto.randomBytes(5).toString('hex'), rev: 1, receivedAt: t - 850, type: 'software', scope: '', summary: null,
      sessions: [{ role: 'api', firstPrompt: 'the api part', cwd: null, model: null, effort: null, mode: null }],
      untaggedSeen: false, spawnedRev: 1,
    },
    endedReason: 'the lead session is gone', endedAt: t - 60, createdAt: t - 900, updatedAt: t - 60, rev: 7,
  };
  fs.writeFileSync(file(id), JSON.stringify(rec, null, 2));
  return id;
}

before(async () => {
  h = harness('reopenceil', SOCK, { claudeVersion: '2.1.322' });
  h.rememberUnit('huginn-tmux.service');
  const X = h.startServer();
  h.units.unit('huginn-tmux.service', 'loaded', 'active', X.pid);
  h.journal(OOM_JOURNAL);
  h.meminfo(12);
  d = await h.boot();
});

after(async () => { if (h) await h.cleanup(); });

async function reopen(id) {
  const from = h.claudeCalls().length;
  const r = await d.post(`/v1/projects/${id}/reopen`, {});
  assert.equal(r.status, 200, JSON.stringify(r.body));
  await h.until(() => h.claudeCalls().length >= from + 2, ACT_MS, 'lead and member started');
  await h.settledCalls();
  return r;
}

test('control: a reopen whose ceiling does not move answers with the record as it is', async () => {
  const leadId = uuid();
  const apiId = uuid();
  h.transcript(leadId, h.tmp, 3000);
  h.transcript(apiId, h.tmp, 2000);
  const id = archived(`${PFX}a`, { contextWindow: 400000, launchedAt: 400000, leadId, apiId });
  const r = await reopen(id);
  assert.equal(r.body.project.rev, read(id).rev, 'nothing moved, so the answer is current');
});

test('a reopen that brings sessions back on a NEW ceiling answers with what they were launched with, and a rev the owner can PATCH with', async () => {
  const leadId = uuid();
  const apiId = uuid();
  h.transcript(leadId, h.tmp, 3000);
  h.transcript(apiId, h.tmp, 2000);
  // Launched at 400k; the owner then moved the window to 250k, which applies at the next launch.
  const id = archived(`${PFX}b`, { contextWindow: 250000, launchedAt: 400000, leadId, apiId });
  const r = await reopen(id);
  const now = read(id);
  assert.equal(now.lead.contextCeiling, 250000, 'the lead came back on the new ceiling (the record says so)');
  assert.equal(r.body.project.lead.contextCeiling, 250000,
    `the reopen's answer says the lead runs on ${r.body.project.lead.contextCeiling}; it was launched with 250000`);
  assert.equal(r.body.project.rev, now.rev, `the answer's rev ${r.body.project.rev} is not the record's ${now.rev}`);
  const p = await d.api(`/v1/projects/${id}`, {
    method: 'PATCH', body: JSON.stringify({ rev: r.body.project.rev, name: `Renamed ${PFX}` }),
  });
  assert.equal(p.status, 200, `a PATCH with the rev the reopen answered with: ${p.status}`);
});
