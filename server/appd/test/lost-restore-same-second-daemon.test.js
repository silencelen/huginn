'use strict';
// Restore after a lost tmux server: a session that ENDED in the same second as
// the server's last listing is dropped as ended, never brought back; one
// LAUNCHED after that listing in the same second is brought back.
//
// The collision is written, not raced for: the daemon records A, E and L in
// server X and is stopped; its files are then left as a daemon leaves them when
// its last listing (A only, asked 400 ms into second S) fell in the second of
// E's last sighting (100 ms into S) and of L's launch (700 ms into S). X dies by
// the OOM killer and a new daemon starts on the new server.
//
// SAFETY: test/lost-restore-harness.js.

require('./no-owner-contact'); // before any daemon is spawned
require('./tmux-cleanup');
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const { harness, OOM_JOURNAL, wait } = require('./lost-restore-harness');

const SOCK = `huginn-lrsamesec-${process.pid}`;
const PFX = `k71${process.pid}`;
const A = `${PFX}-a`;   // in the last listing
const E = `${PFX}-e`;   // last seen 300 ms before the last listing, in its second: ended
const L = `${PFX}-l`;   // launched 300 ms after the last listing, in its second: alive
const ID = { [A]: crypto.randomUUID(), [E]: crypto.randomUUID(), [L]: crypto.randomUUID() };
const ACT_MS = 25_000;
// The confirm window outlasts the test: nothing here is pruned by an absence.
const ENV = { HUGINN_APPD_ABSENT_CONFIRM_MS: '120000' };

let h, d;

const lostFile = () => path.join(h.dataDir, 'lost-restore.json');
const onDisk = () => { try { return JSON.parse(fs.readFileSync(lostFile(), 'utf8')); } catch { return null; } };

before(async () => {
  h = harness('lrsamesec', SOCK);
  const now = Math.floor(Date.now() / 1000);
  h.seedRegistry([A, E, L].map((name, i) => ({ name, createdAt: now - 400 + i, claudeSessionId: ID[name], cwd: h.tmp, updatedAt: now - 60 })));
  [A, E, L].forEach((n, i) => { h.transcript(ID[n], h.tmp, 1000 * (i + 1)); h.stateFile(n, ID[n], h.tmp); });
  h.rememberUnit('huginn-tmux.service');
  const X = h.startServer();
  for (const n of [A, E, L]) h.newSession(n);
  h.units.unit('huginn-tmux.service', 'loaded', 'active', X.pid);
  h.journal(OOM_JOURNAL);
  h.meminfo(12);
  d = await h.boot(ENV);
});

after(async () => { if (h) await h.cleanup(); });

test('a listing stamps its rows and its watch to the millisecond; the listing without E was asked after E\'s last sighting', async () => {
  const X = h.serverNow();
  await h.until(() => [A, E, L].every((n) => h.stampedWith(h.registry()[n], X)), ACT_MS, 'all three recorded in their server');
  for (const n of [A, E, L]) {
    const r = h.registry()[n];
    assert.ok(Number.isSafeInteger(r.updatedAtMs) && Math.floor(r.updatedAtMs / 1000) === r.updatedAt,
      `${n}: updatedAtMs is the same write as updatedAt: ${JSON.stringify(r)}`);
  }
  h.tmux(['kill-session', '-t', `=${E}`]);
  await h.until(() => { const w = onDisk() && onDisk().watch; return !!w && Array.isArray(w.names) && !w.names.includes(E) && w.names.includes(A); },
    ACT_MS, 'the watch on disk lists the server without E');
  const w = onDisk().watch;
  const e = h.registry()[E];
  assert.ok(e, 'E is still recorded (inside the confirm window)');
  assert.ok(Number.isSafeInteger(w.listedAtMs) && Math.floor(w.listedAtMs / 1000) <= w.listedAt, `listedAtMs kept: ${JSON.stringify(w)}`);
  assert.ok(w.listedAtMs > e.updatedAtMs, `asked after E's last sighting: listing ${w.listedAtMs}, E ${e.updatedAtMs}`);
});

test('ended in the listing\'s own second: dropped as ended; launched in it: brought back', async () => {
  const X = h.serverNow();
  await h.until(() => [A, E, L].every((n) => h.stampedWith(h.registry()[n], X)), ACT_MS, 'all three recorded in their server');
  await h.until(() => onDisk() && onDisk().watch, ACT_MS, 'the watch on disk');
  await d.stop();
  if (h.hasSession(E)) h.tmux(['kill-session', '-t', `=${E}`]);

  // The files as the stopped daemon would have left them, the collision written in.
  const S = Math.floor(Date.now() / 1000) - 30;
  const reg = h.registry();
  const at = { [A]: 400, [E]: 100, [L]: 700 };
  for (const n of [A, E, L]) Object.assign(reg[n], { updatedAt: S, updatedAtMs: S * 1000 + at[n] });
  fs.writeFileSync(path.join(h.dataDir, 'active-sessions.json'), JSON.stringify({ version: 1, sessions: reg }, null, 2));
  const state = onDisk();
  state.watch = { ...state.watch, names: [A], listedAt: S, listedAtMs: S * 1000 + 400 };
  fs.writeFileSync(lostFile(), JSON.stringify(state));

  h.killServer({ unit: 'failed' });
  h.startServer();
  d = await h.boot(ENV);
  await h.until(async () => h.hasSession(A) && h.hasSession(L)
    && (await h.settledCalls()).filter((c) => c.args === `--resume ${ID[A]}` || c.args === `--resume ${ID[L]}`).length >= 2,
  ACT_MS, 'A and L back on their own conversations');
  await wait(1500);

  const r = h.registry();
  assert.ok(!h.hasSession(E), 'E is not brought back');
  assert.ok(!(await h.settledCalls()).some((c) => c.args.split(' ').includes(ID[E])), 'E\'s conversation is not resumed');
  assert.equal(r[E], undefined, `E's row is dropped: ${JSON.stringify(r[E])}`);
  assert.match(h.allLogs(), new RegExp(`${E} ended in the tmux server before it stopped \\(not in its last listing\\)`));
  for (const n of [A, L]) {
    assert.ok(r[n] && !h.marked(r[n]), `${n} runs again, unmarked: ${JSON.stringify(r[n])}`);
    assert.ok(Number.isSafeInteger(r[n].updatedAtMs) && Math.floor(r[n].updatedAtMs / 1000) === r[n].updatedAt && r[n].updatedAtMs > S * 1000 + 700,
      `${n}: relaunch stamped to the millisecond: ${JSON.stringify(r[n])}`);
  }
});
