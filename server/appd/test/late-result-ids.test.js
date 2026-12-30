'use strict';
// A tool's result in a later page than its call. A page puts the two together only when it has both, so a client that follows a session has
// the call in one answer and the result in the next. Asked with `X-Huginn-Tool-Ids: 1`, both answers name the tool's id, beside the rows (by a row's `seq`),
// and the client puts the result into the call it has: the same conversation read afresh has it there. The rows themselves are as they were.
//
// SAFETY: a scratch daemon on a free port, a private tmux socket, scratch HUGINN_APPD_* dirs, ccusage off. Never the real ~/.claude.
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
const { freePortInBlock, ownDaemon } = require('./daemon-port');
const { stopDaemon } = require('./stop-daemon');
const { readTranscript, withToolIds } = require('../lib/transcript');
const { createTranscriptPool } = require('../lib/transcript-pool');

const SESS = `late_${process.pid}`;
const CHAT = crypto.randomUUID();
const TMUX_SOCK = `huginn-test-${process.pid}`;
const START = Date.parse('2026-10-18T09:00:00Z');

let tmp, token, daemon, port;
let said = '';
let tick = 0;
const line = (o) => `${JSON.stringify({ parentUuid: null, isSidechain: false, uuid: `u${tick}`, timestamp: new Date(START + (tick++) * 1000).toISOString(), sessionId: 's', ...o })}\n`;
const human = (text) => line({ type: 'user', origin: { kind: 'human' }, message: { role: 'user', content: text } });
const call = (id, command, extra) => line({ type: 'assistant', message: { role: 'assistant', content: [{ type: 'tool_use', id, name: 'Bash', input: { command } }] }, ...extra });
const result = (id, content, extra) => line({ type: 'user', message: { role: 'user', content: [{ type: 'tool_result', tool_use_id: id, content }] }, ...extra });

const sh = (args) => execFileSync('tmux', ['-L', TMUX_SOCK, ...args], { encoding: 'utf8' }).trim();
const fileOf = (id) => path.join(tmp, 'claude', 'projects', 'p', `${id}.jsonl`);

async function page(pathname, ids = '1') {
  const res = await fetch(`http://127.0.0.1:${port}${pathname}`, { headers: { authorization: `Bearer ${token}`, ...(ids && { 'x-huginn-tool-ids': ids }) } });
  const body = await res.json();
  assert.strictEqual(res.status, 200, JSON.stringify(body));
  return body;
}

/** The rows of a page as a client has them: each with the id that stands beside it. */
const rows = (p) => p.events.map((e) => [e.kind, (p.toolIds || {})[e.seq] || null, e.result ?? null]);

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-late-'));
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  for (const d of ['data', 'state', 'claude/projects/p']) fs.mkdirSync(path.join(tmp, d), { recursive: true });
  fs.writeFileSync(fileOf(SESS), human('go') + call('t1', 'make') + call('t2', 'ls'));
  sh(['new-session', '-d', '-s', SESS, '-c', tmp, '-x', '80', '-y', '24', 'cat >/dev/null']);
  fs.writeFileSync(path.join(tmp, 'state', SESS), JSON.stringify({ state: 'running', sessionId: SESS, transcript: fileOf(SESS), cwd: tmp, ts: Math.floor(Date.now() / 1000) }));
  // A chat with a note of the server's own between its rows, which gives the rows after it other numbers.
  const chatId = crypto.randomUUID();
  const second = Math.floor(START / 1000) + tick;
  fs.writeFileSync(fileOf(chatId), human('go') + call('c1', 'make', { timestamp: new Date((second + 100) * 1000).toISOString() }));
  const dir = path.join(tmp, 'data', 'chats', CHAT);
  fs.mkdirSync(dir, { recursive: true });
  fs.writeFileSync(path.join(dir, 'meta.json'), JSON.stringify({
    id: CHAT, title: 'a chat', claudeSessionId: chatId, turns: 1, pending: [], closingNotes: [{ id: 'n1', ts: second + 50, text: 'A message was not delivered.' }],
  }));
  fs.writeFileSync(path.join(dir, 'messages.jsonl'), '');
  port = await freePortInBlock(21560, 21560 + (process.pid % 20));
  daemon = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
    env: {
      ...process.env,
      HUGINN_APPD_PORT: String(port),
      HUGINN_APPD_BIND: '127.0.0.1',
      HUGINN_APPD_CLAUDE_DIR: path.join(tmp, 'claude'),
      HUGINN_USAGE_CCUSAGE: '0',
      HUGINN_APPD_DATA: path.join(tmp, 'data'),
      HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
      HUGINN_APPD_STATE_DIR: path.join(tmp, 'state'),
      HUGINN_APPD_WORKDIR: tmp,
      HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
      HUGINN_APPD_TELEGRAM_SCRIPT: '',
    },
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  daemon.stdout.on('data', (b) => { said += b; });
  daemon.stderr.on('data', (b) => { said += b; });
  await ownDaemon(daemon, () => said, port);
});

after(async () => {
  if (daemon) await stopDaemon(daemon);
  try { sh(['kill-server']); } catch { /* no server */ }
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('a call without its result and a result without its call name the same tool', async () => {
  const first = await page(`/v1/sessions/${SESS}/transcript?limit=50`);
  assert.deepStrictEqual(rows(first), [['user', null, null], ['tool', 't1', null], ['tool', 't2', null]]);
  assert.ok(first.events.every((e) => !('toolId' in e)), 'the rows are as they were');
  const { toolIds, ...rest } = first;
  const plain = await page(`/v1/sessions/${SESS}/transcript?limit=50`, null);
  assert.deepStrictEqual([Object.keys(toolIds).length, plain.events, 'toolIds' in plain], [2, rest.events, false], 'who does not ask has the page as it was');
  fs.appendFileSync(fileOf(SESS), result('t2', 'a.txt') + result('t1', 'built'));
  const next = await page(`/v1/sessions/${SESS}/transcript?limit=50&offset=${first.nextOffset}`);
  assert.deepStrictEqual(rows(next), [['tool_result', 't2', 'a.txt'], ['tool_result', 't1', 'built']]);
});

test('a page with both says nothing of ids', async () => {
  const whole = await page(`/v1/sessions/${SESS}/transcript?limit=50`);
  assert.deepStrictEqual(rows(whole), [['user', null, null], ['tool', null, 'built'], ['tool', null, 'a.txt']]);
  assert.ok(!('toolIds' in whole));
});

test('in a chat an id stays with its row when a note of the server stands before it', async () => {
  const chat = await page(`/v1/chats/${CHAT}/transcript`);
  assert.deepStrictEqual(chat.events.map((e) => e.kind), ['user', 'system', 'tool']);
  assert.deepStrictEqual(rows(chat)[2], ['tool', 'c1', null]);
  assert.strictEqual(Object.keys(chat.toolIds).length, 1);
});

test('what is cut off a page has no id in it, and a block without one is passed on without one', () => {
  const f = path.join(tmp, 'short.jsonl');
  fs.writeFileSync(f, call('a', '1') + call('b', '2') + call('c', '3'));
  const cut = withToolIds(readTranscript(f, { limit: 2 }));
  assert.deepStrictEqual(rows(cut), [['tool', 'b', null], ['tool', 'c', null]]);
  fs.writeFileSync(f, call(undefined, 'make') + result(undefined, 'built'));
  const bare = withToolIds(readTranscript(f, {}));
  assert.deepStrictEqual(bare.events.map((e) => e.kind), ['tool', 'tool_result']);
  assert.ok(!('toolIds' in bare));
});

test('a page a reader thread has read has them, too', async () => {
  const pool = createTranscriptPool({ log: () => { } });
  try {
    const f = path.join(tmp, 'thread.jsonl');
    fs.writeFileSync(f, human('go') + call('t1', 'make') + result('t0', 'before'));
    assert.deepStrictEqual(rows(withToolIds(await pool.read(f, { limit: 50 }))), [['user', null, null], ['tool', 't1', null], ['tool_result', 't0', 'before']]);
  } finally { await pool.close?.(); }
});
