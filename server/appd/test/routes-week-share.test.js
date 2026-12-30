'use strict';
// What a session used of the plan's week, through a real daemon: from the plan's
// readings and the transcripts to `week` beside the session's figures.
//
// SAFETY: no network (the plan and the identity endpoint are local stubs), a scratch
// Claude folder, a private tmux socket.
//
//   routes-week-share  29860 + pid%20 -> 29860-29879

const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const http = require('node:http');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');

let PORT = 29860 + (process.pid % 20);
const { freePortInBlock, ownDaemon } = require('./daemon-port');   // the start moves PORT to a free port of its block
require('./retry-fetch');
const { budget } = require('./load-budget');
const { stopDaemon } = require('./stop-daemon');

const SOCK = `huginn-test-week-${process.pid}`;
const NAME = `week_${process.pid}`;
const ID = '11111111-aaaa-4bbb-8ccc-000000000001';
const OTHER = '11111111-aaaa-4bbb-8ccc-000000000002';
const ENDS = new Date(Date.now() + 3 * 86_400_000).toISOString();
const EMAIL = 'alex@example.net';
const UUID = '22222222-aaaa-4bbb-8ccc-000000000009';

let tmp, slug, token, daemon, stub, percent = 40, n = 0;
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
const helper = (id) => path.join(slug, id, 'subagents', 'agent-a1.jsonl');
const week = async () => (await api(`/v1/sessions/${NAME}/overview`)).body.week;
async function until(ok, what) {
  const end = Date.now() + budget(20_000);
  for (;;) {
    await api('/v1/plan');                                   // asked each minute: a rise that was read while the ledger was, is looked at then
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
  PORT = await freePortInBlock(29860, PORT, 20);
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
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-week-'));
  for (const d of ['data', 'state', 'claude']) fs.mkdirSync(path.join(tmp, d));
  slug = path.join(tmp, 'claude', 'projects', '-home-alex-work');
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  fs.writeFileSync(path.join(tmp, 'claude', '.credentials.json'), JSON.stringify({
    claudeAiOauth: { accessToken: 'tok', refreshToken: 'rt', expiresAt: Date.now() + 3_600_000, subscriptionType: 'max', scopes: ['user:profile'] },
  }));
  stub = http.createServer((req, res) => {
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

test('not known on the first day, then about so much of the week, with its helpers, and since when', async () => {
  await says(40);
  assert.deepStrictEqual(await week(), { percent: null, accounts: 0, since: null });
  await says(41);
  const since = (await until((w) => w.since === null || w.since > 0, 'any answer')).since;
  assert.ok(since === null || since * 1000 > Date.now() - 60_000);
  for (const p of [42, 43, 44]) {
    works(file(ID), 25_000);
    works(helper(ID), 25_000);
    works(file(OTHER), 100_000);
    await says(p);
  }
  const w = await until((x) => x.percent !== null, 'three stretches give a percent a price');
  assert.ok(Math.abs(w.percent - 1) < 0.02, `a third of three percent, its helper's with it: ${w.percent}`);
  assert.equal(w.accounts, 1);
  assert.ok(w.since > Date.now() / 1000 - 600, 'counted since the update');
});

test('it stands beside the map in every shape of its answer, and names no account', async () => {
  const now = await week();
  const whole = await api(`/v1/sessions/${NAME}/graph`);
  assert.deepStrictEqual(whole.body.week, now);
  const { size, agentBytes } = whole.body.cursor;
  const same = await api(`/v1/sessions/${NAME}/graph?size=${size}&agentBytes=${agentBytes}`);
  assert.equal(same.body.unchanged, true);
  assert.deepStrictEqual(same.body.week, now);
  works(file(ID), 10);
  const delta = await api(`/v1/sessions/${NAME}/graph?size=${size}&agentBytes=${agentBytes}&since=${whole.body.rev}`);
  assert.deepStrictEqual(delta.body.week, now);
  const over = await api(`/v1/sessions/${NAME}/overview`);
  for (const { body } of [whole, same, delta, over]) {
    const text = JSON.stringify(body);
    for (const secret of [EMAIL, UUID, 'tok']) assert.ok(!text.includes(`"${secret}"`), secret);
  }
});

test('a restart keeps it, and a damaged file begins anew', async () => {
  const w = await week();
  const kept = path.join(tmp, 'data', 'usage', 'week-share.json');
  await until(() => { try { return JSON.parse(fs.readFileSync(kept, 'utf8')).accounts.some(([, a]) => a.parts.length); } catch { return false; } }, 'saved');
  assert.ok(!fs.readFileSync(kept, 'utf8').includes(EMAIL));
  assert.equal(fs.statSync(kept).mode & 0o777, 0o600);
  await stopDaemon(daemon);
  works(file(ID), 50_000);                                   // written while the daemon was away
  works(file(OTHER), 100_000);
  await start();
  assert.deepStrictEqual(await week(), w);
  await says(45);
  await until((x) => Math.abs(x.percent - w.percent - 1 / 3) < 0.02, 'what was done meanwhile counts too');
  await stopDaemon(daemon);
  fs.writeFileSync(kept, '{"v":1,"accounts":[["x"');
  await start();
  await says(46);
  assert.deepStrictEqual(await week(), { percent: null, accounts: 0, since: null });
});
