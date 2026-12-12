'use strict';
// Second hostile check of the Round delete and the Stop that cancel a usage-limit
// re-run (chat-stop-stalled, -confirm and -fix are the first three files). The
// chat's meta is the one place the cancel can be decided from, and a read of it
// can fail for a moment (a directory where the file was stands in for an I/O or
// descriptor error here). A delete or a Stop that cannot read it must not answer
// as done while the re-run still waits on disk, and nothing may be sent at the
// reset after an answer that said it was done.

require('./no-owner-contact'); // before any daemon is spawned
require('./tmux-cleanup');
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');
const { freePortInBlock, ownDaemon } = require('./daemon-port');
const { stopDaemon } = require('./stop-daemon');

const BLOCK = 25960;
const PORT = 25960 + (process.pid % 20);
let tmp, token, daemon, port, claudeLog;
let daemonOut = '';

const HELD = crypto.randomUUID();     // a Round run held for the reset; its Round is deleted while the meta cannot be read
const STOPPED = crypto.randomUUID();  // waiting; Stopped while the meta cannot be read
const CONTROL = crypto.randomUUID();  // waiting and never stopped: proves the reset comes
const ROUND_ID = crypto.randomUUID();
const T0 = Math.floor(Date.now() / 1000) - 3600;
const answers = {};

// `--version` answers at once and is not a run. A run logs its argv and stdin and answers.
const STUB = `#!/usr/bin/env node
if (process.argv[2] === '--version') { console.log('0.0.0 (stub)'); process.exit(0); }
const fs = require('fs');
let stdin = '';
process.stdin.on('data', (d) => { stdin += d; });
process.stdin.on('end', () => {
  fs.appendFileSync(process.env.HG_CLAUDE_LOG, JSON.stringify({ argv: process.argv.slice(2), stdin, at: Date.now() }) + '\\n');
  const say = (o) => process.stdout.write(JSON.stringify(o) + '\\n');
  say({ type: 'system', subtype: 'init', session_id: '55555555-5555-4555-8555-555555555555' });
  say({ type: 'assistant', message: { model: 'claude-opus-5', content: [{ type: 'text', text: 'done' }] } });
  say({ type: 'result', subtype: 'success', is_error: false, num_turns: 1, duration_ms: 12, result: 'done' });
  process.exit(0);
});
`;

function writeChat(dataDir, meta, msgs) {
  const dir = path.join(dataDir, 'chats', meta.id);
  fs.mkdirSync(dir, { recursive: true });
  fs.writeFileSync(path.join(dir, 'meta.json'), JSON.stringify(meta));
  fs.writeFileSync(path.join(dir, 'messages.jsonl'), msgs.map((m) => `${JSON.stringify(m)}\n`).join(''));
}

/** A stall that waits: the reset is hours away and no reset newer than `at` has been seen. */
const stallOf = (userText, at) => ({
  at, window: 'session', why: 'the window has not reset yet',
  resetsAt: Date.now() + 6 * 3600 * 1000, userText, attempts: 0,
});
const turn = (text, ts) => [{ type: 'user', text, ts }, { type: 'error', text: 'You have hit your session limit', ts: ts + 60 }];
const metaFile = (id) => path.join(tmp, 'data', 'chats', id, 'meta.json');
const readMeta = (id) => JSON.parse(fs.readFileSync(metaFile(id), 'utf8'));
/** The daemon's own "still waiting for the reset" test (waitingForReset). */
const pending = (s) => !!(s && s.at && !s.resumedAt && !s.gaveUpAt);
const ran = (re) => fs.readFileSync(claudeLog, 'utf8').split('\n').filter(Boolean)
  .map((l) => JSON.parse(l)).filter((r) => re.test(r.stdin || ''));
const wait = (ms) => new Promise((r) => setTimeout(r, ms));

/** The chat's meta cannot be read until the returned function puts it back. */
function unreadable(id) {
  const p = metaFile(id);
  fs.renameSync(p, `${p}.aside`);
  fs.mkdirSync(p);
  return () => { fs.rmdirSync(p); fs.renameSync(`${p}.aside`, p); };
}

async function api(method, pathname, body) {
  const res = await fetch(`http://127.0.0.1:${port}${pathname}`, {
    method,
    headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json' },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  const text = await res.text();
  let parsed = null;
  try { parsed = JSON.parse(text); } catch { parsed = text; }
  return { status: res.status, body: parsed };
}

/** A budget, never an assertion: the assertions are the lines after it. */
async function until(fn, ms, what) {
  const end = Date.now() + ms;
  for (;;) {
    if (await fn()) return;
    if (Date.now() > end) throw new Error(`${what} never happened\n${daemonOut.slice(-2000)}`);
    await wait(250);
  }
}

/** A headroom pass now: the settings route re-evaluates at once by design. */
async function tick() {
  const r = await api('PATCH', '/v1/headroom/settings', {});
  assert.strictEqual(r.status, 200, JSON.stringify(r.body));
}

async function startDaemon() {
  daemonOut = '';
  port = await freePortInBlock(BLOCK, PORT);
  const d = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
    env: {
      ...process.env,
      PATH: `${path.join(tmp, 'bin')}:${process.env.PATH}`,
      HOME: path.join(tmp, 'home'),
      HG_CLAUDE_LOG: claudeLog,
      HUGINN_APPD_PORT: String(port),
      HUGINN_APPD_BIND: '127.0.0.1',
      HUGINN_USAGE_CCUSAGE: '0',
      HUGINN_APPD_DATA: path.join(tmp, 'data'),
      HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
      HUGINN_APPD_STATE_DIR: path.join(tmp, 'state'),
      HUGINN_APPD_CLAUDE_DIR: path.join(tmp, 'claude'),
      HUGINN_APPD_WORKDIR: tmp,
      HUGINN_APPD_TMUX_SOCKET: `huginn-test-${process.pid}`,
      HUGINN_APPD_TELEGRAM_SCRIPT: '',
    },
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  daemon = d;
  d.stdout.on('data', (b) => { daemonOut += b; });
  d.stderr.on('data', (b) => { daemonOut += b; });
  await ownDaemon(d, () => daemonOut, port);
}

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-stopconf2-'));
  for (const d of ['bin', 'data', 'state', 'claude', 'home']) fs.mkdirSync(path.join(tmp, d));
  fs.writeFileSync(path.join(tmp, 'bin', 'claude'), STUB, { mode: 0o755 });
  claudeLog = path.join(tmp, 'claude-runs.jsonl');
  fs.writeFileSync(claudeLog, '');
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  const data = path.join(tmp, 'data');
  const at = (T0 + 60) * 1000;
  writeChat(data, { id: HELD, title: 'a scheduled run', roundId: ROUND_ID, roundStartedAt: T0, pending: [], stall: stallOf('held turn (confirm2 round)', at) }, turn('held turn (confirm2 round)', T0));
  writeChat(data, { id: STOPPED, title: 'stopped', pending: [], stall: stallOf('stalled turn (confirm2 stop)', at) }, turn('stalled turn (confirm2 stop)', T0));
  writeChat(data, { id: CONTROL, title: 'control', pending: [], stall: stallOf('stalled turn (confirm2 control)', at) }, turn('stalled turn (confirm2 control)', T0));
  fs.mkdirSync(path.join(data, 'rounds'), { recursive: true });
  fs.writeFileSync(path.join(data, 'rounds', `${ROUND_ID}.json`), JSON.stringify({
    id: ROUND_ID, title: 'deleted while its run cannot be read', enabled: false, notifyWhen: 'never', timeoutSec: 900,
    runs: [], currentChatId: HELD, createdAt: 1,
  }));
  await startDaemon();
});

after(async () => {
  if (daemon) await stopDaemon(daemon);
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('deleting a Round while its held run\'s meta cannot be read: never answered deleted with that re-run still waiting on disk', async () => {
  const roundFile = path.join(tmp, 'data', 'rounds', `${ROUND_ID}.json`);
  const back = unreadable(HELD);
  try { answers.del = await api('DELETE', `/v1/rounds/${ROUND_ID}`); } finally { back(); }
  const s = readMeta(HELD).stall;
  const gone = !fs.existsSync(roundFile);
  assert.ok(!((answers.del.status === 200 || gone) && pending(s)),
    `a half-done delete: answered ${answers.del.status} ${JSON.stringify(answers.del.body)}, the Round ${gone ? 'is gone' : 'is kept'}, and its held re-run still waits for the reset on disk: ${JSON.stringify(s)}`);
});

test('a Stop while the chat\'s meta cannot be read: never answered as a Stop (200/409) with the re-run still waiting on disk', async () => {
  const back = unreadable(STOPPED);
  try { answers.stop = await api('POST', `/v1/chats/${STOPPED}/cancel`); } finally { back(); }
  const s = readMeta(STOPPED).stall;
  assert.ok(!([200, 409].includes(answers.stop.status) && pending(s)),
    `answered ${answers.stop.status} ${JSON.stringify(answers.stop.body)}, which the apps show as the Stop, and the re-run still waits for the reset: ${JSON.stringify(s)}`);
});

test('at the reset, across a restart: nothing is sent for a Round answered deleted (200) or a chat answered stopped (200/409)', async () => {
  await stopDaemon(daemon);
  daemon = null;
  fs.writeFileSync(path.join(tmp, 'data', 'headroom.json'), JSON.stringify({ resets: [{ window: 'session', at: Date.now() }] }));
  await startDaemon();
  await until(async () => { await tick(); return ran(/stalled turn \(confirm2 control\)/).length === 1; }, 45_000, 'the control re-run at the reset');
  await tick();
  await wait(1500);
  const sent = [];
  const held = ran(/held turn \(confirm2 round\)/).length;
  const stopped = ran(/stalled turn \(confirm2 stop\)/).length;
  if (answers.del && answers.del.status === 200 && held) sent.push(`the deleted Round's held turn was sent ${held}x after the delete answered 200`);
  if (answers.stop && [200, 409].includes(answers.stop.status) && stopped) sent.push(`the stopped turn was sent ${stopped}x after the Stop answered ${answers.stop.status}`);
  assert.deepStrictEqual(sent, [], 'nothing is sent after an answer that said it was done');
});
