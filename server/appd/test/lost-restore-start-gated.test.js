'use strict';
// R-restore hole 2 — a start with NO server in the middle of an automatic
// restore brings every pending row back AT ONCE: no memory floor, no storm
// guard, no order.
//
// The 11-29 shape, one step on: the server was OOM-killed, the automatic run
// began, memory is still short, and the server dies again AND the daemon is
// restarted (systemd's Restart=, a person's restart, an OOM kill of the
// daemon's own unit). restoreSessionsAfterReboot reads "no server" as a
// reboot and recreates every row in one loop (restoreEntries without a gate),
// while MemAvailable is under the floor and the last automatic run began five
// minutes ago — the two things the run exists to wait for. A restore that
// OOMs the host again is repeated at every such start: the loop.
//
// SAFETY: test/lost-restore-harness.js.

require('./no-owner-contact'); // before any daemon is spawned
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const { harness, OOM_JOURNAL, wait } = require('./lost-restore-harness');

const SOCK = `huginn-chkrst2-${process.pid}`;
const PFX = `cr2${process.pid}`;
const P = [1, 2, 3].map((i) => `${PFX}-p${i}`);
const ID = Object.fromEntries(P.map((n) => [n, crypto.randomUUID()]));

let h, d;

before(async () => {
  h = harness('chkrst2', SOCK);
  const now = Math.floor(Date.now() / 1000);
  // Lost with an OOM-killed server; an automatic run was bringing them back.
  h.seedRegistry(P.map((name, i) => ({
    name, createdAt: now - 400 + i, claudeSessionId: ID[name], cwd: h.tmp, updatedAt: now - 400,
    lostAt: now - 330, lostServer: { pid: 4242, start: now - 90_000 }, lostCause: 'oom', restorePending: true,
  })));
  for (const [i, n] of P.entries()) h.transcript(ID[n], h.tmp, 1000 * (i + 1));
  const began = Date.now() - 5 * 60_000;
  fs.writeFileSync(path.join(h.dataDir, 'lost-restore.json'), JSON.stringify({
    v: 1, lastAutoAt: began,
    run: { reason: 'lost', auto: true, names: P, startedAt: began, incident: { at: began - 20_000, cause: 'oom' } },
  }));
  h.rememberUnit('huginn-tmux.service');
  h.journal(OOM_JOURNAL);
  // 1 GiB of 16 available: under the floor (4 GiB).
  h.meminfo(1);
  d = await h.boot();   // no server; systemd says its unit has none
});

after(async () => { if (h) await h.cleanup(); });

test('a no-server start in the middle of an automatic run never recreates sessions while memory is under the floor', async () => {
  await wait(3000);
  const calls = await h.settledCalls();
  assert.equal(calls.length, 0,
    `recreated ${calls.length} session(s) at once with MemAvailable 1 GiB (floor 4 GiB), 5 min after the last automatic run began: ${JSON.stringify(calls)}`);
});
