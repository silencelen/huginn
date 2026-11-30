'use strict';
// Restore after a lost tmux server (2026-11-29): a same-boot start whose only
// work is the pending rows of the previous process's automatic run keeps WHY
// they were lost: oom stays oom.
//
// restartAfterLoss handed the check no holder (seedLossWatch skips lost rows
// that carry a cause), so it read `no-unit` — "it was in no service unit" —
// although tmux-unit.json names the unit, and wrote that over the rows' `oom`:
// GET /v1/sessions/lost (and /v1/status tmux.lost.cause) then reported
// sessions lost to an OOM kill as lost with a server in no unit. The holder now
// falls back to the persisted unit, and a cause the journal said is never
// replaced by one that says nothing (lib/lost-restore keepCause).
//
// SAFETY: test/lost-restore-harness.js.

require('./no-owner-contact'); // before any daemon is spawned
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const { harness, OOM_JOURNAL, wait } = require('./lost-restore-harness');

const SOCK = `huginn-lrcausekept-${process.pid}`;
const PFX = `k28${process.pid}`;
const P = [1, 2].map((i) => `${PFX}-p${i}`);
const ID = Object.fromEntries(P.map((n) => [n, crypto.randomUUID()]));
const ACT_MS = 25_000;

let h, d;

before(async () => {
  h = harness('lrcausekept', SOCK);
  const now = Math.floor(Date.now() / 1000);
  const boot = fs.readFileSync(path.join(h.tmp, 'boot_id'), 'utf8').trim().toLowerCase();
  h.seedRegistry(P.map((name, i) => ({
    name, createdAt: now - 400 + i, claudeSessionId: ID[name], cwd: h.tmp, updatedAt: now - 400,
    lostAt: now - 330, lostServer: { pid: 4545, start: now - 90_000 }, lostCause: 'oom', restorePending: true, lostBoot: boot,
  })));
  for (const [i, n] of P.entries()) h.transcript(ID[n], h.tmp, 1000 * (i + 1));
  const began = Date.now() - 5 * 60_000;
  fs.writeFileSync(path.join(h.dataDir, 'lost-restore.json'), JSON.stringify({
    v: 1, bootId: boot, lastAutoAt: began,
    run: { reason: 'lost', auto: true, names: P, startedAt: began, incident: { at: began - 20_000, cause: 'oom' } },
  }));
  h.rememberUnit('huginn-tmux.service');
  h.journal(OOM_JOURNAL);
  h.meminfo(12);
  d = await h.boot();
});

after(async () => { if (h) await h.cleanup(); });

test('a same-boot start keeps why the pending rows were lost: oom stays oom', async () => {
  await h.until(() => /kept for the restore route/.test(h.log()), ACT_MS, 'the storm-guarded check');
  await wait(500);
  const lost = await d.api('/v1/sessions/lost');
  assert.equal(lost.status, 200);
  const causes = Object.fromEntries((lost.body.sessions || []).map((s) => [s.name, s.cause]));
  assert.deepEqual(causes, Object.fromEntries(P.map((n) => [n, 'oom'])),
    `the rows lost to an OOM kill now read ${JSON.stringify(causes)}; the log said: `
    + `${(h.log().match(/were in the tmux server that stopped[^\n]*/) || [''])[0]}`);
});
