'use strict';
// What the hold for a session that still reads its conversation (#90) does where
// no `❯` box comes, or not the first one that is seen: a prompt no reading knows,
// a session that never comes up and is to be restarted, a question at the start,
// a tmux that is silent for a moment, and a daemon that is restarted meanwhile.
//
// The daemon, tmux and the terminal are real; `claude` is a stand-in.
// SAFETY: test/lost-restore-harness.js.

require('./no-owner-contact'); // before any daemon is spawned
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const { harness, wait } = require('./lost-restore-harness');
const { REAL_TMUX } = require('./tmux-shim');
const { budget } = require('./load-budget');

const PFX = `rvh${process.pid}`;
const N = (s) => `${PFX}-${s}`;
const names = ['caret', 'stuck', 'ask', 'silent', 'again'].map(N);
const ID = Object.fromEntries(names.map((n) => [n, crypto.randomUUID()]));
let h, d, slow, startedAt;

const file = (n, what) => path.join(slow, `${ID[n]}.${what}`);
const has = (n, what) => fs.existsSync(file(n, what));
const readOr = (f) => { try { return fs.readFileSync(f, 'utf8'); } catch { return ''; } };
const tell = (n, what, text = '') => fs.writeFileSync(file(n, what), text);
const send = (n, text) => d.post(`/v1/sessions/${n}/keys`, { text, keys: ['Enter'] });
const pane = (n) => h.tmux(['capture-pane', '-p', '-t', `=${n}:`]).trim();
const until = (fn, what, ms = 20_000) => h.until(fn, budget(ms), what);
/** Until a cursor at the start of a blank pane says nothing any more (typing.asEnterLeftItMs: 30 s). */
const pastCursor = async () => { while (Date.now() - startedAt < 33_000) await wait(200); };

// Draws nothing and reads nothing until told: `.ask` a question, `.box` the prompt box with the caret that is in the file.
const STANDIN = `
const fs = require('fs'), path = require('path');
const id = process.argv[process.argv.indexOf('--resume') + 1] || 'none';
const at = (w) => path.join(process.env.HG_SLOW_DIR, id + '.' + w);
const RULE = '─'.repeat(78);
let box = '', caret = '❯', pasting = false, mode = 'blank';
const out = (s) => process.stdout.write(s);
const draw = () => out('\\x1b[2J\\x1b[H\\x1b[?2004h' + RULE + '\\n' + caret + ' ' + box + '\\n' + RULE + '\\n  [fake] Opus 5.6\\n  ? for shortcuts\\x1b[2;' + (3 + box.length) + 'H');
const read = (d) => {
  if (mode === 'ask') { if (d.includes('\\r')) { mode = 'blank'; process.stdin.pause(); process.stdin.removeAllListeners('data'); out('\\x1b[2J\\x1b[H'); fs.writeFileSync(at('answered'), ''); } return; }
  fs.appendFileSync(at('read'), d);
  for (const c of d.split(/(\\x1b\\[20[01]~)/).flatMap((p) => (p.startsWith('\\x1b[20') ? [p] : [...p]))) {
    if (c.startsWith('\\x1b[20')) pasting = c === '\\x1b[200~';
    else if (c === '\\r' && !pasting) { if (box) fs.appendFileSync(at('sent'), JSON.stringify(box) + '\\n'); box = ''; } else box += c;
  }
  draw();
};
process.stdin.setRawMode(true); process.stdin.setEncoding('utf8');
out('\\x1b[?25l');
fs.appendFileSync(at('up'), process.pid + '\\n');
setInterval(() => {
  if (mode === 'blank' && fs.existsSync(at('ask')) && !fs.existsSync(at('answered'))) {
    mode = 'ask'; process.stdin.on('data', read); process.stdin.resume();
    out('\\x1b[2J\\x1b[H' + RULE + '\\n New MCP server found in this project: notes\\n\\n ❯ 1. Use this MCP server\\n   2. Continue without using this MCP server\\n\\n Enter to confirm · Esc to cancel\\n');
  }
  if (mode === 'blank' && fs.existsSync(at('box'))) { mode = 'box'; caret = fs.readFileSync(at('box'), 'utf8') || caret; draw(); process.stdin.on('data', read); process.stdin.resume(); }
}, 20);
`;

/** A finished turn: a session that is idle. */
function conversation(id) {
  const f = h.transcript(id, h.tmp, 10);
  const t = (s) => new Date(Date.now() - s * 1000).toISOString();
  fs.writeFileSync(f, [
    { type: 'user', message: { role: 'user', content: 'do it' }, sessionId: id, cwd: h.tmp, timestamp: t(100) },
    { type: 'assistant', message: { role: 'assistant', content: [{ type: 'text', text: 'done' }], stop_reason: 'end_turn' }, sessionId: id, cwd: h.tmp, timestamp: t(99) },
    { type: 'system', subtype: 'turn_duration', durationMs: 1000, sessionId: id, cwd: h.tmp, timestamp: t(99) },
  ].map((l) => JSON.stringify(l)).join('\n') + '\n');
}

const env = { HUGINN_APPD_RESTORE_GAP_MS: '50', HUGINN_APPD_STARTUP_GRACE_MS: '600', HUGINN_APPD_RESUME_LOOK_MS: '200' };

before(async () => {
  h = harness('rvhold', `huginn-rvhold-${process.pid}`);
  slow = path.join(h.tmp, 'slow');
  fs.mkdirSync(slow);
  const js = path.join(h.tmp, 'standin.js');
  fs.writeFileSync(js, STANDIN);
  fs.writeFileSync(path.join(h.tmp, 'bin', 'claude'), ['#!/bin/bash',
    'case "$1" in --version|-v) echo "2.0.0 (Claude Code)"; exit 0 ;; auth|-p|--print|mcp|config|doctor|update) exit 1 ;; esac',
    `export HG_SLOW_DIR='${slow}'`, `exec -a claude '${process.execPath}' '${js}' "$@"`, ''].join('\n'), { mode: 0o755 });
  // A tmux that does not answer what the pane's process is, while `silent` is there.
  fs.writeFileSync(path.join(h.tmp, 'bin', 'tmux'), ['#!/bin/sh',
    `if [ -f '${path.join(h.tmp, 'silent')}' ]; then case "$*" in *display-message*pane_pid*) exit 1 ;; esac; fi`,
    `exec '${REAL_TMUX}' "$@"`, ''].join('\n'), { mode: 0o755 });
  const now = Math.floor(Date.now() / 1000);
  h.seedRegistry(names.map((name, i) => ({
    name, createdAt: now - 500 + i, claudeSessionId: ID[name], cwd: h.tmp, updatedAt: now - 60, serverPid: 4747, serverStart: now - 90_000,
  })));
  for (const n of names) conversation(ID[n]);
  h.rememberUnit('huginn-tmux.service');
  h.meminfo(12);
  h.reboot();
  d = await h.boot({ ...env, HUGINN_APPD_RESUME_CAP_MS: '3000' });
  await until(() => names.every((n) => has(n, 'up')), 'every stand-in to run');
  startedAt = Date.now();
  await wait(3_500);   // the grace and the time for the box are over for every one
});
after(async () => { if (h) await h.cleanup(); });

test('a prompt that no reading knows: whoever looked, as told, and sends again gets the message in', async () => {
  const n = N('caret');
  tell(n, 'box', '>');
  await until(() => />/.test(pane(n)), 'the prompt');
  const first = await send(n, 'first try');
  const again = first.status === 409 ? await send(n, 'after a look') : first;
  assert.ok(again.status < 300, `refused for good: ${JSON.stringify(first.body)} / ${JSON.stringify(again.body)}`);
  await until(() => readOr(file(n, 'sent')) !== '', 'the message', 5_000);
});

test('a session that never comes up can be restarted', async () => {
  const n = N('stuck');
  h.stateFile(n, ID[n], h.tmp);
  const r = await d.post(`/v1/sessions/${n}/restart`, { force: true });
  assert.equal(r.status, 202, JSON.stringify(r));
  await until(() => readOr(file(n, 'up')).split('\n').filter(Boolean).length > 1 || new RegExp(`restart: ${n}: not restarted`).test(h.log()), 'an end of the restart');
  assert.ok(readOr(file(n, 'up')).split('\n').filter(Boolean).length > 1, `never restarted: ${h.log().split('\n').filter((l) => l.includes(n)).slice(-3).join('\n')}`);
});

test('a question at the start is not the prompt: a message after its answer waits for the box', async () => {
  const n = N('ask');
  // Until its first box nothing is typed at the pane, whether the message is held or refused.
  tell(n, 'ask');
  await until(() => /New MCP server/.test(pane(n)), 'the question');
  await wait(1_000);
  h.tmux(['send-keys', '-t', `=${n}:`, 'Enter']);
  await until(() => has(n, 'answered'), 'the answer');
  await pastCursor();
  const r = await send(n, 'after the question');
  await wait(1_000);
  tell(n, 'box');
  await until(() => /❯/.test(pane(n)), 'the box');
  await wait(1_500);
  const typed = readOr(file(n, 'read'));
  assert.ok(r.status === 409 || r.body.delivered === false || readOr(file(n, 'sent')).includes('after the question'),
    `said to be delivered, and not sent: ${JSON.stringify({ r, typed, sent: readOr(file(n, 'sent')), pane: pane(n) })}`);
  assert.ok(!/pasted text never appeared/.test(h.log()), h.log().split('\n').filter((l) => l.includes(n)).slice(-4).join('\n'));
});

test('a tmux that is silent for a moment does not end the hold', async () => {
  const n = N('silent');
  await pastCursor();
  fs.writeFileSync(path.join(h.tmp, 'silent'), '');
  await wait(1_500);
  fs.rmSync(path.join(h.tmp, 'silent'));
  const from = h.log().length;
  const r = await send(n, 'after the silence');
  await wait(500);
  assert.ok(r.status === 409 || r.body.blockedBy === 'starting', `typed at the blank pane: ${JSON.stringify(r)}\n${h.log().slice(from)}`);
});

test('a daemon restarted while the session still reads its conversation holds the message, too', async () => {
  const n = N('again');
  await pastCursor();
  await d.stop();
  d = await h.boot(env);
  await wait(1_500);
  const from = h.log().length;
  const r = await send(n, 'after the restart');
  await wait(500);
  assert.ok(r.status === 409 || r.body.blockedBy === 'starting', `typed at the blank pane: ${JSON.stringify(r)}\n${h.log().slice(from)}`);
});
