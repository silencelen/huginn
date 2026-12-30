'use strict';
// A permission that stands open is waiting in the picture of a session's day, through a
// real daemon and over its restart: the transcript does not say so.
//
// SAFETY: no network, a scratch Claude folder, a private tmux socket.
//
//   routes-needs  29880 + pid%20 -> 29880-29899

const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');

let PORT = 29880 + (process.pid % 20);
const { freePortInBlock, ownDaemon } = require('./daemon-port');   // the start moves PORT to a free port of its block
require('./retry-fetch');
const { budget } = require('./load-budget');
const { stopDaemon } = require('./stop-daemon');

const SOCK = `huginn-test-needs-${process.pid}`;
const NAME = `needs_${process.pid}`;
const ID = '11111111-aaaa-4bbb-8ccc-000000000003';
const HOUR = 3600;
const NOW = Math.floor(Date.now() / 1000);

let tmp, file, token, daemon;
const tmux = (...a) => execFileSync('tmux', ['-L', SOCK, ...a], { encoding: 'utf8' });
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
const saved = () => path.join(tmp, 'data', 'needs.json');
const says = (state) => fs.writeFileSync(path.join(tmp, 'state', NAME), JSON.stringify({ state, sessionId: ID, transcript: file, cwd: tmp, ts: Math.floor(Date.now() / 1000) }));
const writes = (...records) => fs.appendFileSync(file, records.map((r, i) => `${JSON.stringify({ uuid: `u${r.at}-${i}`, ...r, timestamp: new Date(r.at * 1000).toISOString() })}\n`).join(''));
async function picture(route) {
  const res = await fetch(`http://127.0.0.1:${PORT}/v1/sessions/${NAME}/${route}`, { headers: { authorization: `Bearer ${token}` } });
  return (await res.json()).picture;
}
async function until(ok, what) {
  const end = Date.now() + budget(20_000);
  for (;;) {
    const p = await picture('overview');
    if (ok(p)) return p;
    if (Date.now() > end) throw new Error(`${what}: ${JSON.stringify({ ...p, day: null, life: null })}`);
    await wait(50);
  }
}

async function start() {
  PORT = await freePortInBlock(29880, PORT, 20);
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
      HUGINN_APPD_NEEDS_TICK_MS: '100',
    },
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  let said = '';
  daemon.stdout.on('data', (b) => { said += b; });
  daemon.stderr.on('data', (b) => { said += b; });
  await ownDaemon(daemon, () => said, PORT);
}

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-needs-'));
  for (const d of ['data', 'state', 'claude']) fs.mkdirSync(path.join(tmp, d));
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  file = path.join(tmp, 'claude', 'projects', '-home-alex-work', `${ID}.jsonl`);
  fs.mkdirSync(path.dirname(file), { recursive: true });
  writes({ at: NOW - 9 * HOUR, type: 'user', message: { role: 'user', content: 'tidy up' } },
    { at: NOW - 9 * HOUR + 5, type: 'assistant', requestId: 'r1', message: { role: 'assistant', id: 'm1', model: 'claude-opus-5-5', content: [{ type: 'tool_use', id: 't1', name: 'Bash', input: {} }], usage: { input_tokens: 1, output_tokens: 1 } } });
  tmux('new-session', '-d', '-s', NAME, '-c', tmp, '-x', '80', '-y', '24', 'cat >/dev/null');
  says('running');
  await start();
});

after(async () => {
  await stopDaemon(daemon);
  try { tmux('kill-server'); } catch { /* gone */ }
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('a permission that stood open for eight hours is waiting, and what stands is known after a restart', async () => {
  assert.equal((await picture('overview')).open, 'work');
  says('attention');
  assert.equal((await until((p) => p.open === 'wait', 'the prompt')).restsAt, null);
  await stopDaemon(daemon);

  const kept = JSON.parse(fs.readFileSync(saved(), 'utf8'));
  assert.equal(fs.statSync(saved()).mode & 0o777, 0o600);
  kept.sessions[ID].open.from = NOW - 8 * HOUR;             // as if it had stood since then
  fs.writeFileSync(saved(), JSON.stringify(kept));
  await start();
  assert.equal((await picture('overview')).open, 'wait');

  says('running');
  writes({ at: Math.floor(Date.now() / 1000), type: 'user', message: { role: 'user', content: [{ type: 'tool_result', tool_use_id: 't1', content: 'ok' }] } });
  const p = await until((x) => x.open === 'work' && x.until > NOW - HOUR, 'the answer');
  const hours = (steps) => steps.reduce((a, b) => a + b, 0) / 400;
  assert.ok(Math.abs(hours(p.day.wait) - 8) < 0.3 && Math.abs(hours(p.day.work) - 1) < 0.3, `${hours(p.day.work)} h of work, ${hours(p.day.wait)} h of waiting`);
  assert.deepStrictEqual((await picture('graph')).day, p.day, 'the map says the same');
});
