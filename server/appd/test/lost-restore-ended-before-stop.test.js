'use strict';
// Restore after a lost tmux server (2026-11-29): a row that ENDED in the old server before it stopped
// (inside the confirm window: its row still recorded, its name absent from the
// server's last listing) is dropped as an end: never marked lost, never listed
// as lost, never brought back; the push counts only the one that was alive.
//
// SAFETY: test/lost-restore-harness.js.

require('./no-owner-contact'); // before any daemon is spawned
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const { harness, OOM_JOURNAL, wait } = require('./lost-restore-harness');

const SOCK = `huginn-lrendedstop-${process.pid}`;
const PFX = `k22${process.pid}`;
const A = `${PFX}-a`;   // alive until the crash
const E = `${PFX}-e`;   // ended in the old server before the crash
const ID_A = crypto.randomUUID();
const ID_E = crypto.randomUUID();
const ACT_MS = 25_000;

let h, d;

before(async () => {
  h = harness('lrendedstop', SOCK);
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
  // A confirm window long enough that E's row is still recorded when the server dies.
  d = await h.boot({ HUGINN_APPD_ABSENT_CONFIRM_MS: '8000' });
  await h.registerPush(d);
});

after(async () => { if (h) await h.cleanup(); });

test('a row that ended in the old server before the stop is dropped as ended, not marked lost', async () => {
  const X = h.serverNow();
  await h.until(() => [A, E].every((n) => h.stampedWith(h.registry()[n], X)), ACT_MS, 'both recorded in their server');
  h.tmux(['kill-session', '-t', `=${E}`]);
  // ⚠ WAIT FOR THE LISTING THAT NO LONGER HAS E, NOT FOR TIME. "Ended before the stop"
  // means, to the daemon, that the server's last listing did not have E; a fixed 2.5 s
  // lost that race whenever no listing ran in it (the last listing still named E, so E
  // was rightly alive at the loss, and this test failed for a reason about scheduling).
  // The daemon keeps its last listing in data/lost-restore.json whenever the names change.
  await h.until(() => {
    try {
      const w = JSON.parse(fs.readFileSync(path.join(h.dataDir, 'lost-restore.json'), 'utf8')).watch;
      return !!w && Array.isArray(w.names) && w.names.includes(A) && !w.names.includes(E);
    } catch { return false; }
  }, ACT_MS, 'a listing of the server without E');
  assert.ok(h.registry()[E], 'E\'s row is still recorded (inside the confirm window)');

  // Every 50 ms from the crash on: was E ever marked lost, or listed as lost?
  let markedSeen = null;
  let listedSeen = false;
  let sampling = true;
  const sampler = (async () => {
    while (sampling) {
      const r = h.registry()[E];
      if (r && h.marked(r) && !markedSeen) markedSeen = JSON.stringify(r);
      try {
        const l = await d.api('/v1/sessions/lost');
        if (l.status === 200 && (l.body.sessions || []).some((s) => s.name === E)) listedSeen = true;
      } catch { /* the daemon is busy */ }
      await wait(50);
    }
  })();

  h.killServer({ unit: 'failed' });
  h.startServer();
  await h.until(() => h.pushes().length >= 2, ACT_MS, 'the automatic run\'s end push');
  await wait(1000);
  sampling = false;
  await sampler;

  assert.equal(markedSeen, null, `E was marked lost on the way: ${markedSeen}`);
  assert.equal(listedSeen, false, 'E was listed by GET /v1/sessions/lost');
  assert.equal(h.registry()[E], undefined, 'E\'s row is dropped');
  assert.match(h.allLogs(), new RegExp(`${E} ended in the tmux server before it stopped \\(not in its last listing\\)`));
  assert.ok(!h.hasSession(E), 'E is not brought back');
  assert.ok(!(await h.settledCalls()).some((c) => c.args.split(' ').includes(ID_E)), 'E\'s conversation is not resumed');
  assert.ok(h.hasSession(A) && (await h.settledCalls()).some((c) => c.args === `--resume ${ID_A}`), 'A is back on its own conversation');
  const pushes = h.pushes();
  assert.equal(pushes.length, 2, JSON.stringify(pushes));
  assert.match(pushes[0].text, /Bringing back 1 session on its own conversation\.$/);
  assert.equal(pushes[1].text, '1 of 1 session is back.');
});
