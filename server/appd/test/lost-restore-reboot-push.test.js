'use strict';
// Restore after a lost tmux server (2026-11-29): after a REBOOT, a restore run
// that gives up on memory and leaves sessions down says so, in one push.
//
// The old reboot restore had no memory gate, so it never left anyone behind
// and its silence was harmless; the paced run waits RESTORE_MEM_WAIT_MS, gives
// up and keeps the rest lost, and pushed nothing (it has no incident). Now a
// reboot run that ends with any session still down pushes "After the restart,
// N of M sessions are back; K are kept and can be brought back: …" — and one
// that brought every session back still says nothing.
//
// SAFETY: test/lost-restore-harness.js.

require('./no-owner-contact'); // before any daemon is spawned
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const crypto = require('node:crypto');
const { harness, wait } = require('./lost-restore-harness');

const SOCK = `huginn-lrrebootpush-${process.pid}`;
const PFX = `k29${process.pid}`;
const P = [1, 2].map((i) => `${PFX}-p${i}`);
const ID = Object.fromEntries(P.map((n) => [n, crypto.randomUUID()]));
const ACT_MS = 25_000;

let h, d;

before(async () => {
  h = harness('lrrebootpush', SOCK);
  // A first start on an empty host, only to register the phone.
  d = await h.boot();
  await h.registerPush(d);
  await d.stop();
  // The sessions that were running before the box went down.
  const now = Math.floor(Date.now() / 1000);
  h.seedRegistry(P.map((name, i) => ({
    name, createdAt: now - 400 + i, claudeSessionId: ID[name], cwd: h.tmp, updatedAt: now - 60, serverPid: 4646, serverStart: now - 90_000,
  })));
  for (const [i, n] of P.entries()) h.transcript(ID[n], h.tmp, 1000 * (i + 1));
  h.rememberUnit('huginn-tmux.service');
  h.meminfo(1);   // 1 GiB of 16: under the floor, and it stays there
  h.reboot();
  d = await h.boot({ HUGINN_APPD_RESTORE_MEM_WAIT_MS: '1500' });
});

after(async () => { if (h) await h.cleanup(); });

test('a reboot restore that gives up on memory says so', async () => {
  await h.until(() => /memory stayed under .* — giving up/.test(h.log()), ACT_MS, 'the run giving up');
  await wait(1500);
  assert.equal((await h.settledCalls()).length, 0, 'nothing recreated under the floor');
  const reg = h.registry();
  assert.ok(P.every((n) => reg[n] && reg[n].lostAt > 0), 'the sessions are kept, lost');
  const pushes = h.pushes();
  assert.ok(pushes.some((p) => /kept and can be brought back/.test(p.text)),
    `${P.length} sessions stayed down after the reboot and no push said so: ${JSON.stringify(pushes)}`);
  assert.deepEqual(pushes, [{
    title: 'Sessions after the restart',
    text: `After the restart, 0 of 2 sessions are back; 2 are kept and can be brought back: ${P.join(', ')}.`,
  }], 'one push, and only the one');
});
