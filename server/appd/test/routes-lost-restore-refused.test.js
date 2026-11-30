'use strict';
// Two ends of the restore after a lost tmux server (2026-11-29) that no other
// suite reaches: no server can be started for the sessions, and memory never
// comes back while a run waits for it. Either way the sessions stay lost, for
// the restore route, and the push says so; nothing is started inside the
// daemon and nothing is restored under the floor.
//
// SAFETY: see test/lost-restore-harness.js.

require('./no-owner-contact'); // before any daemon is spawned
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const crypto = require('node:crypto');
const { harness, OOM_JOURNAL, wait } = require('./lost-restore-harness');

const SOCK = `huginn-lostref-${process.pid}`;
const PFX = `lf${process.pid}`;
const NAMES = [`${PFX}-s1`, `${PFX}-s2`];
const ID = Object.fromEntries(NAMES.map((n) => [n, crypto.randomUUID()]));
const ACT_MS = 20_000;

let h, d;

before(async () => {
  h = harness('lostref', SOCK);
  const now = Math.floor(Date.now() / 1000);
  h.seedRegistry(NAMES.map((name, i) => ({ name, createdAt: now - 100 + i, claudeSessionId: ID[name], cwd: h.tmp, updatedAt: now - 60 })));
  NAMES.forEach((n, i) => h.transcript(ID[n], h.tmp, 1000 * (i + 1)));
  h.rememberUnit('huginn-tmux.service');
  const X = h.startServer();
  for (const n of NAMES) h.newSession(n);
  h.units.unit('huginn-tmux.service', 'loaded', 'active', X.pid);
  h.journal(OOM_JOURNAL);
  h.meminfo(12);
  d = await h.boot({ HUGINN_APPD_RESTORE_MEM_WAIT_MS: '1500' });
  await h.registerPush(d);
});

after(async () => { if (h) await h.cleanup(); });

const lost = () => NAMES.every((n) => { const r = h.registry()[n]; return r && r.lostAt > 0 && r.lostCause === 'oom' && r.restorePending !== true; });

test('a crash, and no server can be started: kept for the route, one push, nothing inside the daemon', async () => {
  const X = h.serverNow();
  await h.until(() => NAMES.every((n) => h.stampedWith(h.registry()[n], X)), ACT_MS, 'the sessions recorded in their server');
  h.units.failRun('Failed to connect to bus: No such file or directory');
  h.killServer();
  await h.until(() => h.pushes().length >= 1, ACT_MS, 'the push');
  await h.until(lost, ACT_MS, 'the sessions marked lost');
  await wait(1500);
  const pushes = h.pushes();
  assert.equal(pushes.length, 1, JSON.stringify(pushes));
  assert.match(pushes[0].text, /^The terminal server stopped \(noticed at \d{1,2}:\d\d [AP]M, out of memory\), and a new one could not be started\. 2 sessions are kept and can be brought back\.$/);
  assert.equal((await h.settledCalls()).length, 0);
  assert.equal(h.serverNow(), null, 'no server was started inside the daemon instead');
  assert.match(h.units.runCalls()[0] || '', /--unit=huginn-tmux /);
  const st = await d.api('/v1/status');
  assert.match(String(st.body.tmux.error), /could not start the server/);
  assert.equal(st.body.tmux.lost.count, 2);
});

test('a crash, and memory never comes back: the run gives up, the sessions are kept, the end push says why', async () => {
  // Back through the route first (no push), so there is a server to lose again.
  h.units.runWorks();
  assert.equal((await d.post('/v1/sessions/restore', {})).status, 202);
  await h.until(() => NAMES.every((n) => { const r = h.registry()[n]; return r && r.restoredAt > 0 && !h.marked(r); }), ACT_MS, 'the two back');
  const Y = h.serverNow();
  await h.until(() => NAMES.every((n) => h.stampedWith(h.registry()[n], Y)), ACT_MS, 'the two recorded in the new server');
  const calls0 = (await h.settledCalls()).length;
  h.meminfo(1);
  h.killServer();
  await h.until(() => h.pushes().length >= 3, ACT_MS, 'the start and the end push');
  await h.until(lost, ACT_MS, 'the sessions lost again, no longer pending');
  await wait(1000);
  const pushes = h.pushes().slice(1);
  assert.equal(pushes.length, 2, JSON.stringify(pushes));
  assert.match(pushes[0].text, /^The terminal server stopped \(noticed at .*, out of memory\)\. Bringing back 2 sessions/);
  assert.equal(pushes[1].text, `0 of 2 are back; 2 are kept and can be brought back (memory stayed low for 2 seconds): ${NAMES.join(', ')}.`);
  assert.equal((await h.settledCalls()).length, calls0, 'nothing restored under the floor');
  assert.ok(NAMES.every((n) => !h.hasSession(n)));
  const st = await d.api('/v1/status');
  assert.equal(st.body.tmux.lost.restoring, false);
  assert.equal(st.body.tmux.lost.count, 2);
});
