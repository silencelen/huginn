'use strict';
// The fix round for the Stop that cancels a usage-limit re-run (chat-stop-stalled
// and chat-stop-stalled-confirm are the first two files). A Stop whose cancel mark
// cannot be saved says so and notes nothing, and a later Stop works; deleting a
// Round cancels the run it holds for the reset, keeps the Round when that cancel
// cannot be saved, and nothing is sent at the reset across a restart; a turn sent
// after a cancelled stall that meets the limit itself starts its own re-run count;
// and a reset pass holding a copy read before the Stop leaves the cancelled stall
// alone.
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
const { lift } = require('./lift-appd');

const BLOCK = 24760;
const PORT = 24760 + (process.pid % 20);
let tmp, token, daemon, port, claudeLog;
let daemonOut = '';

const FAILSTOP = crypto.randomUUID(); // its first Stop cannot save the mark
const NEWTURN = crypto.randomUUID();  // a stall already re-run twice, stopped, then a new turn meets the limit
const HELD = crypto.randomUUID();     // a Round run held for the reset, its Round then deleted
const CONTROL = crypto.randomUUID();  // waiting and never stopped: proves the reset comes
const ROUND_ID = crypto.randomUUID();
const T0 = Math.floor(Date.now() / 1000) - 3600;
const STOP_NOTE = /automatic re-run was cancelled/;
const NEW_TURN = 'a new turn that meets the limit (fix)';

// `--version` answers at once and is not a run. A run logs its argv and stdin and
// answers; the first turn that "meets the limit" answers with the limit instead,
// the way a -p run reports one.
const STUB = `#!/usr/bin/env node
if (process.argv[2] === '--version') { console.log('0.0.0 (stub)'); process.exit(0); }
const fs = require('fs');
let stdin = '';
process.stdin.on('data', (d) => { stdin += d; });
process.stdin.on('end', () => {
  const seen = fs.readFileSync(process.env.HG_CLAUDE_LOG, 'utf8').split('\\n').filter(Boolean).map((l) => JSON.parse(l));
  fs.appendFileSync(process.env.HG_CLAUDE_LOG, JSON.stringify({ argv: process.argv.slice(2), stdin, at: Date.now() }) + '\\n');
  const say = (o) => process.stdout.write(JSON.stringify(o) + '\\n');
  say({ type: 'system', subtype: 'init', session_id: '44444444-4444-4444-8444-444444444444' });
  if (/meets the limit/.test(stdin) && !seen.some((r) => /meets the limit/.test(r.stdin || ''))) {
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
/** A directory where the meta's temp file goes: the next save of that chat's meta throws. */
const blocker = (id) => path.join(tmp, 'data', 'chats', id, 'meta.json.tmp');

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
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-stopfix-'));
  for (const d of ['bin', 'data', 'state', 'claude', 'home']) fs.mkdirSync(path.join(tmp, d));
  fs.writeFileSync(path.join(tmp, 'bin', 'claude'), STUB, { mode: 0o755 });
  claudeLog = path.join(tmp, 'claude-runs.jsonl');
  fs.writeFileSync(claudeLog, '');
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  const data = path.join(tmp, 'data');
  const at = (T0 + 60) * 1000;
  writeChat(data, { id: FAILSTOP, title: 'fail stop', pending: [], stall: stallOf('stalled turn (fail stop)', at) }, turn('stalled turn (fail stop)', T0));
  // Two re-runs already spent on this turn: the cap is resumeLib.MAX_ATTEMPTS (3).
  writeChat(data, { id: NEWTURN, title: 'new turn', pending: [], stall: stallOf('stalled turn (new turn)', at, { attempts: 2 }) }, turn('stalled turn (new turn)', T0));
  writeChat(data, { id: HELD, title: 'a scheduled run', roundId: ROUND_ID, roundStartedAt: T0, pending: [], stall: stallOf('stalled turn (deleted round)', at) }, turn('stalled turn (deleted round)', T0));
  writeChat(data, { id: CONTROL, title: 'control', pending: [], stall: stallOf('stalled turn (control)', at) }, turn('stalled turn (control)', T0));
  fs.mkdirSync(path.join(data, 'rounds'), { recursive: true });
  fs.writeFileSync(path.join(data, 'rounds', `${ROUND_ID}.json`), JSON.stringify({
    id: ROUND_ID, title: 'deleted while waiting', enabled: false, notifyWhen: 'never', timeoutSec: 900,
    runs: [], currentChatId: HELD, createdAt: 1,
  }));
  await startDaemon();
});

after(async () => {
  if (daemon) await stopDaemon(daemon);
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('a Stop whose cancel mark cannot be saved says so, notes nothing and cancels nothing; a later Stop works', async () => {
  fs.mkdirSync(blocker(FAILSTOP));
  const failed = await api('POST', `/v1/chats/${FAILSTOP}/cancel`);
  fs.rmdirSync(blocker(FAILSTOP));
  assert.strictEqual(failed.status, 500, `an error, not a refusal of the request: ${JSON.stringify(failed)}`);
  const said = String(failed.body && failed.body.error);
  assert.match(said, /could not be saved/, said);
  assert.match(said, /may still happen at the reset/, said);
  const m = readMeta(FAILSTOP);
  assert.ok(!m.stall.cancelledAt && !m.stall.gaveUpAt, `not claimed cancelled: ${JSON.stringify(m.stall)}`);
  assert.strictEqual(stopNotes(m).length, 0, 'no note on the meta');
  const msgs = (await api('GET', `/v1/chats/${FAILSTOP}`)).body.messages || [];
  assert.ok(!msgs.some((x) => STOP_NOTE.test(x.text || '')), 'no note in the chat');

  const again = await api('POST', `/v1/chats/${FAILSTOP}/cancel`);
  assert.strictEqual(again.status, 409, JSON.stringify(again));
  const m2 = readMeta(FAILSTOP);
  assert.ok(m2.stall.cancelledAt && m2.stall.gaveUpAt && !m2.stall.resumedAt, JSON.stringify(m2.stall));
  assert.strictEqual(stopNotes(m2).length, 1, 'the later Stop notes it once');
});

test('a turn sent after a cancelled stall that meets the limit starts its own re-run count', async () => {
  const stop = await api('POST', `/v1/chats/${NEWTURN}/cancel`);
  assert.strictEqual(stop.status, 409, JSON.stringify(stop));
  assert.strictEqual(readMeta(NEWTURN).stall.attempts, 2, 'the cancelled stall had spent two re-runs');
  const sent = await api('POST', `/v1/chats/${NEWTURN}/messages`, { text: NEW_TURN });
  assert.ok(sent.status < 300 && !(sent.body && sent.body.queued), `run, not queued: ${JSON.stringify(sent)}`);
  await until(() => (readMeta(NEWTURN).stall || {}).userText === NEW_TURN, 45_000, 'the new turn\'s own stall');
  await until(async () => (await api('GET', `/v1/chats/${NEWTURN}`)).body.running === false, 45_000, 'the limited run to end');
  const s = readMeta(NEWTURN).stall;
  assert.ok(s.at && !s.cancelledAt && !s.gaveUpAt && !s.resumedAt, `a stall of its own, waiting: ${JSON.stringify(s)}`);
  assert.strictEqual(s.attempts, 0, `a full count of its own, not the cancelled turn's: ${JSON.stringify(s)}`);
});

test('deleting a Round whose run waits for the reset: a cancel that cannot be saved keeps the Round; then the Round goes, and across a restart nothing is sent at the reset', async () => {
  const roundFile = path.join(tmp, 'data', 'rounds', `${ROUND_ID}.json`);
  fs.mkdirSync(blocker(HELD));
  const failed = await api('DELETE', `/v1/rounds/${ROUND_ID}`);
  fs.rmdirSync(blocker(HELD));
  assert.strictEqual(failed.status, 500, JSON.stringify(failed));
  assert.match(String(failed.body && failed.body.error), /not deleted.*could not be saved/, JSON.stringify(failed.body));
  assert.ok(fs.existsSync(roundFile), 'the Round is kept, so the delete can be tried again');
  assert.ok(!readMeta(HELD).stall.cancelledAt, 'nothing claimed cancelled');
  assert.strictEqual(stopNotes(readMeta(HELD)).length, 0, 'no note');

  const del = await api('DELETE', `/v1/rounds/${ROUND_ID}`);
  assert.strictEqual(del.status, 200, JSON.stringify(del));
  assert.ok(!fs.existsSync(roundFile), 'the Round is gone');
  const h = readMeta(HELD);
  assert.ok(h.stall.cancelledAt && h.stall.gaveUpAt && !h.stall.resumedAt, `on disk when it was answered: ${JSON.stringify(h.stall)}`);
  assert.strictEqual(stopNotes(h).length, 1, 'one note');
  assert.match(stopNotes(h)[0].text, /Round was deleted/, 'the note says what happened');

  await stopDaemon(daemon);
  daemon = null;
  fs.writeFileSync(path.join(tmp, 'data', 'headroom.json'), JSON.stringify({ resets: [{ window: 'session', at: Date.now() }] }));
  await startDaemon();
  await until(async () => { await tick(); return ran(/stalled turn \(control\)/).length === 1; }, 45_000, 'the control re-run at the reset');
  await until(async () => { await tick(); return ran(/meets the limit \(fix\)/).length === 2; }, 45_000, 'the new turn\'s own re-run');
  await tick();
  await wait(1000);
  for (const re of [/stalled turn \(deleted round\)/, /stalled turn \(fail stop\)/, /stalled turn \(new turn\)/]) {
    assert.strictEqual(ran(re).length, 0, `${re}: nothing is sent after the cancel`);
  }
  assert.strictEqual(stopNotes(readMeta(HELD)).length, 1, 'still one note after the restart');
});

test('a reset pass holding a copy read before the Stop leaves the cancelled stall alone (the real resumeStalledChats, lifted)', async () => {
  const CANCELLED_WHY = 'stopped: the re-run was cancelled';
  const at = Date.now() - 60_000;
  const waiting = (userText, resetsAt) => ({ id: userText, stall: { at, window: 'session', why: 'an older why', resetsAt, userText, attempts: 0 } });
  // The pass's copies, read before the Stop, and the disk after it.
  const stale = { A: waiting('A', Date.now() + 3600_000), B: waiting('B', null), C: waiting('C', null), D: waiting('D', Date.now() + 3600_000) };
  const disk = JSON.parse(JSON.stringify(stale));
  for (const id of ['A', 'B', 'C']) Object.assign(disk[id].stall, { gaveUpAt: at + 1, cancelledAt: at + 1, why: CANCELLED_WHY });
  const box = lift(['resumeStalledChats'], {
    fs: { promises: { readdir: async () => Object.keys(stale) } },
    CHATS_DIR: '/nonexistent',
    chatStallsPending: false,
    activeRuns: new Map(),
    loadMetaAsync: async (id) => JSON.parse(JSON.stringify(stale[id])),
    updateMeta: (id, mutate) => { mutate(disk[id]); return disk[id]; },
    resumeLib: {
      unclockedVerdict: ({ stall }) => (stall.userText === 'C' ? { action: 'adopt', resetsAt: 12345 } : { action: 'wait', why: 'no clock yet' }),
      eligible: () => ({ ok: false, why: 'the window has not reset yet' }),
    },
    resetSeenFor: () => null,
    rerunStalledRun: () => { throw new Error('nothing is due'); },
    giveUpOnStalledRun: () => { throw new Error('nothing is given up'); },
    log: () => {},
  });
  await box.resumeStalledChats({}, { now: Date.now(), activeWindows: {}, resetWindows: {} });
  for (const id of ['A', 'B', 'C']) {
    assert.strictEqual(disk[id].stall.why, CANCELLED_WHY, `${id}: the Stop's why stands: ${JSON.stringify(disk[id].stall)}`);
  }
  assert.strictEqual(disk.C.stall.resetsAt, null, 'no clock adopted onto a cancelled stall');
  assert.strictEqual(disk.D.stall.why, 'the window has not reset yet', 'a stall still waiting is written as before');
});

test('deleting a Round whose held run\'s meta reads but cannot be parsed: the delete goes through with a journal line, and nothing is sent at the reset', async () => {
  const PARSE = crypto.randomUUID();
  const CONTROL3 = crypto.randomUUID();
  const ROUND2 = crypto.randomUUID();
  const data = path.join(tmp, 'data');
  const at = Date.now(); // newer than every reset written so far: only the next one makes these due
  const ts = Math.floor(at / 1000) - 60;
  writeChat(data, { id: PARSE, title: 'unparsable', roundId: ROUND2, roundStartedAt: ts, pending: [], stall: stallOf('held turn (unparsable)', at) }, turn('held turn (unparsable)', ts));
  fs.writeFileSync(path.join(data, 'chats', PARSE, 'meta.json'), `{"id":"${PARSE}","roundId":"${ROUND2}","stall":{"at":${at}`);
  writeChat(data, { id: CONTROL3, title: 'control three', pending: [], stall: stallOf('stalled turn (control three)', at) }, turn('stalled turn (control three)', ts));
  const roundFile = path.join(data, 'rounds', `${ROUND2}.json`);
  fs.writeFileSync(roundFile, JSON.stringify({
    id: ROUND2, title: 'unparsable held run', enabled: false, notifyWhen: 'never', timeoutSec: 900,
    runs: [], currentChatId: PARSE, createdAt: 1,
  }));
  const del = await api('DELETE', `/v1/rounds/${ROUND2}`);
  assert.strictEqual(del.status, 200, `nothing can be re-run from that meta, so the delete goes through: ${JSON.stringify(del)}`);
  assert.ok(!fs.existsSync(roundFile), 'the Round is gone');
  await until(() => daemonOut.includes(`chat ${PARSE}: its meta cannot be parsed`), 10_000, 'the journal line naming the chat');
  await stopDaemon(daemon);
  daemon = null;
  await wait(20);
  fs.writeFileSync(path.join(data, 'headroom.json'), JSON.stringify({ resets: [{ window: 'session', at: Date.now() }] }));
  await startDaemon();
  await until(async () => { await tick(); return ran(/stalled turn \(control three\)/).length === 1; }, 45_000, 'the control re-run at the next reset');
  await tick();
  await wait(1000);
  assert.strictEqual(ran(/held turn \(unparsable\)/).length, 0, 'nothing is sent for the deleted Round');
});
