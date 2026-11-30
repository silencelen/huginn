'use strict';
// Restore after a lost tmux server (2026-11-29): the end push counts only what THIS run recreated. An
// automatic run is waiting on memory; meanwhile a person makes one of its
// sessions again by hand. When the run gets to it, it is running already (not
// made twice), and the end push does not count it as brought back.
//
// SAFETY: test/lost-restore-harness.js.

require('./no-owner-contact'); // before any daemon is spawned
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const crypto = require('node:crypto');
const { harness, OOM_JOURNAL, wait } = require('./lost-restore-harness');

const SOCK = `huginn-lrremade-${process.pid}`;
const PFX = `k25${process.pid}`;
const A = `${PFX}-a`;   // the smallest transcript: first
const B = `${PFX}-b`;
const C = `${PFX}-c`;   // the biggest: last — remade by hand meanwhile
const NAMES = [A, B, C];
const ID = Object.fromEntries(NAMES.map((n) => [n, crypto.randomUUID()]));
const ACT_MS = 25_000;

let h, d;

before(async () => {
  h = harness('lrremade', SOCK);
  const now = Math.floor(Date.now() / 1000);
  h.seedRegistry(NAMES.map((name, i) => ({ name, createdAt: now - 400 + i, claudeSessionId: ID[name], cwd: h.tmp, updatedAt: now - 60 })));
  for (const [i, n] of NAMES.entries()) { h.transcript(ID[n], h.tmp, 1000 * (i + 1)); h.stateFile(n, ID[n], h.tmp); }
  h.rememberUnit('huginn-tmux.service');
  const X = h.startServer();
  for (const n of NAMES) h.newSession(n);
  h.units.unit('huginn-tmux.service', 'loaded', 'active', X.pid);
  h.journal(OOM_JOURNAL);
  h.meminfo(12);
  d = await h.boot();
  await h.registerPush(d);
});

after(async () => { if (h) await h.cleanup(); });

test('the end push does not count a session a person remade by hand', async () => {
  const X = h.serverNow();
  await h.until(() => NAMES.every((n) => h.stampedWith(h.registry()[n], X)), ACT_MS, 'every session recorded in its server');
  h.meminfo(1);   // the run will wait at its first session
  h.killServer({ unit: 'failed' });
  h.startServer();
  await h.until(() => h.pushes().length >= 1, ACT_MS, 'the start push');
  assert.match(h.pushes()[0].text, /Bringing back 3 sessions/);
  await h.until(() => /waiting before /.test(h.log()), ACT_MS, 'the run waiting for memory');
  // A person makes C again by hand, in the new server, while the run waits.
  h.newSession(C);
  await wait(1500);   // a few reconcile passes see it
  h.meminfo(12);
  await h.until(() => h.pushes().length >= 2, ACT_MS, 'the end push');
  await wait(500);

  const calls = await h.settledCalls();
  for (const n of [A, B]) assert.ok(calls.some((c) => c.args === `--resume ${ID[n]}`), `${n} back on its own conversation`);
  assert.ok(!calls.some((c) => c.args.split(' ').includes(ID[C])), 'C was not made twice');
  assert.match(h.allLogs(), new RegExp(`${C} is running already — not created twice`));
  const end = h.pushes()[1];
  assert.equal(end.title, 'Sessions restored');
  assert.doesNotMatch(end.text, /^3 of 3/, `the hand-made session is counted as brought back: ${end.text}`);
  assert.equal(end.text, `2 of 3 are back; ${C} was running again already.`);
});
