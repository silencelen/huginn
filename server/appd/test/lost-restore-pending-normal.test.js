'use strict';
// Restore after a lost tmux server (2026-11-29): a person's restore (a ROUTE run) of sessions a person
// had stopped (`normal`) was going when this daemon stopped: their rows carry
// `restorePending`. The next start finishes them whatever their cause, through
// the run's gate (memory floor, smallest first, one at a time), in each of the
// three shapes a start can have: the same boot with no server, a server that
// answers, and a reboot. A person's run says nothing (no push).
//
// SAFETY: test/lost-restore-harness.js.

require('./no-owner-contact'); // before any daemon is spawned
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const { harness, OOM_JOURNAL, wait } = require('./lost-restore-harness');

const SOCK = `huginn-lrpendnormal-${process.pid}`;
const PFX = `k24${process.pid}`;
const SET = (t) => [1, 2, 3].map((i) => `${PFX}${t}-p${i}`);
const ID = {};
const ACT_MS = 25_000;
const NORMAL_JOURNAL = 'huginn-tmux.service: Deactivated successfully.';

let h, d;

const bootId = () => fs.readFileSync(path.join(h.tmp, 'boot_id'), 'utf8').trim().toLowerCase();

/** [names] lost with a server a person stopped, a person's restore of them going (sizes 3000, 1000, 2000). */
function seedPending(names) {
  const now = Math.floor(Date.now() / 1000);
  const sizes = [3000, 1000, 2000];
  h.seedRegistry(names.map((name, i) => {
    ID[name] = crypto.randomUUID();
    h.transcript(ID[name], h.tmp, sizes[i]);
    return {
      name, createdAt: now - 400 + i, claudeSessionId: ID[name], cwd: h.tmp, updatedAt: now - 400,
      lostAt: now - 330, lostServer: { pid: 4343, start: now - 90_000 }, lostCause: 'normal', restorePending: true, lostBoot: bootId(),
    };
  }));
  const began = Date.now() - 60_000;
  fs.writeFileSync(path.join(h.dataDir, 'lost-restore.json'), JSON.stringify({
    v: 1, bootId: bootId(), run: { reason: 'route', auto: false, names, startedAt: began, incident: null },
  }));
}

async function checkBack(names, calls) {
  for (const n of names) {
    assert.ok(h.hasSession(n), `${n} is back`);
    assert.ok(calls.some((c) => c.args === `--resume ${ID[n]}`), `${n} on its own conversation: ${JSON.stringify(calls)}`);
  }
  // The daemon writes a session's line after it has made it: the last one may still be on its way.
  await h.until(() => names.every((n) => h.restoreOrder().includes(n)), ACT_MS, 'the journal to name each of them');
  // Smallest transcript first: p2 (1000), p3 (2000), p1 (3000).
  assert.deepEqual(h.restoreOrder().slice(-3), [names[1], names[2], names[0]]);
}

before(async () => {
  h = harness('lrpendnormal', SOCK);
  h.rememberUnit('huginn-tmux.service');
  h.journal(NORMAL_JOURNAL);
});

after(async () => { if (h) await h.cleanup(); });

test('the same boot, no server — a person\'s pending restore of normal rows is finished, through the memory gate', async () => {
  const N = SET('a');
  seedPending(N);
  h.meminfo(1);   // 1 GiB of 16: under the floor
  d = await h.boot();
  await wait(3000);
  assert.equal((await h.settledCalls()).length, 0, 'nothing recreated under the memory floor');
  h.meminfo(12);
  await h.until(() => N.every((n) => h.hasSession(n)), ACT_MS, 'the pending normal rows back after a same-boot no-server start');
  await checkBack(N, await h.settledCalls());
  assert.match(h.log(), /the same boot: this daemon restarted after the loss/, 'the same-boot path');
  assert.match(h.log(), /3 session\(s\) somebody asked for were still to be brought back/);
  assert.equal(h.pushes().length, 0, 'a person\'s run pushes nothing');
});

test('a server that answers — a person\'s pending restore of normal rows is finished', async () => {
  await d.stop();
  h.killServer();
  h.startServer();
  const N = SET('b');
  seedPending(N);
  const calls0 = (await h.settledCalls()).length;
  d = await h.boot();
  await h.until(() => N.every((n) => h.hasSession(n)), ACT_MS, 'the pending normal rows back beside a server that answers');
  await checkBack(N, (await h.settledCalls()).slice(calls0));
  assert.match(h.log(), /3 session\(s\) were still to be brought back when this daemon stopped/, 'the resume path');
});

test('a reboot — a person\'s pending restore of normal rows is finished', async () => {
  await d.stop();
  h.killServer();
  const N = SET('c');
  seedPending(N);
  h.reboot();
  const calls0 = (await h.settledCalls()).length;
  d = await h.boot();
  await h.until(() => N.every((n) => h.hasSession(n)), ACT_MS, 'the pending normal rows back after a reboot');
  await checkBack(N, (await h.settledCalls()).slice(calls0));
  assert.match(h.log(), /tmux server is gone \(reboot\?\); 3 recorded session\(s\) to bring back/, 'the reboot path');
});
