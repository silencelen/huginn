'use strict';
// R-restore hole 5 — on a host without systemd every loss reads `no-unit`,
// and `no-unit` used to mean no automatic restore AND no push: the sessions
// were lost in silence. Decided (R-restore2): `no-unit` is restored by itself,
// exactly like `unknown` — the run and its two pushes.
//
// tmuxServerHolder answers { unit: null } whenever unitsCanHoldServer() is
// false, and lossCause turns that into `no-unit` — the cause meant for a `cc`
// started over SSH, "a server that EXITS BY ITSELF when its last session
// ends". But on a host with no systemd the server is the daemon's own plain
// start, `start-server ; set-option -g exit-empty off` (R-lost2), and R-lost2
// also turns exit-empty off on every default-socket server it sees: such a
// server never ends by itself, so its going is a crash or a kill-server — the
// `unknown` case, which the order restores by itself. A container or a plain
// VM without systemd loses every session on an OOM and nobody is told.
//
// The host without systemd: no systemctl and no systemd-run handed to the
// daemon (a private socket then has neither — the same unitsCanHoldServer()
// === false a host without /run/systemd/system gives).
// SAFETY: test/lost-restore-harness.js.

require('./no-owner-contact'); // before any daemon is spawned
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const crypto = require('node:crypto');
const { harness, wait } = require('./lost-restore-harness');

const SOCK = `huginn-chkrst5-${process.pid}`;
const PFX = `cr5${process.pid}`;
const NAMES = [`${PFX}-a`, `${PFX}-b`];
const ID = Object.fromEntries(NAMES.map((n) => [n, crypto.randomUUID()]));
const ACT_MS = 25_000;

let h, d;

before(async () => {
  h = harness('chkrst5', SOCK);
  const now = Math.floor(Date.now() / 1000);
  h.seedRegistry(NAMES.map((name, i) => ({ name, createdAt: now - 400 + i, claudeSessionId: ID[name], cwd: h.tmp, updatedAt: now - 60 })));
  for (const [i, n] of NAMES.entries()) h.transcript(ID[n], h.tmp, 1000 * (i + 1));
  h.startServer();   // exit-empty off, as the daemon's plain start makes it
  for (const n of NAMES) h.newSession(n);
  h.meminfo(12);
  d = await h.boot({ HUGINN_APPD_SYSTEMCTL: '', HUGINN_APPD_SYSTEMD_RUN: '' });
  await h.registerPush(d);
});

after(async () => { if (h) await h.cleanup(); });

test('no systemd: a crashed server\'s sessions are brought back by themselves, and the person is told', async () => {
  const X = h.serverNow();
  await h.until(() => NAMES.every((n) => h.stampedWith(h.registry()[n], X)), ACT_MS, 'every session recorded in its server');
  h.tmux(['kill-server']);
  h.startServer();
  await h.until(() => /session restore: \d+ session\(s\) were in the tmux server that stopped/.test(h.log()), ACT_MS, 'the check ran');
  await h.until(() => h.pushes().length >= 2, ACT_MS, 'the automatic run\'s start and end pushes');
  await wait(1000);
  const back = NAMES.filter((n) => h.hasSession(n));
  assert.equal(back.length, NAMES.length,
    `the loss was read as ${JSON.stringify(Object.values(h.registry()).map((r) => r.lostCause))}: ${back.length} of ${NAMES.length} back`);
  for (const n of NAMES) assert.ok((await h.settledCalls()).some((c) => c.args === `--resume ${ID[n]}`), `${n} on its own conversation`);
  const pushes = h.pushes();
  assert.equal(pushes.length, 2, JSON.stringify(pushes));
  assert.match(pushes[0].text, /^The terminal server stopped \(noticed at \d{1,2}:\d\d [AP]M, cause unknown\)\. Bringing back 2 sessions/);
  assert.equal(pushes[1].text, '2 of 2 sessions are back.');
});
