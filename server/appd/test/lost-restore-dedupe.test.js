'use strict';
// Restore after a lost tmux server (2026-11-29): two LIVE rows on one conversation, both in the lost
// server's last listing: only the newest comes back, the other is treated as
// ended (dropped, named in a line), and the conversation is resumed once.
//
// SAFETY: test/lost-restore-harness.js (private socket, stand-in claude,
// journalctl, systemctl, systemd-run, meminfo, boot id, recorded FCM).

require('./no-owner-contact'); // before any daemon is spawned
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const crypto = require('node:crypto');
const { harness, OOM_JOURNAL, wait } = require('./lost-restore-harness');

const SOCK = `huginn-lrdedupe-${process.pid}`;
const PFX = `k21${process.pid}`;
const OLD = `${PFX}-old`;   // made first, on conversation C
const NEW = `${PFX}-new`;   // made later, on the same conversation C
const P = `${PFX}-p`;       // plain, its own conversation
const ID_C = crypto.randomUUID();
const ID_P = crypto.randomUUID();
const ACT_MS = 25_000;

let h, d;

before(async () => {
  h = harness('lrdedupe', SOCK);
  const now = Math.floor(Date.now() / 1000);
  h.seedRegistry([
    { name: OLD, createdAt: now - 400, claudeSessionId: ID_C, cwd: h.tmp, updatedAt: now - 60 },
    { name: P, createdAt: now - 300, claudeSessionId: ID_P, cwd: h.tmp, updatedAt: now - 60 },
    { name: NEW, createdAt: now - 100, claudeSessionId: ID_C, cwd: h.tmp, updatedAt: now - 60 },
  ]);
  h.transcript(ID_C, h.tmp, 3000);
  h.transcript(ID_P, h.tmp, 2000);
  h.stateFile(OLD, ID_C, h.tmp);
  h.stateFile(NEW, ID_C, h.tmp);
  h.stateFile(P, ID_P, h.tmp);
  h.rememberUnit('huginn-tmux.service');
  const X = h.startServer();
  for (const n of [OLD, P, NEW]) h.newSession(n);
  h.units.unit('huginn-tmux.service', 'loaded', 'active', X.pid);
  h.journal(OOM_JOURNAL);
  h.meminfo(12);
  d = await h.boot();
  await h.registerPush(d);
});

after(async () => { if (h) await h.cleanup(); });

test('two live rows sharing a conversation — only the newest is restored, the conversation once', async () => {
  const X = h.serverNow();
  await h.until(() => [OLD, P, NEW].every((n) => h.stampedWith(h.registry()[n], X)), ACT_MS, 'every session recorded in its server');
  h.killServer({ unit: 'failed' });
  const Y = h.startServer();
  assert.notEqual(Y.pid, X.pid, 'a new server');
  await h.until(() => h.pushes().length >= 2, ACT_MS, 'the automatic run\'s end push');
  await wait(1000);

  const calls = await h.settledCalls();
  const onC = calls.filter((c) => c.args.split(' ').includes(ID_C));
  assert.equal(onC.length, 1, `conversation C resumed ${onC.length} times: ${JSON.stringify(calls)}`);
  assert.ok(h.hasSession(NEW), 'the newest row on C is back');
  assert.ok(!h.hasSession(OLD), 'the older row on C is not');
  assert.ok(h.hasSession(P) && calls.some((c) => c.args === `--resume ${ID_P}`), 'the plain one is back on its own conversation');
  assert.equal(h.registry()[OLD], undefined, 'the older row is dropped as ended');
  assert.match(h.allLogs(), new RegExp(`one conversation comes back once — ${OLD} \\(the same conversation as ${NEW}\\)`));
  const pushes = h.pushes();
  assert.equal(pushes.length, 2, JSON.stringify(pushes));
  assert.match(pushes[0].text, /Bringing back 2 sessions on their own conversations/);
  assert.equal(pushes[1].text, '2 of 2 sessions are back.');
});
