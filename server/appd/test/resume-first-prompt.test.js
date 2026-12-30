'use strict';
// A message for a session that appd brought back with `--resume` and that is
// still reading its conversation (#90). Claude Code is in front, nothing is
// drawn yet, and the startup grace is over: the message was typed into the
// blank pane and its Enter used up, so it stood unsent in the box when that
// came. Now it waits for the first prompt box, and goes in then, once.
//
// The daemon, tmux and the terminal are real; `claude` is fixtures/slow-resume.js.
// SAFETY: test/lost-restore-harness.js.

require('./no-owner-contact'); // before any daemon is spawned
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const { harness, wait } = require('./lost-restore-harness');
const { budget } = require('./load-budget');

const SOCK = `huginn-resprompt-${process.pid}`;
const PFX = `rfp${process.pid}`;
const N = (s) => `${PFX}-${s}`;
const names = ['slow', 'keys', 'ends', 'killed', 'digest', 'two'].map(N);
const ID = Object.fromEntries(names.map((n) => [n, crypto.randomUUID()]));
const GRACE = 600;

let h, d, slow;
const file = (n, what) => path.join(slow, `${ID[n] || n}.${what}`);
const has = (n, what) => fs.existsSync(file(n, what));
const readOr = (f) => { try { return fs.readFileSync(f, 'utf8'); } catch { return ''; } };
const tell = (n, what) => fs.writeFileSync(file(n, what), '');
const send = (n, text) => d.post(`/v1/sessions/${n}/keys`, { text, keys: ['Enter'] });
const pane = (n) => h.tmux(['capture-pane', '-p', '-t', `=${n}:`]).trim();
const until = (fn, what) => h.until(fn, budget(20_000), what);

function standIn() {
  slow = path.join(h.tmp, 'slow');
  fs.mkdirSync(slow);
  // argv[0] is `claude`, as the real one's: that is how appd knows who reads a pane.
  fs.writeFileSync(path.join(h.tmp, 'bin', 'claude'), ['#!/bin/bash',
    'case "$1" in --version|-v) echo "2.0.0 (Claude Code)"; exit 0 ;; auth|-p|--print|mcp|config|doctor|update) exit 1 ;; esac',
    `export HG_SLOW_DIR='${slow}'`,
    `exec -a claude '${process.execPath}' '${path.join(__dirname, 'fixtures', 'slow-resume.js')}' "$@"`, ''].join('\n'), { mode: 0o755 });
}

before(async () => {
  h = harness('resprompt', SOCK);
  standIn();
  const now = Math.floor(Date.now() / 1000);
  h.seedRegistry(names.map((name, i) => ({
    name, createdAt: now - 500 + i, claudeSessionId: ID[name], cwd: h.tmp, updatedAt: now - 60, serverPid: 4747, serverStart: now - 90_000,
  })));
  for (const n of names) h.transcript(ID[n], h.tmp, 1000);
  h.rememberUnit('huginn-tmux.service');
  h.meminfo(12);
  h.reboot();
  d = await h.boot({
    HUGINN_APPD_RESTORE_GAP_MS: '50', HUGINN_APPD_STARTUP_GRACE_MS: String(GRACE), HUGINN_APPD_RESUME_LOOK_MS: '200',
  });
  await until(() => names.every((n) => has(n, 'up')), 'every stand-in to run');
  await wait(GRACE + 300);   // the startup grace is over for every one of them
});

after(async () => { if (h) await h.cleanup(); });

test('a message waits for the first prompt box, past the startup grace, and goes in once', async () => {
  const n = N('slow');
  const said = send(n, 'the digest of the day');
  await until(() => h.log().includes(`${n}: claude is still reading its conversation`), 'the hold');
  const typing = await d.api(`/v1/sessions/${n}/typing`);
  assert.equal(typing.body.blockedBy, 'starting', JSON.stringify(typing.body));
  await wait(2_500);
  assert.equal(pane(n), '', 'nothing was typed at the blank pane');
  tell(n, 'box');
  await until(() => readOr(file(n, 'sent')) !== '', 'the message');
  assert.equal(readOr(file(n, 'sent')), '"the digest of the day"\n');
  assert.ok(!readOr(file(n, 'read')).startsWith('\r'), 'no Enter ahead of the text');
  const r = await said;
  assert.ok(r.status < 300, JSON.stringify(r));
  await wait(1_000);
  assert.equal(readOr(file(n, 'sent')), '"the digest of the day"\n', 'once');
  assert.ok(!/pasted text never appeared/.test(h.log()), h.log().slice(-2000));
});

test('two messages keep their order, and each is one message', async () => {
  const n = N('two');
  const a = send(n, 'first'); await wait(150); const b = send(n, 'second');
  await wait(1_000);
  assert.equal(pane(n), '');
  tell(n, 'box');
  await until(() => readOr(file(n, 'sent')).split('\n').length > 2, 'both');
  assert.equal(readOr(file(n, 'sent')), '"first"\n"second"\n');
  await Promise.all([a, b]);
});

test('what a person types at the Screen tab is not held, and does not wait behind a message that is', async () => {
  const n = N('keys');
  const said = send(n, 'behind the keys');
  // Within the startup grace the keys wait too, as ever: the hold after it is what is asked here.
  await until(() => h.log().includes(`typing: ${n}: claude is still reading its conversation`), 'the hold');
  const k = await d.post(`/v1/sessions/${n}/keys`, { text: 'y' });
  assert.ok(k.status < 300 && k.body.delivered === true, JSON.stringify(k.body));
  assert.equal(has(n, 'sent'), false);
  // It is a draft in the box once that is there: the message goes by the draft's own rules, never lost.
  tell(n, 'box');
  await until(() => readOr(file(n, 'read')).includes('y'), 'the key');
  h.tmux(['send-keys', '-t', `=${n}:`, 'Enter']);          // the person sends it
  await until(() => readOr(file(n, 'sent')).includes('behind the keys'), 'the message');
  await said;
});

test('a Claude Code that ends instead: the message is not run by the shell it leaves', async () => {
  const n = N('ends');
  const said = send(n, 'echo ran > ran.txt');
  await wait(800);
  tell(n, 'end');
  const r = await said;
  await until(async () => !(await d.api(`/v1/sessions/${n}/typing`)).body.pending, 'the queue to be empty');
  await wait(500);
  assert.equal(fs.existsSync(path.join(h.tmp, 'ran.txt')), false);
  assert.ok(r.status === 409 || (r.body && (r.body.queued || r.body.delivered === false)), JSON.stringify(r));
});

test('a session closed while its message waits: the message is an error, and nothing waits on', async () => {
  const n = N('killed');
  send(n, 'too late').catch(() => { });
  await wait(800);
  h.tmux(['kill-session', '-t', `=${n}`]);
  await until(() => new RegExp(`typing: ${n}: (delivery failed|.*(ended|closed|not running))`).test(h.log()) || /too late/.test(h.log()), 'the failure');
  assert.equal(has(n, 'sent'), false);
});

test('a conversation that never comes up: the sender is told that nothing was typed', async () => {
  // A daemon whose time for it is short; the sessions run on across its restart, so it has none to wait for.
  await d.stop();
  const n = N('never');
  ID[n] = crypto.randomUUID();
  h.transcript(ID[n], h.tmp, 1000);
  const now = Math.floor(Date.now() / 1000);
  h.killServer();
  h.seedRegistry([{ name: n, createdAt: now - 500, claudeSessionId: ID[n], cwd: h.tmp, updatedAt: now - 60, serverPid: 4747, serverStart: now - 90_000 }]);
  h.reboot();
  d = await h.boot({ HUGINN_APPD_STARTUP_GRACE_MS: String(GRACE), HUGINN_APPD_RESUME_LOOK_MS: '200', HUGINN_APPD_RESUME_CAP_MS: '2500' });
  await until(() => has(n, 'up'), 'the stand-in');
  await wait(3_000);
  const r = await send(n, 'is anybody there');
  assert.equal(r.status, 409, JSON.stringify(r));
  assert.match(r.body.error, /still reading this session's conversation .* the message was not typed/);
  assert.equal(pane(n), '');
  assert.equal((await d.post(`/v1/sessions/${n}/keys`, { text: 'q' })).body.delivered, true, 'the person still has the terminal');
  // And when the box comes after all, everything is as in any session.
  tell(n, 'box');
  await until(() => /❯/.test(pane(n)), 'the box');
  h.tmux(['send-keys', '-t', `=${n}:`, 'BSpace']);
  await wait(500);
  await send(n, 'now');
  await until(() => readOr(file(n, 'sent')).includes('now'), 'the message');
  assert.ok(!readOr(file(n, 'sent')).includes('anybody'), 'the one given back was never typed');
});
