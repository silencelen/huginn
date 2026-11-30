'use strict';
// Why the tmux server stopped decides whether its sessions come back by
// themselves (2026-11-29), and nothing a restore is about to resume is lost
// meanwhile.
//
// The cause is read, read-only, from the journal of the unit that held the
// server: an OOM kill, a signal, an exit code or a unit whose journal says
// nothing readable bring the sessions back by themselves; a clean stop (a
// person ran `tmux kill-server`) keeps them lost, for the restore route only:
// not at the next start, not at a reboot. A server in no unit at all is read
// like an unreadable journal (R-restore2: no server here exits by itself).
//
// Against a real daemon on a private tmux server, in order (each test starts
// where the last one left the host):
//   1. ATTACK 2 + 6 + 9: a unit, an unreadable journal: an automatic run; under
//      the memory floor nothing is made, raised the run goes on; the daemon is
//      stopped mid-run and the next start finishes the rest — only those;
//   2. ATTACK 6: a server in no service unit: like unknown — here inside the storm window: kept, one push;
//   3. ATTACK 5: a clean stop: no run, one push; GET lists them;
//   4. ATTACK 5: neither a restart nor a same-boot start brings them back; a reboot brings back the no-unit ones only;
//   5. ATTACK 5: POST does;
//   6. ATTACK 11: a lost session's transcript is live for the cleanup.
// SAFETY: see test/lost-restore-harness.js.

require('./no-owner-contact'); // before any daemon is spawned
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const crypto = require('node:crypto');
const fs = require('node:fs');
const { harness, wait } = require('./lost-restore-harness');

const SOCK = `huginn-lostcause-${process.pid}`;
const PFX = `lc${process.pid}`;
const U = [1, 2, 3].map((i) => `${PFX}-u${i}`);   // lost with a crash, then with a server in no unit
const N = [1, 2].map((i) => `${PFX}-n${i}`);      // lost with a clean stop
const N0 = `${PFX}-n0`;                           // lost with a clean stop before this daemon started
const ID = Object.fromEntries([...U, ...N, N0].map((n) => [n, crypto.randomUUID()]));
const CONTROL = crypto.randomUUID();              // the transcript of a session that ended long ago
const ACT_MS = 25_000;
const GAP_MS = 2500;

let h, d, tr;

before(async () => {
  h = harness('lostcause', SOCK);
  const now = Math.floor(Date.now() / 1000);
  h.seedRegistry([
    ...U.map((name, i) => ({ name, createdAt: now - 400 + i, claudeSessionId: ID[name], cwd: h.tmp, updatedAt: now - 60 })),
    {
      name: N0, createdAt: now - 9000, claudeSessionId: ID[N0], cwd: h.tmp, updatedAt: now - 3700,
      lostAt: now - 3600, lostServer: { pid: 4242, start: now - 90_000 }, lostCause: 'normal',
    },
  ]);
  // Ten days old, every one: past the cleanup's seven-day cut.
  tr = {
    [U[0]]: h.transcript(ID[U[0]], h.tmp, 1000, 10),
    [U[1]]: h.transcript(ID[U[1]], h.tmp, 2000, 10),
    [U[2]]: h.transcript(ID[U[2]], h.tmp, 3000, 10),
    [N0]: h.transcript(ID[N0], h.tmp, 1500, 10),
    control: h.transcript(CONTROL, h.tmp, 1500, 10),
  };
  h.rememberUnit('huginn-tmux.service');
  const X = h.startServer();
  for (const n of U) h.newSession(n);
  h.units.unit('huginn-tmux.service', 'loaded', 'active', X.pid);
  h.journalFail();
  h.meminfo(1);
  d = await h.boot({ HUGINN_APPD_RESTORE_GAP_MS: String(GAP_MS) });
  await h.registerPush(d);
});

after(async () => { if (h) await h.cleanup(); });

const lostWith = (names, cause) => names.every((n) => { const r = h.registry()[n]; return r && r.lostAt > 0 && r.lostCause === cause; });
const back = (names) => names.every((n) => { const r = h.registry()[n]; return r && r.restoredAt > 0 && !h.marked(r); });

test('ATTACK 2 + 6 + 9: an unreadable journal is still a crash: the run waits for memory, goes on when it is there, and a daemon stopped mid-run is finished by the next', async () => {
  const X = h.serverNow();
  await h.until(() => U.every((n) => h.stampedWith(h.registry()[n], X)), ACT_MS, 'the sessions recorded in their server');
  h.killServer();
  await h.until(() => h.pushes().length >= 1, ACT_MS, 'the start push');
  assert.match(h.pushes()[0].text, /^The terminal server stopped \(noticed at \d{1,2}:\d\d [AP]M, cause unknown\)\. Bringing back 3 sessions on their own conversations, smallest first\.$/);
  assert.equal(h.units.runCalls().length, 1, 'no server was left: one started, as a unit');
  await h.until(() => U.every((n) => h.registry()[n] && h.registry()[n].restorePending === true), ACT_MS, 'the run\'s rows pending');
  assert.ok(lostWith(U, 'unknown'));
  const st = await d.api('/v1/status');
  assert.equal(st.body.tmux.lost.count, 4, 'the three, and the one a person stopped before');
  assert.equal(st.body.tmux.lost.cause, 'unknown', 'the latest loss\'s cause');
  assert.equal(st.body.tmux.lost.restoring, true);
  assert.equal(st.body.tmux.lost.auto, true);

  // ATTACK 2: under the floor (1 GiB of 16; the floor is 4 GiB), nothing is made.
  await wait(1500);
  assert.equal((await h.settledCalls()).length, 0, 'nothing restored under the memory floor');
  assert.ok(U.every((n) => !h.hasSession(n)));
  h.meminfo(12);
  // The daemon's own record, not the stand-in's log, which lags it: stopped on the log, the daemon
  // could be making the second session already.
  await h.until(() => back([U[0]]), ACT_MS, 'the first session back once memory is');

  // ATTACK 9: stopped between two sessions (one every GAP_MS).
  await d.stop();
  assert.equal((await h.settledCalls()).length, 1, 'stopped before the second');
  assert.ok((await h.settledCalls())[0].args.split(' ').includes(ID[U[0]]), 'the smallest first');
  assert.ok(back([U[0]]));
  assert.ok(U.slice(1).every((n) => h.registry()[n].restorePending === true), 'the rest still pending');

  d = await h.boot({ HUGINN_APPD_RESTORE_GAP_MS: String(GAP_MS) });
  await h.until(() => h.claudeCalls().length >= 3, ACT_MS, 'the next start to finish the pending two');
  await h.until(() => back(U), ACT_MS, 'all three back and unmarked');
  const calls = await h.settledCalls();
  for (const n of U) assert.equal(calls.filter((c) => c.args === `--resume ${ID[n]}`).length, 1, `${n} once, on its own conversation`);
  await h.until(() => h.pushes().length >= 2, ACT_MS, 'the end push');
  await wait(1000);
  assert.equal((await h.settledCalls()).length, 3, 'only the pending rows');
  assert.equal(h.registry()[N0].lostCause, 'normal', 'the row a person stopped stays lost');
  assert.ok(!h.hasSession(N0));
  const pushes = h.pushes();
  assert.equal(pushes.length, 2, JSON.stringify(pushes));
  assert.equal(pushes[1].text, '3 of 3 sessions are back.');
  assert.equal(h.units.runCalls().length, 1, 'the next start found the server the run had started');
});

test('ATTACK 6: a server in NO service unit stops — read like unknown: inside the storm window, kept with one push', async () => {
  const Y = h.serverNow();
  assert.ok(Y, 'the run\'s server');
  h.cgroup('self', '0::/system.slice/huginn-appd.service\n');
  h.cgroup(Y.pid, '0::/user.slice/user-0.slice/session-7.scope\n');
  await h.until(() => /is in no service unit of its own/.test(h.log()), ACT_MS, 'the daemon to learn the server is in no unit');
  await wait(4 * 250);   // a reconcile pass or two that see it so
  const pushes0 = h.pushes().length;
  const runs0 = h.units.runCalls().length;
  const asked0 = h.journalCalls().length;
  h.killServer();
  await h.until(() => lostWith(U, 'no-unit'), ACT_MS, 'the sessions marked lost, no unit');
  await h.until(() => h.pushes().length > pushes0, ACT_MS, 'the push');
  await wait(1500);
  const pushes = h.pushes().slice(pushes0);
  assert.equal(pushes.length, 1, JSON.stringify(pushes));
  assert.match(pushes[0].text, /^The terminal server stopped again \(noticed at \d{1,2}:\d\d [AP]M, cause unknown\), less than 30 minutes after the last automatic restore began\. 3 sessions are kept and can be brought back\.$/);
  assert.equal((await h.settledCalls()).length, 3, 'nothing started');
  assert.equal(h.units.runCalls().length, runs0, 'no server started');
  assert.equal(h.journalCalls().length, asked0, 'no unit, no journal to ask');
  assert.ok(U.every((n) => h.registry()[n].restorePending !== true));
  assert.equal(h.serverNow(), null);
});

test('ATTACK 5: a clean stop of the unit (somebody ran kill-server) — no run, one push; GET lists them', async () => {
  const W = h.startServer();
  for (const n of N) {
    h.newSession(n);
    h.stateFile(n, ID[n], h.tmp);
    h.transcript(ID[n], h.tmp, 1200);
  }
  h.cgroup(W.pid, '0::/system.slice/huginn-tmux-3.service\n');
  h.units.unit('huginn-tmux-3.service', 'loaded', 'active', W.pid);
  await h.until(() => /runs in huginn-tmux-3\.service/.test(h.log()), ACT_MS, 'the daemon to learn the server\'s unit');
  await h.until(() => N.every((n) => h.stampedWith(h.registry()[n], W) && h.registry()[n].claudeSessionId === ID[n]),
    ACT_MS, 'the two recorded with their conversations');
  await wait(4 * 250);
  h.journal('huginn-tmux-3.service: Deactivated successfully.\nhuginn-tmux-3.service: Consumed 3min 1.000s CPU time.');
  const pushes0 = h.pushes().length;
  const runs0 = h.units.runCalls().length;
  h.killServer();
  await h.until(() => h.pushes().length > pushes0, ACT_MS, 'the push');
  await h.until(() => lostWith(N, 'normal'), ACT_MS, 'the two lost, a person\'s stop');
  await wait(1500);
  const pushes = h.pushes().slice(pushes0);
  assert.equal(pushes.length, 1, JSON.stringify(pushes));
  assert.equal(pushes[0].title, 'Terminal server stopped');
  assert.match(pushes[0].text, /^The terminal server was shut down \(noticed at \d{1,2}:\d\d [AP]M\)\. 2 sessions are kept and can be brought back\.$/);
  assert.match(h.journalCalls().slice(-1)[0], /^-u huginn-tmux-3\.service /, 'the journal of the unit that held it');
  assert.equal((await h.settledCalls()).length, 3);
  assert.equal(h.units.runCalls().length, runs0);
  const lost = await d.api('/v1/sessions/lost');
  assert.equal(lost.status, 200);
  const causes = Object.fromEntries(lost.body.sessions.map((r) => [r.name, r.cause]));
  assert.deepEqual(causes, { [N0]: 'normal', [N[0]]: 'normal', [N[1]]: 'normal', [U[0]]: 'no-unit', [U[1]]: 'no-unit', [U[2]]: 'no-unit' });
});

test('ATTACK 5: neither an appd restart nor a same-boot start brings a person\'s stop back; a reboot brings back only the rest', async () => {
  // A restart beside a living server.
  h.startServer();
  await d.stop();
  d = await h.boot();
  await wait(2000);
  assert.equal((await h.settledCalls()).length, 3, 'a restart restored nothing');
  assert.ok(lostWith([N0, ...N], 'normal') && lostWith(U, 'no-unit'));
  // The same boot, no server at all (systemd says the unit has none): this
  // daemon restarted after losses it had already judged — nothing more.
  await d.stop();
  h.killServer();
  const runs0 = h.units.runCalls().length;
  d = await h.boot();
  await wait(2000);
  assert.equal((await h.settledCalls()).length, 3, 'a same-boot restart restored nothing');
  assert.equal(h.units.runCalls().length, runs0, 'and started no server for it');
  assert.equal(h.serverNow(), null);
  assert.ok(lostWith([N0, ...N], 'normal') && lostWith(U, 'no-unit'));
  // A reboot (a new boot id): the sessions a crash lost (no-unit) come back,
  // paced, smallest first; a person's stop stays kept.
  await d.stop();
  h.reboot();
  d = await h.boot({ HUGINN_APPD_RESTORE_GAP_MS: String(GAP_MS) });
  await h.until(() => back(U), ACT_MS, 'the no-unit sessions back after the reboot');
  await wait(1000);
  const calls = (await h.settledCalls()).slice(3);
  assert.equal(calls.length, 3, JSON.stringify(calls));
  for (const n of U) assert.ok(calls.some((c) => c.args === `--resume ${ID[n]}`), `${n} on its own conversation`);
  assert.deepEqual(h.restoreOrder().slice(-3), U, 'smallest first');
  assert.ok(lostWith([N0, ...N], 'normal'), 'a person\'s stop is still kept');
  assert.match(h.log(), /waits? for (a person|the restore route)|kept for the restore route/);
  // Running sessions: their hook writes their state files.
  for (const n of U) h.stateFile(n, ID[n], h.tmp);
});

test('ATTACK 5: POST /v1/sessions/restore brings back the ones named', async () => {
  const r = await d.post('/v1/sessions/restore', { names: N });
  assert.equal(r.status, 202, JSON.stringify(r.body));
  await h.until(() => back(N), ACT_MS, 'the two back');
  const calls = (await h.settledCalls()).slice(6);
  for (const n of N) assert.ok(calls.some((c) => c.args === `--resume ${ID[n]}`), `${n} on its own conversation`);
  assert.equal(calls.length, 2);
  assert.ok(lostWith([N0], 'normal'), 'the one not named is still kept');
});

test('ATTACK 11: a lost session\'s transcript is live for the cleanup: never compressed or offered', async () => {
  const r = await d.post('/v1/cleanup/transcripts', { olderThanDays: 7, action: 'compress' });
  assert.equal(r.status, 200, JSON.stringify(r.body));
  assert.ok(!fs.existsSync(tr.control) && fs.existsSync(`${tr.control}.gz`), 'the ended session\'s transcript was compressed');
  for (const n of [...U, N0]) {
    assert.ok(fs.existsSync(tr[n]), `${n}'s transcript is still there`);
    assert.ok(!fs.existsSync(`${tr[n]}.gz`), `${n}'s transcript was not compressed`);
  }
  assert.ok(r.body.skippedLive >= 4, JSON.stringify(r.body));
});
