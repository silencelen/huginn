'use strict';
// R-restore hole 1 — a session that ENDED in the old server, minutes before
// that server died, is brought back by the automatic restore; and with it a
// conversation that another session already carries on runs twice.
//
// The registry keeps an ended session's row until the confirm window (55 s,
// at a 60 s pass) has passed, so for up to about two minutes after a session
// closes from inside (`exit` in its shell, a kill-session by hand) its row is
// still recorded in the server. lostCandidates takes every row recorded in the
// lost server that is not live in the new one — including a row that was
// already ABSENT from the old server's own listings, which is no session lost
// with its server: it was gone before the server went.
//
// SAFETY: test/lost-restore-harness.js (private socket, stand-in claude,
// journalctl, systemctl, systemd-run, meminfo, recorded FCM).

require('./no-owner-contact'); // before any daemon is spawned
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const crypto = require('node:crypto');
const { harness, OOM_JOURNAL, wait } = require('./lost-restore-harness');

const SOCK = `huginn-chkrst1-${process.pid}`;
const PFX = `cr1${process.pid}`;
const A = `${PFX}-a`;   // a plain session, live until the crash
const E = `${PFX}-e`;   // ended in the old server before the crash
const B = `${PFX}-b`;   // carries on E's conversation after E ended
const ID_A = crypto.randomUUID();
const ID_E = crypto.randomUUID();
const ACT_MS = 25_000;

let h, d;

before(async () => {
  h = harness('chkrst1', SOCK);
  const now = Math.floor(Date.now() / 1000);
  h.seedRegistry([
    { name: A, createdAt: now - 400, claudeSessionId: ID_A, cwd: h.tmp, updatedAt: now - 60 },
    { name: E, createdAt: now - 300, claudeSessionId: ID_E, cwd: h.tmp, updatedAt: now - 60 },
    { name: B, createdAt: now - 200, claudeSessionId: ID_E, cwd: h.tmp, updatedAt: now - 60 },
  ]);
  h.transcript(ID_A, h.tmp, 2000);
  h.transcript(ID_E, h.tmp, 3000);
  h.stateFile(A, ID_A, h.tmp);
  h.stateFile(E, ID_E, h.tmp);
  h.stateFile(B, ID_E, h.tmp);
  h.rememberUnit('huginn-tmux.service');
  const X = h.startServer();
  for (const n of [A, E, B]) h.newSession(n);
  h.units.unit('huginn-tmux.service', 'loaded', 'active', X.pid);
  h.journal(OOM_JOURNAL);
  h.meminfo(12);
  // A confirm window long enough that E's row is still there when the server
  // dies (production: 55 s at a 60 s pass, so up to ~2 minutes).
  d = await h.boot({ HUGINN_APPD_ABSENT_CONFIRM_MS: '8000' });
  await h.registerPush(d);
});

after(async () => { if (h) await h.cleanup(); });

test('a session that ended in the old server before it died is not brought back, and no conversation is resumed twice', async () => {
  const X = h.serverNow();
  await h.until(() => [A, E, B].every((n) => h.stampedWith(h.registry()[n], X)), ACT_MS, 'every session recorded in its server');
  // E ends in the SAME server, the way a session closes from inside.
  h.tmux(['kill-session', '-t', `=${E}`]);
  // Ten listings of that server go by without E; its row waits out the window.
  await wait(2500);
  assert.ok(h.registry()[E], 'E\'s row is still recorded (inside the confirm window)');
  assert.ok(!h.hasSession(E), 'E ended');

  h.killServer({ unit: 'failed' });
  const Y = h.startServer();
  assert.notEqual(Y.pid, X.pid, 'a new server');
  await h.until(() => h.pushes().length >= 2, ACT_MS, 'the automatic run\'s end push');
  await wait(500);

  const calls = await h.settledCalls();
  assert.ok(calls.some((c) => c.args === `--resume ${ID_A}`), `A came back: ${JSON.stringify(calls)}`);
  assert.ok(!h.hasSession(E), `E had ENDED in the old server before it died, and was brought back: ${JSON.stringify(calls)}`);
  const twice = calls.filter((c) => c.args.split(' ').includes(ID_E));
  assert.ok(twice.length <= 1, `one conversation resumed ${twice.length} times: ${JSON.stringify(twice)}`);
});
