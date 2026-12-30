'use strict';
// A session that still reads its conversation (#90), and all that can happen
// meanwhile: two messages one after the other, a restart somebody asks for with a
// message waiting, a sign-in or a list on the screen, a daemon restarted twice, a
// box that no reading knows, and a time that is over with two messages waiting.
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

const PFX = `rhw${process.pid}`;
const N = (s) => `${PFX}-${s}`;
const names = ['two', 'cut', 'alone', 'signin', 'list', 'twice', 'known', 'half', 'over'].map(N);
const ID = Object.fromEntries(names.map((n) => [n, crypto.randomUUID()]));
const RULE = '─'.repeat(60);
let h, d, slow;

const file = (n, what) => path.join(slow, `${ID[n]}.${what}`);
const readOr = (n, what) => { try { return fs.readFileSync(file(n, what), 'utf8'); } catch { return ''; } };
const tell = (n, what, text = '') => fs.writeFileSync(file(n, what), text);
const send = (n, text) => d.post(`/v1/sessions/${n}/keys`, { text, keys: ['Enter'] });
const pane = (n) => h.tmux(['capture-pane', '-p', '-t', `=${n}:`]).trim();
const until = (fn, what, ms = 20_000) => h.until(fn, budget(ms), what);
const runs = (n) => readOr(n, 'up').split('\n').filter(Boolean).length;
const waits = (r, position = 1) => assert.deepEqual([r.status, r.body.delivered, r.body.blockedBy, r.body.position], [200, false, 'starting', position], JSON.stringify(r));

/** A conversation whose last turn has its end, or was cut in the middle of a command. */
function conversation(id, cut) {
  const f = h.transcript(id, h.tmp, 10);
  const at = (s) => new Date(Date.now() - s * 1000).toISOString();
  const say = (content, stop) => ({ type: 'assistant', message: { role: 'assistant', content: [content], stop_reason: stop }, sessionId: id, cwd: h.tmp, timestamp: at(99) });
  fs.writeFileSync(f, [
    { type: 'user', message: { role: 'user', content: 'do it' }, sessionId: id, cwd: h.tmp, timestamp: at(100) },
    ...(cut ? [say({ type: 'tool_use', id: 't', name: 'Bash', input: { command: 'make' } }, 'tool_use')]
      : [say({ type: 'text', text: 'done' }, 'end_turn'), { type: 'system', subtype: 'turn_duration', durationMs: 1000, sessionId: id, cwd: h.tmp, timestamp: at(99) }]),
  ].map((l) => JSON.stringify(l)).join('\n') + '\n');
}

const env = {
  HUGINN_APPD_RESTORE_GAP_MS: '50', HUGINN_APPD_STARTUP_GRACE_MS: '600', HUGINN_APPD_RESUME_LOOK_MS: '200', HUGINN_APPD_RESTART_RETRY_MS: '500',
  HUGINN_APPD_RESUME_CAP_MS: '3600000',   // only the last test is about the time
};
before(async () => {
  h = harness('rhways', `huginn-rhways-${process.pid}`);
  slow = path.join(h.tmp, 'slow');
  fs.mkdirSync(slow);
  fs.writeFileSync(path.join(h.tmp, 'bin', 'claude'), ['#!/bin/bash',
    'case "$1" in --version|-v) echo "2.0.0 (Claude Code)"; exit 0 ;; auth|-p|--print|mcp|config|doctor|update) exit 1 ;; esac',
    `export HG_SLOW_DIR='${slow}'`,
    `exec -a claude '${process.execPath}' '${path.join(__dirname, 'fixtures', 'slow-resume.js')}' "$@"`, ''].join('\n'), { mode: 0o755 });
  const now = Math.floor(Date.now() / 1000);
  h.seedRegistry(names.map((name, i) => ({
    name, createdAt: now - 500 + i, claudeSessionId: ID[name], cwd: h.tmp, updatedAt: now - 60, serverPid: 4747, serverStart: now - 90_000,
  })));
  for (const n of names) conversation(ID[n], n === N('cut'));
  h.rememberUnit('huginn-tmux.service');
  h.meminfo(12);
  h.reboot();
  d = await h.boot(env);
  await until(() => names.every((n) => runs(n) === 1), 'every stand-in to run');
  await wait(1_000);   // the startup grace is over for every one of them
});
after(async () => { if (h) await h.cleanup(); });

test('two messages: each is answered at once with what it waits for, and they go in one after the other, once', async () => {
  const n = N('two');
  waits(await send(n, 'first'));
  waits(await send(n, 'second'), 2);
  assert.equal(runs(n), 1);
  assert.equal(pane(n), '', 'nothing was typed at the blank pane');
  tell(n, 'box');
  await until(() => readOr(n, 'sent').split('\n').length > 2, 'both');
  await wait(1_000);
  assert.equal(readOr(n, 'sent'), '"first"\n"second"\n');
});

test('a restart goes ahead of a message that waits, also after a turn that was cut, and the message goes in afterwards', async () => {
  const n = N('cut');
  h.stateFile(n, ID[n], h.tmp);
  waits(await send(n, 'after all of it'));
  const r = await d.post(`/v1/sessions/${n}/restart`, { force: true });
  assert.equal(r.status, 202, JSON.stringify(r));
  await until(() => runs(n) > 1, 'the second run');
  await wait(1_500);
  assert.equal((await d.api(`/v1/sessions/${n}/typing`)).body.queued, 1, 'the message waits still');
  assert.equal(readOr(n, 'read'), '');
  tell(n, 'box');
  await until(() => readOr(n, 'sent') !== '', 'the message', 40_000);
  await wait(1_000);
  assert.equal(readOr(n, 'sent'), '"after all of it"\n');
});

test('Escape, a key of the Screen tab and the end of the session do not wait', async () => {
  const n = N('alone');
  waits(await send(n, 'never'));
  assert.equal((await d.post(`/v1/sessions/${n}/keys`, { keys: ['Escape'] })).body.delivered, true);
  assert.equal((await d.post(`/v1/sessions/${n}/keys`, { text: 'q' })).body.delivered, true);
  const r = await d.api(`/v1/sessions/${n}`, { method: 'DELETE' });
  assert.ok(r.status < 300, JSON.stringify(r));
  await until(() => !h.hasSession(n), 'the end');
  await until(() => new RegExp(`typing: ${n}: delivery failed`).test(h.log()), 'the word about the message');
});

for (const [what, tag, text] of [
  ['a sign-in', 'signin', ' Browser didn\'t open? Use the url below to sign in\n\n https://example.net/login\n\n Paste code here if prompted >'],
  ['a list', 'list', `${RULE}\n Do you trust the files in this folder?\n\n ❯ 1. Yes, I trust this folder\n   2. No, exit\n\n Enter to confirm · Esc to cancel`],
]) {
  test(`${what} at the start takes no message, and the message goes in at the box`, async () => {
    const n = N(tag);
    tell(n, 'ask', text);
    await until(() => pane(n) !== '', 'the question');
    const r = await send(n, 'not an answer');
    assert.equal(r.body.delivered, false, JSON.stringify(r));
    assert.match(r.body.blockedBy, /^(modal|trust)$/);
    await wait(1_500);
    assert.equal(readOr(n, 'answered'), '', 'nobody has answered');
    h.tmux(['send-keys', '-t', `=${n}:`, 'abc', 'Enter']);
    await until(() => readOr(n, 'answered') !== '', 'the answer');
    assert.equal(readOr(n, 'answered'), 'abc\r', 'the person\'s own keys and nothing else');
    await wait(1_500);
    assert.equal(pane(n), '', 'it reads on');
    assert.equal((await d.api(`/v1/sessions/${n}/typing`)).body.queued, 1);
    tell(n, 'box');
    await until(() => readOr(n, 'sent') !== '', 'the message', 30_000);
    assert.equal(readOr(n, 'sent'), '"not an answer"\n');
  });
}

test('a box that no reading knows ends the hold by itself: nobody has to look', async () => {
  const n = N('known');
  waits(await send(n, 'to a later version'));
  tell(n, 'box', '>');
  await until(() => readOr(n, 'sent') !== '', 'the message', 40_000);
  assert.equal(readOr(n, 'sent'), '"to a later version"\n');
  assert.match(h.log(), new RegExp(`typing: ${n}: no prompt box that is known \\d+s after the relaunch, but its pane is drawn`));
});

test('half a line typed on the Screen tab meanwhile is not sent together with the message', async () => {
  const n = N('half');
  waits(await send(n, 'the message'));
  await d.post(`/v1/sessions/${n}/keys`, { text: 'half a line' });
  tell(n, 'box');
  await until(() => /half a line/.test(pane(n)), 'the person\'s text in the box');
  await wait(3_000);
  assert.equal(readOr(n, 'sent'), '', 'it waits for the person');
  const t = await d.api(`/v1/sessions/${n}/typing`);
  assert.deepEqual([t.body.queued, t.body.blockedBy], [1, 'draft'], JSON.stringify(t.body));
  await d.post(`/v1/sessions/${n}/keys`, { keys: ['Enter'] });
  await until(() => readOr(n, 'sent').split('\n').length > 2, 'both');
  assert.equal(readOr(n, 'sent'), '"half a line"\n"the message"\n');
});

test('the daemon restarted twice meanwhile: a message waits as before', async () => {
  const n = N('twice');
  for (let i = 0; i < 2; i++) { await d.stop(); d = await h.boot(env); }
  waits(await send(n, 'after two restarts'));
  await wait(1_500);
  assert.equal(pane(n), '');
  tell(n, 'box');
  await until(() => readOr(n, 'sent') !== '', 'the message');
  await wait(800);
  assert.equal(readOr(n, 'sent'), '"after two restarts"\n');
});

test('the time is over with two messages waiting: both are given back, and only one sent after that goes the old way', async () => {
  const n = N('over');
  await d.stop();
  // This daemon's time for it ends a few seconds after its start.
  const age = Date.now() - h.registry()[n].restoredAt * 1000;
  d = await h.boot({ ...env, HUGINN_APPD_RESUME_CAP_MS: String(age + 8_000) });
  await send(n, 'one'); await send(n, 'two');
  await until(() => (h.log().match(new RegExp(`typing: ${n}: no prompt box .* the message was not typed`, 'g')) || []).length === 2, 'both given back');
  assert.match((await d.api(`/v1/sessions/${n}/typing`)).body.lastError, /was not typed/);
  assert.equal(pane(n), '');
  tell(n, 'box');
  await until(() => /❯/.test(pane(n)), 'the box');
  await send(n, 'three');
  await until(() => readOr(n, 'sent') !== '', 'the message');
  await wait(800);
  assert.equal(readOr(n, 'sent'), '"three"\n');
});
