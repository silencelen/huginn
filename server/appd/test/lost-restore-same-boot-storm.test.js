'use strict';
// Restore after a lost tmux server (2026-11-29): the SAME boot, no server at start-up, and an
// automatic run began 5 minutes ago (its rows still pending): this daemon was
// restarted after a loss, not the host rebooted. The storm guard holds: one
// push saying the sessions are kept, no server started, nothing recreated.
//
// SAFETY: test/lost-restore-harness.js.

require('./no-owner-contact'); // before any daemon is spawned
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const { harness, OOM_JOURNAL, wait } = require('./lost-restore-harness');

const SOCK = `huginn-lrsameboot-${process.pid}`;
const PFX = `k23${process.pid}`;
const P = [1, 2, 3].map((i) => `${PFX}-p${i}`);
const ID = Object.fromEntries(P.map((n) => [n, crypto.randomUUID()]));
const ACT_MS = 25_000;

let h, d;

before(async () => {
  h = harness('lrsameboot', SOCK);
  // A first start on an empty host, only to register the phone: the second
  // start's check can push before a registration made after it would land.
  d = await h.boot();
  await h.registerPush(d);
  await d.stop();

  const now = Math.floor(Date.now() / 1000);
  const boot = fs.readFileSync(path.join(h.tmp, 'boot_id'), 'utf8').trim().toLowerCase();
  h.seedRegistry(P.map((name, i) => ({
    name, createdAt: now - 400 + i, claudeSessionId: ID[name], cwd: h.tmp, updatedAt: now - 400,
    lostAt: now - 330, lostServer: { pid: 4242, start: now - 90_000 }, lostCause: 'oom', restorePending: true, lostBoot: boot,
  })));
  for (const [i, n] of P.entries()) h.transcript(ID[n], h.tmp, 1000 * (i + 1));
  const began = Date.now() - 5 * 60_000;
  fs.writeFileSync(path.join(h.dataDir, 'lost-restore.json'), JSON.stringify({
    v: 1, bootId: boot, lastAutoAt: began,
    run: { reason: 'lost', auto: true, names: P, startedAt: began, incident: { at: began - 20_000, cause: 'oom' } },
  }));
  h.rememberUnit('huginn-tmux.service');
  h.journal(OOM_JOURNAL);
  h.meminfo(12);   // memory to spare: only the storm guard can hold the run
  d = await h.boot();   // the same boot id; no server, systemd says its unit has none
});

after(async () => { if (h) await h.cleanup(); });

test('a same-boot start with no server, 5 min after an automatic run began — one storm push, no server started', async () => {
  await h.until(() => h.pushes().length >= 1, ACT_MS, 'the push');
  await wait(2500);
  const pushes = h.pushes();
  assert.equal(pushes.length, 1, JSON.stringify(pushes));
  assert.equal(pushes[0].title, 'Terminal server stopped');
  assert.match(pushes[0].text,
    /^The terminal server stopped again \(noticed at \d{1,2}:\d\d [AP]M, [^)]+\), less than 30 minutes after the last automatic restore began\. 3 sessions are kept and can be brought back\.$/);
  assert.deepEqual(h.units.runCalls(), [], 'no server was started');
  assert.equal(h.serverNow(), null, 'and none runs');
  assert.equal((await h.settledCalls()).length, 0, 'nothing recreated');
  const reg = h.registry();
  for (const n of P) {
    assert.ok(reg[n] && reg[n].lostAt > 0, `${n} still kept as lost`);
    assert.notEqual(reg[n].restorePending, true, `${n} no longer pending: the route brings it back`);
  }
  assert.doesNotMatch(h.log(), /tmux server is gone \(reboot\?\)/, 'not read as a reboot');
  assert.match(h.log(), /the same boot: this daemon restarted after the loss/, 'the same-boot path');
});
