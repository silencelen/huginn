'use strict';
// GET /v1/sessions/:name/transcript/index — the person's own messages over the
// whole transcript, for the scroll ruler — and the `at` the transcript pages now
// stamp on those messages, which is how a client finds the bubble an index entry
// names once the page holding it has loaded.
//
// SAFETY: a scratch daemon on a free port, a private tmux socket, scratch
// HUGINN_APPD_* dirs, ccusage off. Never the real ~/.claude.
require('./no-owner-contact');
require('./tmux-cleanup'); // its scratch tmux server and socket go with the process

const { test, before, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');
const { spawn, execFileSync } = require('node:child_process');
require('./retry-fetch');
const { stopDaemon } = require('./stop-daemon');

let PORT = 11360 + (process.pid % 50);
let BASE = `http://127.0.0.1:${PORT}`;
const { freePortInBlock, ownDaemon } = require('./daemon-port');   // the start moves PORT to a free port of its block
const SESS = `tidx_${process.pid}`;
const CLAUDE_ID = `tidx-${process.pid}-0000`;
const TMUX_SOCK = `huginn-test-${process.pid}`;

let tmp, token, daemon, transcript;
let clock = Date.parse('2026-11-20T10:00:00Z');
const stamp = () => new Date(clock += 1000).toISOString();
const human = (text) => `${JSON.stringify({ parentUuid: 'p', isSidechain: false, type: 'user', timestamp: stamp(), origin: { kind: 'human' }, message: { role: 'user', content: text } })}\n`;
const reply = (text) => `${JSON.stringify({ parentUuid: 'p', isSidechain: false, type: 'assistant', timestamp: stamp(), message: { role: 'assistant', content: [{ type: 'text', text }] } })}\n`;
const toolResult = (id) => `${JSON.stringify({ parentUuid: 'p', isSidechain: false, type: 'user', timestamp: stamp(), message: { role: 'user', content: [{ tool_use_id: id, type: 'tool_result', content: 'out' }] } })}\n`;

async function api(pathname) {
  const res = await fetch(BASE + pathname, { headers: { authorization: `Bearer ${token}` } });
  let body = null;
  try { body = await res.json(); } catch { /* no body */ }
  return { status: res.status, body };
}
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
const sh = (args) => execFileSync('tmux', ['-L', TMUX_SOCK, ...args], { encoding: 'utf8' }).trim();

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-tidx-'));
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  for (const d of ['data', 'state', 'claude']) fs.mkdirSync(path.join(tmp, d));
  fs.mkdirSync(path.join(tmp, 'projects', 'p'), { recursive: true });
  transcript = path.join(tmp, 'projects', 'p', `${CLAUDE_ID}.jsonl`);
  let body = '';
  for (let i = 0; i < 30; i++) body += human(`question ${i}`) + reply(`answer ${i}`) + toolResult(`t${i}`);
  fs.writeFileSync(transcript, body);
  sh(['new-session', '-d', '-s', SESS, '-c', tmp, '-x', '80', '-y', '24', 'cat >/dev/null']);
  fs.writeFileSync(path.join(tmp, 'state', SESS), JSON.stringify({
    state: 'idle', sessionId: CLAUDE_ID, transcript, cwd: tmp, ts: Math.floor(Date.now() / 1000),
  }));
  PORT = await freePortInBlock(11360, PORT, 50);   // another run of this file may hold the block's pick
  BASE = `http://127.0.0.1:${PORT}`;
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
      HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
    },
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  let saidByDaemon = '';   // what this daemon prints, for ownDaemon
  daemon.stdout.on('data', (b) => { saidByDaemon += b; });
  daemon.stderr.on('data', (b) => { saidByDaemon += b; });
  daemon.on('error', (e) => { throw e; });
  for (let i = 0; i < 300; i++) {
    try { if ((await api('/v1/ping')).status === 200) break; } catch { /* not up */ }
    await wait(100);
  }
  await ownDaemon(daemon, () => saidByDaemon, PORT);   // what answered is this daemon, or the error says what it printed
  if ((await api('/v1/scratchpads')).status === 401) throw new Error(`port ${PORT} is held by another huginn-appd`);
});

after(async () => {
  await stopDaemon(daemon);
  try { sh(['kill-session', '-t', `=${SESS}`]); } catch { /* gone */ }
  try { sh(['kill-server']); } catch { /* no server */ }
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('the index lists every message of the person with the byte its page bubble carries', async () => {
  const { status, body } = await api(`/v1/sessions/${SESS}/transcript/index`);
  assert.strictEqual(status, 200, JSON.stringify(body));
  assert.strictEqual(body.messages.length, 30);
  assert.strictEqual(body.size, fs.statSync(transcript).size);
  assert.strictEqual(body.dropped, 0);
  assert.strictEqual(body.claudeSessionId, CLAUDE_ID);
  assert.deepStrictEqual(Object.keys(body.messages[0]).sort(), ['at', 'text', 'ts']);
  // The tail page stamps `at` on the person's bubbles, matching the index.
  const page = (await api(`/v1/sessions/${SESS}/transcript?limit=20`)).body;
  const mine = page.events.filter((e) => e.kind === 'user');
  assert.ok(mine.length > 0);
  for (const e of mine) {
    const hit = body.messages.find((m) => m.at === e.at);
    assert.ok(hit, `page bubble at ${e.at} is in the index`);
    assert.strictEqual(hit.text, e.text);
  }
  for (const e of page.events.filter((x) => x.kind !== 'user')) assert.strictEqual(e.at, undefined, 'only the person\'s bubbles carry at');
});

test('the index follows the transcript as it grows', async () => {
  fs.appendFileSync(transcript, reply('more') + human('a late question'));
  const { body } = await api(`/v1/sessions/${SESS}/transcript/index`);
  assert.strictEqual(body.messages.length, 31);
  assert.strictEqual(body.messages[30].text, 'a late question');
  assert.strictEqual(body.size, fs.statSync(transcript).size);
});

test('an unknown session is a 404, not an empty index', async () => {
  const { status } = await api('/v1/sessions/no_such_session_here/transcript/index');
  assert.strictEqual(status, 404);
});
