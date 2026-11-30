'use strict';
// R-restore hole 3 — a daemon restarted between the loss and the check
// forgets the incident: no restore, no push, ever.
//
// The loss lives only in memory (lossWatch, lostRestore.timer/incident) until
// the check after the settle marks the rows and starts a run. A daemon that
// stops in those 20 s (systemd's Restart= after the same OOM, a deploy, a
// person's restart) starts with lossWatch.server = null; its first listing is
// the NEW server, which it takes as the one to watch — so no listing ever
// shows "the identity changed". The registry reconcile marks the rows lost a
// minute later (R-lost), and that is all: the 11-29 night again — every
// session down until somebody notices and asks.
//
// SAFETY: test/lost-restore-harness.js.

require('./no-owner-contact'); // before any daemon is spawned
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const crypto = require('node:crypto');
const { harness, OOM_JOURNAL } = require('./lost-restore-harness');

const SOCK = `huginn-chkrst3-${process.pid}`;
const PFX = `cr3${process.pid}`;
const NAMES = [`${PFX}-a`, `${PFX}-b`];
const ID = Object.fromEntries(NAMES.map((n) => [n, crypto.randomUUID()]));
const ACT_MS = 25_000;

let h, d;

before(async () => {
  h = harness('chkrst3', SOCK);
  const now = Math.floor(Date.now() / 1000);
  h.seedRegistry(NAMES.map((name, i) => ({ name, createdAt: now - 400 + i, claudeSessionId: ID[name], cwd: h.tmp, updatedAt: now - 60 })));
  for (const [i, n] of NAMES.entries()) h.transcript(ID[n], h.tmp, 1000 * (i + 1));
  h.rememberUnit('huginn-tmux.service');
  const X = h.startServer();
  for (const n of NAMES) h.newSession(n);
  h.units.unit('huginn-tmux.service', 'loaded', 'active', X.pid);
  h.journal(OOM_JOURNAL);
  h.meminfo(12);
  // A settle long enough to restart the daemon inside it (production: 20 s).
  d = await h.boot({ HUGINN_APPD_RESTORE_SETTLE_MS: '6000' });
  await h.registerPush(d);
});

after(async () => { if (h) await h.cleanup(); });

test('a daemon restarted inside the settle still brings the lost sessions back', async () => {
  const X = h.serverNow();
  await h.until(() => NAMES.every((n) => h.stampedWith(h.registry()[n], X)), ACT_MS, 'every session recorded in its server');
  h.killServer({ unit: 'failed' });
  h.startServer();
  await h.until(() => /is gone — another tmux server answers/.test(h.log()), ACT_MS, 'the loss seen, the check waiting');
  await d.stop();
  d = await h.boot();
  await h.registerPush(d);
  await h.until(() => NAMES.every((n) => h.hasSession(n)), 15_000,
    'both sessions back after the restart (the incident was forgotten: no run, no push)');
  for (const n of NAMES) assert.ok((await h.settledCalls()).some((c) => c.args === `--resume ${ID[n]}`), `${n} on its own conversation`);
});
