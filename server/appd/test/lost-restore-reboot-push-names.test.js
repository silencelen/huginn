'use strict';
// Restore after a lost tmux server (2026-11-29): the push after a REBOOT run
// that leaves sessions down names every session — back, back without its
// conversation, kept (can be brought back) and held (its conversation runs
// elsewhere). A held session is never offered as one that can be brought
// back: a project's member whose conversation a Claude outside tmux still runs.
//
// SAFETY: test/lost-restore-harness.js.

require('./no-owner-contact'); // before any daemon is spawned
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const { spawn } = require('node:child_process');
const { harness } = require('./lost-restore-harness');

const SOCK = `huginn-lrrebootnames-${process.pid}`;
const PFX = `k42${process.pid}`;
const SLUG = `${PFX}p`;
const LEAD = `${SLUG}-lead`;  // back (the project's lead)
const HELD = `${SLUG}-api`;   // the project's member: its conversation runs outside tmux
const FRESH = `${PFX}-fresh`; // back, nothing on disk to resume
const KEPT = `${PFX}-kept`;   // not reached: memory stayed low
const ID = { [LEAD]: crypto.randomUUID(), [HELD]: crypto.randomUUID(), [FRESH]: crypto.randomUUID(), [KEPT]: crypto.randomUUID() };
const ACT_MS = 30_000;

let h, d, outside;

before(async () => {
  h = harness('lrrebootnames', SOCK);
  // A first start on an empty host, only to register the phone.
  d = await h.boot();
  await h.registerPush(d);
  await d.stop();
  const now = Math.floor(Date.now() / 1000);
  const row = (name, i) => ({
    name, createdAt: now - 400 + i, claudeSessionId: ID[name], cwd: h.tmp, updatedAt: now - 60, serverPid: 4646, serverStart: now - 90_000,
  });
  h.seedRegistry([row(HELD, 0), row(LEAD, 1), row(FRESH, 2), row(KEPT, 3)]);
  h.seedProject({ slug: SLUG, lead: LEAD, leadId: ID[LEAD], member: { role: 'api', name: HELD, sessionId: ID[HELD], firstPrompt: 'the api part' } });
  // Smallest first: HELD, LEAD, then the two with no transcript, oldest first.
  h.transcript(ID[HELD], h.tmp, 500);
  h.transcript(ID[LEAD], h.tmp, 2000);
  // HELD's conversation: a Claude outside tmux, alive in Claude Code's own registry.
  outside = spawn('sleep', ['120'], { stdio: 'ignore' });
  const stat = fs.readFileSync(`/proc/${outside.pid}/stat`, 'utf8');
  const procStart = stat.slice(stat.lastIndexOf(')') + 2).split(' ')[19];
  fs.mkdirSync(path.join(h.claudeDir, 'sessions'), { recursive: true });
  fs.writeFileSync(path.join(h.claudeDir, 'sessions', `${outside.pid}.json`),
    JSON.stringify({ pid: outside.pid, procStart: Number(procStart), sessionId: ID[HELD], cwd: h.tmp, entrypoint: 'cli', kind: 'interactive' }));
  h.rememberUnit('huginn-tmux.service');
  h.meminfo(12);
  h.reboot();
  d = await h.boot({ HUGINN_APPD_RESTORE_GAP_MS: '1500', HUGINN_APPD_RESTORE_MEM_WAIT_MS: '1500' });
});

after(async () => {
  if (outside && outside.exitCode === null) outside.kill();
  if (h) await h.cleanup();
});

test('the reboot push names who is back, who came back without a conversation, who is kept and who is held', async () => {
  // Memory goes once FRESH is back: KEPT is never reached.
  await h.until(() => new RegExp(`${FRESH} restarted fresh`).test(h.log()), ACT_MS, 'FRESH back');
  h.meminfo(1);
  await h.until(() => h.pushes().length >= 1, ACT_MS, 'the push after the restart');
  const pushes = h.pushes();
  assert.equal(pushes.length, 1, JSON.stringify(pushes));
  assert.equal(pushes[0].title, 'Sessions after the restart');
  const text = pushes[0].text;
  const backPart = text.split(';')[0];
  assert.match(backPart, /^After the restart, 2 of 4 sessions are back: /, text);
  assert.ok(backPart.includes(LEAD) && backPart.includes(FRESH), `both back ones named: ${text}`);
  assert.ok(!backPart.includes(KEPT) && !backPart.includes(HELD), text);
  assert.ok(text.includes(`${FRESH} came back without its conversation`), text);
  assert.ok(text.includes(`1 is kept and can be brought back: ${KEPT}`), text);
  assert.ok(text.includes(`${HELD} is held: its conversation still runs in pid ${outside.pid}`), text);
  assert.ok(!new RegExp(`can be brought back: [^;]*${HELD}`).test(text), `the held member is not offered as one to bring back: ${text}`);

  assert.ok(!(await h.settledCalls()).some((c) => c.args.split(' ').includes(ID[HELD])), 'no second Claude on the held conversation');
  const reg = h.registry();
  for (const n of [HELD, KEPT]) assert.ok(reg[n] && reg[n].lostAt > 0 && reg[n].restorePending === undefined, `${n} kept, lost: ${JSON.stringify(reg[n])}`);
});
