'use strict';
// The part of a plan's week through a real daemon, attacked: the login's token is
// renewed (Claude Code does that every few hours) while nobody can say whose it is.
//
// SAFETY: no network (the plan and the identity endpoint are local stubs), a scratch
// Claude folder, a private tmux socket.
//
//   review-weekshare-routes  29920 + pid%20 -> 29920-29879

const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const http = require('node:http');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');

let PORT = 29920 + (process.pid % 20);
const { freePortInBlock, ownDaemon } = require('./daemon-port');   // the start moves PORT to a free port of its block
require('./retry-fetch');
const { budget } = require('./load-budget');
const { stopDaemon } = require('./stop-daemon');

const SOCK = `huginn-test-week2-${process.pid}`;
const NAME = `week2_${process.pid}`;
const ID = '11111111-aaaa-4bbb-8ccc-000000000001';
const OTHER = '11111111-aaaa-4bbb-8ccc-000000000002';
const ENDS = new Date(Date.now() + 3 * 86_400_000).toISOString();
const EMAIL = 'alex@example.net';
const UUID = '22222222-aaaa-4bbb-8ccc-000000000009';

let tmp, slug, token, daemon, stub, percent = 40, n = 0, named = true;
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
const tmux = (...a) => execFileSync('tmux', ['-L', SOCK, ...a], { encoding: 'utf8' });
async function api(p) {
  const res = await fetch(`http://127.0.0.1:${PORT}${p}`, { headers: { authorization: `Bearer ${token}` } });
  return { status: res.status, body: await res.json().catch(() => null) };
}
/** One answer of Claude's, a dollar of it at Opus 5.5's output price for each 50,000 tokens. */
function works(file, tokens) {
  n += 1;
  fs.mkdirSync(path.dirname(file), { recursive: true });
  fs.appendFileSync(file, `${JSON.stringify({
    type: 'assistant', uuid: `u${n}`, requestId: `r${n}`, timestamp: new Date().toISOString(), version: '2.1.400',
    message: {
      role: 'assistant', id: `m${n}`, model: 'claude-opus-5-5', content: [{ type: 'text', text: 'ok' }],
      usage: { input_tokens: 0, output_tokens: tokens, cache_read_input_tokens: 0, cache_creation_input_tokens: 0 },
    },
  })}\n`);
}
const file = (id) => path.join(slug, `${id}.jsonl`);
const week = async () => (await api(`/v1/sessions/${NAME}/overview`)).body.week;
async function until(ok, what) {
  const end = Date.now() + budget(20_000);
  for (;;) {
    await api('/v1/plan');                                   // asked each minute: a rise that was read while a pass ran is looked at then
    const w = await week();
    if (ok(w)) return w;
    if (Date.now() > end) throw new Error(`${what}: ${JSON.stringify(w)}`);
    await wait(100);
  }
}
/** Claude says [p] percent from now on, and the daemon has asked. */
async function says(p) {
  percent = p;
  await wait(120);
  assert.equal((await api('/v1/plan')).body.limits.find((l) => l.kind === 'weekly_all').percent, p);
}

async function start() {
  PORT = await freePortInBlock(29920, PORT, 20);
  daemon = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
    env: {
      ...process.env,
      HUGINN_APPD_PORT: String(PORT),
      HUGINN_APPD_BIND: '127.0.0.1',
      HUGINN_APPD_CLAUDE_DIR: path.join(tmp, 'claude'),
      HUGINN_USAGE_CCUSAGE: '0',
      HUGINN_APPD_DATA: path.join(tmp, 'data'),
      HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
      HUGINN_APPD_STATE_DIR: path.join(tmp, 'state'),
      HUGINN_APPD_WORKDIR: tmp,
      HUGINN_APPD_TMUX_SOCKET: SOCK,
      HUGINN_APPD_USAGE_URL: `http://127.0.0.1:${stub.address().port}/usage`,
      HUGINN_APPD_OAUTH_ACCOUNT_URL: `http://127.0.0.1:${stub.address().port}/account`,
      HUGINN_APPD_PLAN_TTL_MS: '50',
      HUGINN_APPD_USAGE_FIRST_MS: '50',
      HUGINN_APPD_USAGE_WEEK_SAVE_MS: '50',
    },
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  let said = '';
  daemon.stdout.on('data', (b) => { said += b; });
  daemon.stderr.on('data', (b) => { said += b; });
  await ownDaemon(daemon, () => said, PORT);
  const end = Date.now() + budget(20_000);
  while (!/usage: startup sweep read/.test(said)) {
    if (Date.now() > end) throw new Error(`no first sweep: ${said.slice(-500)}`);
    await wait(50);
  }
}

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-week2-'));
  for (const d of ['data', 'state', 'claude']) fs.mkdirSync(path.join(tmp, d));
  slug = path.join(tmp, 'claude', 'projects', '-home-alex-work');
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  fs.writeFileSync(path.join(tmp, 'claude', '.credentials.json'), JSON.stringify({
    claudeAiOauth: { accessToken: 'tok', refreshToken: 'rt', expiresAt: Date.now() + 3_600_000, subscriptionType: 'max', scopes: ['user:profile'] },
  }));
  stub = http.createServer((req, res) => {
    if (req.url === '/account' && !named) { res.writeHead(503); res.end(); return; }
    res.writeHead(200, { 'content-type': 'application/json' });
    res.end(JSON.stringify(req.url === '/account' ? { account: { email_address: EMAIL, uuid: UUID } } : {
      limits: [{ kind: 'session', percent: 3, resets_at: new Date(Date.now() + 3_600_000).toISOString() },
        { kind: 'weekly_all', percent, resets_at: ENDS }],
    }));
  });
  await new Promise((r) => stub.listen(0, '127.0.0.1', r));
  tmux('new-session', '-d', '-s', NAME, '-c', tmp, '-x', '80', '-y', '24', 'cat >/dev/null');
  works(file(ID), 1000);
  fs.writeFileSync(path.join(tmp, 'state', NAME), JSON.stringify({ state: 'idle', sessionId: ID, transcript: file(ID), cwd: tmp, ts: Math.floor(Date.now() / 1000) }));
  await start();
});

after(async () => {
  await stopDaemon(daemon);
  try { tmux('kill-server'); } catch { /* gone */ }
  if (stub) stub.close();
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('a minute in which nobody could say whose the new token is does not take the figure away for the rest of the week', async () => {
  await api('/v1/accounts');                                 // the login is saved under its name
  await says(40);
  await says(41);
  for (const p of [42, 43, 44]) {
    works(file(ID), 25_000);
    works(file(OTHER), 100_000);
    await says(p);
  }
  await until((x) => x.percent !== null, 'three stretches give a percent a price');

  named = false;
  const login = path.join(tmp, 'claude', '.credentials.json');
  const creds = JSON.parse(fs.readFileSync(login, 'utf8'));
  Object.assign(creds.claudeAiOauth, { accessToken: 'tok2', refreshToken: 'rt2' });
  fs.writeFileSync(login, JSON.stringify(creds));
  await api('/v1/accounts');                                 // what the headroom tick does each minute: the login is saved, by its token
  await says(44);
  works(file(ID), 5_000);
  await wait(200);

  named = true;
  await api('/v1/accounts');
  await says(44);
  for (const p of [45, 46, 47]) {
    works(file(ID), 25_000);
    works(file(OTHER), 100_000);
    await says(p);
  }
  const w = await until((x) => x.percent === null || x.percent > 1.1, 'an answer after three more');
  await wait(1000);
  assert.notStrictEqual((await week()).percent, null, `known again: ${JSON.stringify(w)}`);
});
