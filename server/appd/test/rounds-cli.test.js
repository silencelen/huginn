'use strict';
// `huginn-rounds run|pause|resume|list --names` against a real daemon of its own, whose
// Claude Code is a script that says one word. The tool is a copy whose token file and port
// are this daemon's.
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, spawnSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');

let PORT = 19200 + (process.pid % 100); // 19200-19299 (port-blocks.test.js checks for overlaps)
const { freePortInBlock, ownDaemon } = require('./daemon-port');
require('./retry-fetch');
const { stopDaemon } = require('./stop-daemon');
const BIN = path.join(__dirname, '..', '..', 'bin');
let tmp, token, daemon, tool, env;

const wait = (ms) => new Promise((r) => { setTimeout(r, ms); });
async function api(p, body, method = body ? 'POST' : 'GET') {
  const r = await fetch(`http://127.0.0.1:${PORT}${p}`, { method, headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json' }, ...(body ? { body: JSON.stringify(body) } : {}) });
  return { status: r.status, body: await r.json().catch(() => null) };
}
function run(...args) {
  const r = spawnSync(tool, args, { env, encoding: 'utf8', timeout: 60000 });
  return { code: r.status, out: r.stdout, err: r.stderr };
}
before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-rc-'));
  for (const d of ['state', 'data', 'claude', 'tools', 'home', 'work']) fs.mkdirSync(path.join(tmp, d));
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  fs.mkdirSync(path.join(tmp, 'bin'));
  fs.writeFileSync(path.join(tmp, 'bin', 'claude'), '#!/bin/sh\n[ "$1" = --version ] && { echo "2.1.360 (Claude Code)"; exit 0; }\ncat >/dev/null\nsleep 4\n', { mode: 0o755 });
  PORT = await freePortInBlock(19200, PORT, 100);
  tool = path.join(tmp, 'tools', 'huginn-rounds');
  const src = fs.readFileSync(path.join(BIN, 'huginn-rounds'), 'utf8');
  // ⚠ The host's own token and daemon are not a test's.
  const mine = src.replaceAll('/etc/huginn-appd/token', path.join(tmp, 'token')).replaceAll('127.0.0.1:8787', `127.0.0.1:${PORT}`);
  assert.ok(!mine.includes('8787/') && !mine.includes('TOKEN_FILE=/etc'));
  fs.writeFileSync(tool, mine, { mode: 0o755 });
  fs.symlinkSync(path.join(BIN, '..', 'lib'), path.join(tmp, 'lib'));
  env = { PATH: process.env.PATH, HOME: path.join(tmp, 'home'), LANG: 'C.UTF-8', HUGINN_APPD_DATA: path.join(tmp, 'data') };
  daemon = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
    env: {
      ...process.env, HUGINN_APPD_PORT: String(PORT), HUGINN_APPD_BIND: '127.0.0.1', HUGINN_USAGE_CCUSAGE: '0',
      HUGINN_APPD_CLAUDE_DIR: path.join(tmp, 'claude'), HUGINN_APPD_DATA: path.join(tmp, 'data'), HUGINN_APPD_WORKDIR: path.join(tmp, 'work'),
      HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'), HUGINN_APPD_TMUX_SOCKET: `huginn-test-rc-${process.pid}`,
      HUGINN_APPD_STATE_DIR: path.join(tmp, 'state'), PATH: `${path.join(tmp, 'bin')}:${process.env.PATH}`,
    },
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  let said = '';
  daemon.stdout.on('data', (b) => { said += b; });
  daemon.stderr.on('data', (b) => { said += b; });
  for (let i = 0; i < 300; i++) {
    try { if ((await api('/v1/ping')).status === 200) break; } catch { /* not yet */ }
    await wait(100);
  }
  await ownDaemon(daemon, () => said, PORT);
});
after(async () => {
  await stopDaemon(daemon);
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});
const make = async (title) => {
  const r = await api('/v1/rounds', { title, prompt: 'look', schedule: { kind: 'daily', at: '06:00' } });
  assert.ok(r.status < 300, JSON.stringify(r.body));
  return r.body.id;
};
const round = async (id) => (await api(`/v1/rounds/${id}`)).body;

test('names: the title with dashes; an id where that says nothing or is not the only one', async () => {
  assert.deepEqual(run('list', '--names'), { code: 0, out: '\n', err: '' });
  await make('Nightly  "scan" $(touch pwned)');
  const a = await make('Same'), b = await make('same!'), c = await make('\u65e5\u672c\u8a9e');
  const names = run('list', '--names').out.trim().split('\n').sort();
  assert.deepEqual(names, ['nightly-scan-touch-pwned', a, b, c].sort());
});

test('pause and resume: by title or by name, said once more it says so, and nothing that only begins alike', async () => {
  const id = await make('Backup check');
  await make('Backup check of the second host');
  let r = run('pause', 'Backup CHECK');
  assert.equal(r.code, 0, r.err);
  assert.equal(r.out, 'paused: Backup check\n');
  assert.equal((await round(id)).enabled, false);
  assert.equal(run('pause', 'backup-check').out, 'Backup check is paused already\n');
  r = run('resume', 'backup-check');
  assert.match(r.out, /^resumed: Backup check, next run in \d+[mh]\n$/);
  assert.equal((await round(id)).enabled, true);
  assert.equal(run('resume', id).out, 'Backup check is not paused\n');
  r = run('pause', 'backup');
  assert.equal(r.code, 1);
  assert.match(r.err, /no round is called "backup"\n {8}huginn rounds pause /);
  await make('Twin?');
  await make('Twin!');
  r = run('pause', 'twin');
  assert.equal(r.code, 1);
  assert.match(r.err, /2 rounds are called "twin"\. Say which by its id:\n {8}[0-9a-f-]{36}\n {8}[0-9a-f-]{36}\n$/);
  assert.equal(run('pause', 'twin!').out, 'paused: Twin!\n');   // its whole title is only one's
});

test('run: says what it starts and that it uses the plan; a second one is refused in the words of the daemon', async () => {
  const id = await make('Slow \u202Eone');
  const r = run('run', 'slow-one');
  assert.equal(r.code, 0, r.err);
  assert.match(r.out, /^started: Slow one\n {2}One Claude Code run on .*reads and searches, and changes nothing\)\. It uses the plan\.\n/);
  assert.equal((await round(id)).running, true);
  const twice = run('run', 'slow-one');
  assert.equal(twice.code, 1);
  assert.match(twice.err, /Slow one was not started: the last run of this round is still going/);
  assert.match(run('pause', 'slow-one').out, /paused: Slow one\n {2}It is running now, and that run goes on/);
});

test('a word too many, an unknown one, and a daemon that is down', async () => {
  assert.match(run('run', 'Nightly', 'scan').err, /'scan' is one word too many: a title with spaces needs quotes/);
  assert.equal(run('stop', 'x').code, 1);
  assert.equal(run('list', '--name').code, 1);
  await stopDaemon(daemon);
  const r = run('run', 'slow-one');
  assert.equal(r.code, 2);
  assert.match(r.err, /Huginn is not answering on the server/);
  assert.equal(r.out, '');
});
