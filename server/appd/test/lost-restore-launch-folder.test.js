'use strict';
// After a reboot every session is relaunched in the folder it was started in
// (#93), with the real daemon: a row from before the change (only `cwd`, moved
// into a subfolder), one with its launch folder recorded, one whose folder is
// gone, one that never had a transcript.
//
// SAFETY: test/lost-restore-harness.js.

require('./no-owner-contact'); // before any daemon is spawned
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const { harness } = require('./lost-restore-harness');

const SOCK = `huginn-lrlaunch-${process.pid}`;
const PFX = `lrf${process.pid}`;
const N = (s) => `${PFX}-${s}`;
const names = ['old', 'rec', 'gone', 'fresh', 'left'].map(N);
const ID = Object.fromEntries(names.map((n) => [n, crypto.randomUUID()]));
const ACT_MS = 25_000;

let h, d, site, deep, away;

before(async () => {
  h = harness('lrlaunch', SOCK);
  site = path.join(h.tmp, 'site');
  deep = path.join(site, 'backups', 'recovered');
  away = path.join(h.tmp, 'away');
  for (const p of [deep, away]) fs.mkdirSync(p, { recursive: true });
  const now = Math.floor(Date.now() / 1000);
  const row = (s, cwd, more = {}) => ({
    name: N(s), createdAt: now - 500, claudeSessionId: ID[N(s)], cwd, updatedAt: now - 60, serverPid: 4747, serverStart: now - 90_000, ...more,
  });
  const gone = path.join(h.tmp, 'deleted');
  h.seedRegistry([
    row('old', deep),
    row('rec', deep, { launchCwd: site }),
    row('gone', path.join(gone, 'sub'), { launchCwd: gone }),
    row('fresh', deep, { launchCwd: site, claudeSessionId: null }),
    row('left', away),                       // works outside the folder it was started in
  ]);
  for (const s of ['old', 'rec', 'left']) h.transcript(ID[N(s)], site, 1000);
  h.transcript(ID[N('gone')], gone, 1000);
  h.rememberUnit('huginn-tmux.service');
  h.meminfo(12);
  h.reboot();
  d = await h.boot({ HUGINN_APPD_RESTORE_GAP_MS: '50' });
});

after(async () => { if (h) await h.cleanup(); });

test('each session starts in the folder it was started in', async () => {
  await h.until(() => /session restore \(reboot\): 5\/5 back/.test(h.log()), ACT_MS, 'the run\'s end');
  const calls = await h.settledCalls();
  const of = (s) => (calls.find((c) => c.args.includes(ID[N(s)])) || {}).cwd;
  assert.equal(of('old'), site, 'a row from before the change');
  assert.equal(of('rec'), site);
  assert.equal(of('left'), site, 'found in the transcript itself');
  assert.equal(of('gone'), h.tmp, 'the folder is gone: the server\'s own, and the conversation still comes back');
  assert.match(h.log(), new RegExp(`${N('gone')}: the folder it was started in is gone`));
  assert.equal((calls.find((c) => !c.args.includes('--resume')) || {}).cwd, site, 'no conversation yet: the recorded folder');
  const reg = h.registry();
  assert.equal(reg[N('old')].launchCwd, site, 'and it is recorded now');
});

test('a session known only from its hook gets its launch folder from its transcript, and keeps it', async () => {
  const n = N('hook');
  const id = crypto.randomUUID();
  const file = h.transcript(id, site, 1000);
  h.newSession(n, deep);
  const say = (cwd) => fs.writeFileSync(path.join(h.stateDir, n), JSON.stringify({ state: 'idle', sessionId: id, transcript: file, cwd, ts: Date.now() + 1000 }));
  say(deep);
  await h.until(() => (h.registry()[n] || {}).launchCwd, ACT_MS, 'the launch folder');
  assert.equal(h.registry()[n].launchCwd, site);
  say(away);
  await h.until(() => (h.registry()[n] || {}).cwd === away, ACT_MS, 'the working folder moving');
  assert.equal(h.registry()[n].launchCwd, site);
});

test('a session that came back elsewhere is read from the transcript that exists', async () => {
  // What the hook of a session relaunched in another folder says: a path under
  // THAT folder, where nothing is.
  const n = N('gone');
  const real = path.join(h.claudeDir, 'projects', path.join(h.tmp, 'deleted').replace(/\//g, '-'), `${ID[n]}.jsonl`);
  const said = path.join(h.claudeDir, 'projects', h.tmp.replace(/\//g, '-'), `${ID[n]}.jsonl`);
  assert.ok(fs.existsSync(real) && !fs.existsSync(said));
  fs.writeFileSync(path.join(h.stateDir, n), JSON.stringify({ state: 'idle', sessionId: ID[n], transcript: said, cwd: h.tmp, ts: Date.now() + 1000 }));
  const page = await h.until(async () => {
    const r = await d.api(`/v1/sessions/${n}/transcript`);
    return r.status === 200 ? r : null;
  }, ACT_MS, 'its conversation');
  assert.ok(JSON.stringify(page.body).includes('hello'), JSON.stringify(page.body).slice(0, 400));
  // Claude Code writes under the new folder after all: its own word again.
  fs.mkdirSync(path.dirname(said), { recursive: true });
  fs.writeFileSync(said, `${JSON.stringify({ type: 'user', message: { content: 'moved' }, sessionId: ID[n], cwd: h.tmp })}\n`);
  await h.until(async () => JSON.stringify((await d.api(`/v1/sessions/${n}/transcript`)).body).includes('moved'), ACT_MS, 'the new file');
});
