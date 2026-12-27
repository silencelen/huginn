'use strict';
// The buddy in what a phone behind a hold is told (POST /v1/alerts/hold): the digest from when that began has it in it, as every
// other one has. One without it says that there is no buddy on this server, and a phone takes that at its word: its notices, its
// widget and its locked screen would lose the buddy for as long as a display shows Huginn.
//
// SAFETY: a daemon of this run's own, on folders and a tmux socket of its own. It has no Claude Code, no push key and no relay.

require('./no-owner-contact'); // before any daemon is spawned
require('./tmux-cleanup');

const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');

let PORT = 25280 + (process.pid % 20);
let BASE = `http://127.0.0.1:${PORT}`;
const { freePortInBlock, ownDaemon } = require('./daemon-port');   // the start moves PORT to a free port of its block
require('./retry-fetch');
const { stopDaemon } = require('./stop-daemon');

const TOKEN = 'buddy-behind-hold-token-0123456789abcdef';   // the daemon refuses a token under 32 characters
const PHONE = `phone-${process.pid}`;
const wait = (ms) => new Promise((ok) => setTimeout(ok, ms));
let tmp;
let daemon;

const api = async (p, { method = 'GET', body, as } = {}) => {
  const r = await fetch(BASE + p, {
    method, headers: { Authorization: `Bearer ${TOKEN}`, 'content-type': 'application/json', ...(as ? { 'x-huginn-client': as } : {}) },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  return { status: r.status, body: await r.json() };
};

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'buddy-behind-hold-'));
  for (const d of ['claude', 'data', 'state']) fs.mkdirSync(path.join(tmp, d));
  fs.writeFileSync(path.join(tmp, 'token'), `${TOKEN}\n`, { mode: 0o600 });
  PORT = await freePortInBlock(25280, PORT);
  BASE = `http://127.0.0.1:${PORT}`;
  const env = Object.fromEntries(Object.entries(process.env).filter(([k]) => !/^(HUGINN_|TMUX)/.test(k)));
  daemon = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
    env: {
      ...env,
      HUGINN_APPD_PORT: String(PORT),
      HUGINN_APPD_BIND: '127.0.0.1',
      HUGINN_USAGE_CCUSAGE: '0',
      HUGINN_APPD_CLAUDE_DIR: path.join(tmp, 'claude'),
      HUGINN_APPD_DATA: path.join(tmp, 'data'),
      HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
      HUGINN_APPD_STATE_DIR: path.join(tmp, 'state'),
      HUGINN_APPD_WORKDIR: tmp,
      HUGINN_APPD_TMUX_SOCKET: path.join(tmp, 'tmux.sock'),
      HUGINN_APPD_MEMPALACE_HOST: '',
      HUGINN_APPD_TELEGRAM_SCRIPT: path.join(tmp, 'no-relay'),
      HUGINN_FCM_KEY: path.join(tmp, 'no-fcm-key.json'),
      HUGINN_CLAUDE_BIN: path.join(tmp, 'no-claude-binary'),
      HUGINN_BUDDY_CLAUDE: path.join(tmp, 'no-claude-binary'),
    },
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  let said = '';
  daemon.stdout.on('data', (b) => { said += b; });
  daemon.stderr.on('data', (b) => { said += b; });
  daemon.on('error', (e) => { throw e; });
  for (let i = 0; i < 300; i++) {
    try { if ((await api('/v1/ping')).status === 200) break; } catch { /* not up */ }
    await wait(100);
  }
  await ownDaemon(daemon, () => said, PORT);   // what answered is this daemon, or the error says what it printed
});

after(async () => {
  if (daemon) await stopDaemon(daemon);
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('a phone behind a hold is told of the buddy as before it, and so is a client that is behind none', async () => {
  assert.strictEqual((await api('/v1/push/register', { method: 'POST', body: { installId: PHONE, token: `tok-${process.pid}`, model: 'test phone' } })).status, 200);
  const hatched = await api('/v1/buddy/hatch', { method: 'POST', body: { client: 'android' } });
  assert.strictEqual(hatched.status, 200);
  const { name } = hatched.body.buddy;
  const hears = async (as) => { const { buddy } = (await api('/v1/watch', { as })).body; return buddy && { name: buddy.name, sheet: typeof buddy.sheet }; };
  const it = { name, sheet: 'string' };
  assert.deepStrictEqual(await hears(PHONE), it);

  assert.strictEqual((await api('/v1/alerts/hold', { method: 'POST', body: { seconds: 60, by: 'test display' } })).status, 200);
  assert.deepStrictEqual([await hears(PHONE), await hears('desk')], [it, it]);
  // And it is that digest which it goes on being told, however often it asks.
  const { hash } = (await api('/v1/watch', { as: PHONE })).body;
  await api('/v1/buddy/pet', { method: 'POST' });
  assert.strictEqual((await api(`/v1/watch?hash=${hash}`, { as: PHONE })).body.changed, false);

  assert.strictEqual((await api('/v1/alerts/hold', { method: 'DELETE' })).status, 200);
  assert.deepStrictEqual(await hears(PHONE), it);
});
