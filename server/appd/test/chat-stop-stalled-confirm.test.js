'use strict';
// A second, hostile look at the Stop that cancels a usage-limit re-run (the
// builder's own file is chat-stop-stalled). A Stop that finds nothing waiting says
// nothing; a turn sent after the Stop that meets the limit itself gets a stall and
// a re-run of its own, and the cancelled turn is never sent with it; a daemon
// killed right after the Stop's answer still has the cancel on disk at the next
// start; and a Round deleted while its run waits for the reset must not have that
// run re-run at the reset.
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

const BLOCK = 24440;
const PORT = 24440 + (process.pid % 20);
let tmp, token, daemon, port, claudeLog;
let daemonOut = '';

const AFTER = crypto.randomUUID();    // stopped during the wait, then sent a turn that meets the limit itself
const KILLED = crypto.randomUUID();   // stopped during the wait, the daemon killed right after the answer
const GAVE = crypto.randomUUID();     // its re-run was already abandoned: nothing waiting
const DONE = crypto.randomUUID();     // its re-run already ran: nothing waiting
const CONTROL = crypto.randomUUID();  // waiting and never stopped: proves the first reset comes
const HELD = crypto.randomUUID();     // a Round run held for the reset, its Round then deleted
const CONTROL2 = crypto.randomUUID(); // waiting and never stopped: proves the second reset comes
const ROUND_ID = crypto.randomUUID();
const T0 = Math.floor(Date.now() / 1000) - 3600;
const STOP_NOTE = /automatic re-run was cancelled/;
const NEW_TURN = 'a new turn that meets the limit (after)';

// `--version` answers at once and is not a run. A run logs its argv and stdin and
// answers; the first turn that "meets the limit" answers with the limit instead,
// the way a -p run reports one (is_error with the apology in `result`).
const STUB = `#!/usr/bin/env node
if (process.argv[2] === '--version') { console.log('0.0.0 (stub)'); process.exit(0); }
const fs = require('fs');
let stdin = '';
process.stdin.on('data', (d) => { stdin += d; });
process.stdin.on('end', () => {
  const seen = fs.readFileSync(process.env.HG_CLAUDE_LOG, 'utf8');
  fs.appendFileSync(process.env.HG_CLAUDE_LOG, JSON.stringify({ argv: process.argv.slice(2), stdin, at: Date.now() }) + '\\n');
  const say = (o) => process.stdout.write(JSON.stringify(o) + '\\n');
  say({ type: 'system', subtype: 'init', session_id: '33333333-3333-4333-8333-333333333333' });
  if (/meets the limit/.test(stdin) && !/meets the limit/.test(seen)) {
    const limit = "You've hit your session limit · resets 3:10am (America/Los_Angeles)";
    say({ type: 'assistant', isApiErrorMessage: true, message: { model: '<synthetic>', content: [{ type: 'text', text: limit }] } });
    say({ type: 'result', subtype: 'success', is_error: true, num_turns: 1, duration_ms: 5, result: limit });
    process.exit(0);
  }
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
const stallOf = (userText, at, extra = {}) => ({
  at, window: 'session', why: 'the window has not reset yet',
  resetsAt: Date.now() + 6 * 3600 * 1000, userText, attempts: 0, ...extra,
});
const turn = (text, ts) => [{ type: 'user', text, ts }, { type: 'error', text: 'You have hit your session limit', ts: ts + 60 }];
const readMeta = (id) => JSON.parse(fs.readFileSync(path.join(tmp, 'data', 'chats', id, 'meta.json'), 'utf8'));
const stopNotes = (m) => (m.closingNotes || []).filter((n) => STOP_NOTE.test(n.text || ''));
const claudeRuns = () => fs.readFileSync(claudeLog, 'utf8').split('\n').filter(Boolean).map((l) => JSON.parse(l));
const ran = (re) => claudeRuns().filter((r) => re.test(r.stdin || ''));
const wait = (ms) => new Promise((r) => setTimeout(r, ms));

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

/** The reset, seen on the session window, newer than every stall written so far. */
function writeReset() {
  fs.writeFileSync(path.join(tmp, 'data', 'headroom.json'), JSON.stringify({ resets: [{ window: 'session', at: Date.now() }] }));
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
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-stopconfirm-'));
  for (const d of ['bin', 'data', 'state', 'claude', 'home']) fs.mkdirSync(path.join(tmp, d));
  fs.writeFileSync(path.join(tmp, 'bin', 'claude'), STUB, { mode: 0o755 });
  claudeLog = path.join(tmp, 'claude-runs.jsonl');
  fs.writeFileSync(claudeLog, '');
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  const data = path.join(tmp, 'data');
  const at = (T0 + 60) * 1000;
  writeChat(data, { id: AFTER, title: 'after', pending: [], stall: stallOf('stalled turn (after)', at) }, turn('stalled turn (after)', T0));
  writeChat(data, { id: KILLED, title: 'killed', pending: [], stall: stallOf('stalled turn (killed)', at) }, turn('stalled turn (killed)', T0));
  writeChat(data, { id: GAVE, title: 'gave up', pending: [], stall: stallOf('stalled turn (gave up)', at, { gaveUpAt: at + 30_000, why: 'the reset was never seen' }) }, turn('stalled turn (gave up)', T0));
  writeChat(data, { id: DONE, title: 'done', pending: [], stall: stallOf('stalled turn (done)', at, { resumedAt: at + 60_000, how: 'rerun', attempts: 1 }) }, turn('stalled turn (done)', T0));
  writeChat(data, { id: CONTROL, title: 'control', pending: [], stall: stallOf('stalled turn (control)', at) }, turn('stalled turn (control)', T0));
  await startDaemon();
});

after(async () => {
  if (daemon) await stopDaemon(daemon);
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('GUARD a Stop that finds nothing waiting adds no note; a turn sent after the Stop that meets the limit gets a stall of its own', async () => {
  for (const id of [GAVE, DONE]) {
    const notes = JSON.stringify(readMeta(id).closingNotes || []);
    const stop = await api('POST', `/v1/chats/${id}/cancel`);
    assert.strictEqual(stop.status, 409, JSON.stringify(stop));
    const m = readMeta(id);
    assert.ok(!m.stall.cancelledAt, `nothing was waiting, so nothing is cancelled: ${JSON.stringify(m.stall)}`);
    assert.strictEqual(JSON.stringify(m.closingNotes || []), notes, 'no note on the meta');
    const msgs = (await api('GET', `/v1/chats/${id}`)).body.messages || [];
    assert.ok(!msgs.some((x) => STOP_NOTE.test(x.text || '')), 'no note in the chat');
  }
  const stop = await api('POST', `/v1/chats/${AFTER}/cancel`);
  assert.strictEqual(stop.status, 409, JSON.stringify(stop));
  assert.ok(readMeta(AFTER).stall.cancelledAt, 'the wait is cancelled');
  const sent = await api('POST', `/v1/chats/${AFTER}/messages`, { text: NEW_TURN });
  assert.ok(sent.status < 300 && !(sent.body && sent.body.queued), `run, not queued: ${JSON.stringify(sent)}`);
  await until(() => (readMeta(AFTER).stall || {}).userText === NEW_TURN, 45_000, 'the new turn\'s own stall');
  await until(async () => (await api('GET', `/v1/chats/${AFTER}`)).body.running === false, 45_000, 'the limited run to end');
  const s = readMeta(AFTER).stall;
  assert.ok(s.at && !s.cancelledAt && !s.gaveUpAt && !s.resumedAt, `a stall of its own, waiting: ${JSON.stringify(s)}`);
  assert.strictEqual(stopNotes(readMeta(AFTER)).length, 1, 'the cancel note stays, once');
  assert.strictEqual(ran(/stalled turn \(after\)/).length, 0, 'the cancelled turn is not sent with it');
});

test('GUARD the daemon killed right after a Stop\'s answer: at the next start and the reset nothing stopped is sent, and the new turn gets its own re-run', async () => {
  const stop = await api('POST', `/v1/chats/${KILLED}/cancel`);
  const exited = new Promise((r) => daemon.once('exit', r));
  daemon.kill('SIGKILL');
  await exited;
  daemon = null;
  assert.strictEqual(stop.status, 409, JSON.stringify(stop));
  const k = readMeta(KILLED);
  assert.ok(k.stall.cancelledAt && !k.stall.resumedAt, `on disk when it was answered: ${JSON.stringify(k.stall)}`);
  writeReset();
  await startDaemon();
  await until(async () => { await tick(); return ran(/stalled turn \(control\)/).length === 1; }, 45_000, 'the control re-run at the reset');
  await until(async () => { await tick(); return ran(/meets the limit \(after\)/).length === 2; }, 45_000, 'the new turn\'s own re-run');
  await tick();
  await wait(500);
  for (const re of [/stalled turn \(killed\)/, /stalled turn \(after\)/, /stalled turn \(gave up\)/, /stalled turn \(done\)/]) {
    assert.strictEqual(ran(re).length, 0, `${re}: nothing is sent after the Stop`);
  }
  const k2 = readMeta(KILLED);
  assert.ok(k2.stall.cancelledAt && !k2.stall.resumedAt, JSON.stringify(k2.stall));
  assert.strictEqual(stopNotes(k2).length, 1, 'one note, kept across the kill');
});

test('FINDING a Round deleted while its run waits for the reset: that run is not re-run at the reset', async () => {
  const data = path.join(tmp, 'data');
  const at = Date.now() - 1000; // newer than the first reset, so only the second one makes these due
  const ts = Math.floor(at / 1000) - 60;
  writeChat(data, { id: HELD, title: 'a scheduled run', roundId: ROUND_ID, roundStartedAt: ts, pending: [], stall: stallOf('stalled turn (deleted round)', at) }, turn('stalled turn (deleted round)', ts));
  writeChat(data, { id: CONTROL2, title: 'control two', pending: [], stall: stallOf('stalled turn (control two)', at) }, turn('stalled turn (control two)', ts));
  fs.mkdirSync(path.join(data, 'rounds'), { recursive: true });
  fs.writeFileSync(path.join(data, 'rounds', `${ROUND_ID}.json`), JSON.stringify({
    id: ROUND_ID, title: 'deleted while waiting', enabled: false, notifyWhen: 'never', timeoutSec: 900,
    runs: [], currentChatId: HELD, createdAt: 1,
  }));
  const del = await api('DELETE', `/v1/rounds/${ROUND_ID}`);
  assert.strictEqual(del.status, 200, JSON.stringify(del));
  await stopDaemon(daemon);
  daemon = null;
  writeReset();
  await startDaemon();
  await until(async () => { await tick(); return ran(/stalled turn \(control two\)/).length === 1; }, 45_000, 'the control re-run at the second reset');
  await tick();
  await wait(1000);
  assert.strictEqual(ran(/stalled turn \(deleted round\)/).length, 0,
    'the Round was deleted while its run waited for the reset, and the reset re-ran that run anyway');
});
