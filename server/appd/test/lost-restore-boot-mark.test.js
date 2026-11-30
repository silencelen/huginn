'use strict';
// `lostBoot` is the CURRENT boot id on every lost mark written (2026-11-29).
// It is what tells a later start of the daemon whether the machine has
// rebooted since the mark (sessreg.markLost's own doc). The reboot restore
// marked the sessions it brings back with the PREVIOUS boot's id, and left a
// row lost in the previous boot with that boot's id while it wrote the run's
// marks on it: both read as "lost before the last reboot" in the boot they
// were written in.
//
// SAFETY: test/lost-restore-harness.js (private socket, stand-in claude,
// journalctl, systemctl, systemd-run, meminfo, boot id, recorded FCM).

require('./no-owner-contact'); // before any daemon is spawned
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const { harness } = require('./lost-restore-harness');

const SOCK = `huginn-lrbootmark-${process.pid}`;
const PFX = `lbm${process.pid}`;
const R1 = `${PFX}-alive`;   // alive when the machine went down
const R2 = `${PFX}-lost`;    // lost with a crashed server earlier in the same (old) boot
const ID1 = crypto.randomUUID();
const ID2 = crypto.randomUUID();
const ACT_MS = 25_000;

let h, d, oldBoot;
const bootNow = () => fs.readFileSync(path.join(h.tmp, 'boot_id'), 'utf8').trim().toLowerCase();

before(async () => {
  h = harness('lrbootmark', SOCK);
  oldBoot = bootNow();
  // A first start on an empty host, only to register the phone.
  d = await h.boot();
  await h.registerPush(d);
  await d.stop();
  const now = Math.floor(Date.now() / 1000);
  h.seedRegistry([
    { name: R1, createdAt: now - 500, claudeSessionId: ID1, cwd: h.tmp, updatedAt: now - 60, serverPid: 4747, serverStart: now - 90_000 },
    { name: R2, createdAt: now - 400, claudeSessionId: ID2, cwd: h.tmp, updatedAt: now - 400,
      lostAt: now - 300, lostServer: { pid: 4646, start: now - 190_000 }, lostCause: 'oom', lostBoot: oldBoot },
  ]);
  h.transcript(ID1, h.tmp, 1000);
  h.transcript(ID2, h.tmp, 2000);
  // What the daemon of the old boot recorded.
  fs.writeFileSync(path.join(h.dataDir, 'lost-restore.json'), JSON.stringify({ v: 1, bootId: oldBoot }));
  h.rememberUnit('huginn-tmux.service');
  h.meminfo(1);   // under the floor: the run waits, its marks stay readable
  h.reboot();
  d = await h.boot({ HUGINN_APPD_RESTORE_MEM_WAIT_MS: '60000' });
});

after(async () => { if (h) await h.cleanup(); });

test('the reboot run marks every row it brings back with the current boot id, the one lost in the old boot too', async () => {
  const boot = bootNow();
  assert.notEqual(boot, oldBoot, 'a new boot');
  await h.until(() => /session restore: waiting before /.test(h.log()), ACT_MS, 'the reboot run waiting on memory');
  const reg = h.registry();
  for (const n of [R1, R2]) {
    assert.ok(reg[n] && reg[n].lostAt > 0 && reg[n].restorePending === true, `${n} is lost and pending: ${JSON.stringify(reg[n])}`);
    assert.equal(reg[n].lostBoot, boot, `${n} carries the boot id of the boot its marks were written in`);
  }
  assert.equal(reg[R2].lostCause, 'oom', 'the cause it was lost with stays');
  assert.equal(JSON.parse(fs.readFileSync(path.join(h.dataDir, 'lost-restore.json'), 'utf8')).bootId, boot);

  h.meminfo(12);
  await h.until(() => [R1, R2].every((n) => h.hasSession(n)) && h.claudeCalls().length >= 2, ACT_MS, 'both back once memory is');
  const calls = (await h.settledCalls()).map((c) => c.args).sort();
  assert.deepEqual(calls, [`--resume ${ID1}`, `--resume ${ID2}`].sort());
  // A reboot run that brought every session back says nothing.
  await h.until(() => /session restore \(reboot\): 2\/2 back/.test(h.log()), ACT_MS, 'the run\'s end');
  await new Promise((r) => setTimeout(r, 1000));
  assert.deepEqual(h.pushes(), [], 'no push for a reboot run with nothing left down');
});
