'use strict';
// Restore after a lost tmux server (2026-11-29): a daemon restarted inside the
// settle still knows what was alive in the lost server, so a session that had
// ended in it before it stopped stays ended.
//
// The watch on disk is replaced by the NEXT server's listing the moment the
// loss is seen; the lost server's names used to live only in the in-memory
// incident, and a restarted daemon seeded "no listing of that server known" —
// every row counts — and resumed the row that ended inside its confirm window.
// The incident is now frozen into lost-restore.json when it is opened (its
// servers, their last listings, the unit, when it was noticed) and taken up by
// the next start (seedLossWatch).
//
// SAFETY: test/lost-restore-harness.js.

require('./no-owner-contact'); // before any daemon is spawned
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const crypto = require('node:crypto');
const { harness, OOM_JOURNAL, wait } = require('./lost-restore-harness');

const SOCK = `huginn-lrsettle-${process.pid}`;
const PFX = `k26${process.pid}`;
const A = `${PFX}-a`;   // alive until the crash
const E = `${PFX}-e`;   // ended in the old server before the crash
const ID_A = crypto.randomUUID();
const ID_E = crypto.randomUUID();
const ACT_MS = 25_000;

let h, d;

before(async () => {
  h = harness('lrsettle', SOCK);
  const now = Math.floor(Date.now() / 1000);
  h.seedRegistry([
    { name: A, createdAt: now - 400, claudeSessionId: ID_A, cwd: h.tmp, updatedAt: now - 60 },
    { name: E, createdAt: now - 300, claudeSessionId: ID_E, cwd: h.tmp, updatedAt: now - 60 },
  ]);
  h.transcript(ID_A, h.tmp, 2000);
  h.transcript(ID_E, h.tmp, 1000);
  h.stateFile(A, ID_A, h.tmp);
  h.stateFile(E, ID_E, h.tmp);
  h.rememberUnit('huginn-tmux.service');
  const X = h.startServer();
  for (const n of [A, E]) h.newSession(n);
  h.units.unit('huginn-tmux.service', 'loaded', 'active', X.pid);
  h.journal(OOM_JOURNAL);
  h.meminfo(12);
  // A confirm window long enough that E's row is still there at the check, and
  // a settle long enough to restart the daemon inside it (production: 55 s / 20 s).
  d = await h.boot({ HUGINN_APPD_ABSENT_CONFIRM_MS: '8000', HUGINN_APPD_RESTORE_SETTLE_MS: '6000' });
  await h.registerPush(d);
});

after(async () => { if (h) await h.cleanup(); });

test('a restart inside the settle still knows what was alive: the session that ended before the stop stays ended', async () => {
  const X = h.serverNow();
  await h.until(() => [A, E].every((n) => h.stampedWith(h.registry()[n], X)), ACT_MS, 'both recorded in their server');
  h.tmux(['kill-session', '-t', `=${E}`]);
  await wait(2500);   // ten listings of X without E
  assert.ok(h.registry()[E], 'E\'s row is still recorded (inside the confirm window)');
  h.killServer({ unit: 'failed' });
  h.startServer();
  await h.until(() => /is gone — another tmux server answers/.test(h.log()), ACT_MS, 'the loss seen, the check waiting');
  await d.stop();
  d = await h.boot({ HUGINN_APPD_ABSENT_CONFIRM_MS: '8000' });
  await h.registerPush(d);
  await h.until(() => h.hasSession(A), ACT_MS, 'A back after the restart');
  await wait(2000);
  const calls = await h.settledCalls();
  assert.ok(!h.hasSession(E) && !calls.some((c) => c.args.split(' ').includes(ID_E)),
    `E had ENDED in the old server before it died, and the restarted daemon brought it back: ${JSON.stringify(calls)}`
    + ` — its seed: "${(h.log().match(/the tmux server the registry last saw[^\n]*/) || [''])[0]}"`);
});
