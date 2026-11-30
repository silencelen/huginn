'use strict';
// One conversation comes back once, and the dedupe never deletes a project row
// (2026-11-29). A project's lead and a plain session made LATER on the same
// conversation are both in the lost server's last listing. The plain one is
// the newer row, but the lead is the one that comes back — in the project's
// launch shape — and the plain row is the one treated as ended. Dropping the
// lead's row instead would leave the project with a lead nobody brings back,
// and the projects reconcile would end the project for it.
//
// SAFETY: test/lost-restore-harness.js (private socket, stand-in claude,
// journalctl, systemctl, systemd-run, meminfo, boot id, recorded FCM).

require('./no-owner-contact'); // before any daemon is spawned
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const { harness, OOM_JOURNAL, wait } = require('./lost-restore-harness');

const SOCK = `huginn-lrdedupeproj-${process.pid}`;
const PFX = `ldp${process.pid}`;
const SLUG = `${PFX}p`;
const L = `${SLUG}-lead`;   // the project's lead, on conversation C
const M = `${SLUG}-docs`;   // a member, its own conversation
const Q = `${PFX}-plain`;   // a plain session made later, on the same conversation C
const ID_C = crypto.randomUUID();
const ID_M = crypto.randomUUID();
const ACT_MS = 25_000;
const esc = (s) => s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');

let h, d, projectId;

before(async () => {
  h = harness('lrdedupeproj', SOCK);
  const now = Math.floor(Date.now() / 1000);
  h.seedRegistry([
    { name: L, createdAt: now - 400, claudeSessionId: ID_C, cwd: h.tmp, updatedAt: now - 60 },
    { name: M, createdAt: now - 300, claudeSessionId: ID_M, cwd: h.tmp, updatedAt: now - 60 },
    { name: Q, createdAt: now - 100, claudeSessionId: ID_C, cwd: h.tmp, updatedAt: now - 60 },
  ]);
  h.transcript(ID_C, h.tmp, 3000);
  h.transcript(ID_M, h.tmp, 1000);
  projectId = h.seedProject({
    slug: SLUG, lead: L, leadId: ID_C,
    member: { role: 'docs', name: M, sessionId: ID_M, firstPrompt: 'the docs part' },
  });
  h.stateFile(L, ID_C, h.tmp);
  h.stateFile(M, ID_M, h.tmp);
  h.stateFile(Q, ID_C, h.tmp);
  h.rememberUnit('huginn-tmux.service');
  const X = h.startServer();
  for (const n of [L, M, Q]) h.newSession(n);
  h.units.unit('huginn-tmux.service', 'loaded', 'active', X.pid);
  h.journal(OOM_JOURNAL);
  h.meminfo(12);
  d = await h.boot();
  await h.registerPush(d);
});

after(async () => { if (h) await h.cleanup(); });

const project = () => JSON.parse(fs.readFileSync(path.join(h.dataDir, 'projects', `${projectId}.json`), 'utf8'));

test('a lead and a later plain session on one conversation: the lead comes back, the plain row is the one ended, the project stays active', async () => {
  const X = h.serverNow();
  await h.until(() => [L, M, Q].every((n) => h.stampedWith(h.registry()[n], X)), ACT_MS, 'every session recorded in its server');
  h.killServer({ unit: 'failed' });
  h.startServer();
  await h.until(() => h.pushes().length >= 2, ACT_MS, 'the automatic run\'s end push');
  await wait(1500);

  const calls = await h.settledCalls();
  const onC = calls.filter((c) => c.args.split(' ').includes(ID_C));
  assert.equal(onC.length, 1, `conversation C resumed ${onC.length} times: ${JSON.stringify(calls)}`);
  assert.match(onC[0].args, new RegExp(`^--resume ${ID_C} --name ${esc(SLUG)}/lead `), 'C came back as the project\'s lead');
  assert.ok(h.hasSession(L), 'the lead is back');
  assert.ok(h.hasSession(M), 'the member is back');
  assert.ok(!h.hasSession(Q), 'the plain session on the same conversation is not');
  assert.equal(h.registry()[Q], undefined, 'the plain row is the one dropped as ended');
  assert.ok(h.registry()[L], 'the lead\'s row is kept');
  assert.match(h.allLogs(), new RegExp(`one conversation comes back once — ${esc(Q)} \\(the same conversation as ${esc(L)}\\)`));
  const pushes = h.pushes();
  assert.equal(pushes.length, 2, JSON.stringify(pushes));
  assert.equal(pushes[1].text, '2 of 2 sessions are back.');

  // Several reconcile passes later the project is still what it was.
  await wait(3000);
  const p = project();
  assert.equal(p.status, 'active', `the project is ${p.status} (${p.endedReason || 'no reason'})`);
  assert.equal(p.lead.name, L);
  assert.equal(p.lead.endedAt, null, 'the lead is not ended');
});
