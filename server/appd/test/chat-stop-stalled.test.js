'use strict';
// A Stop while a chat waits for a usage-limit reset also cancels that turn's
// automatic re-run, and the chat shows one note saying so. Nothing is sent after
// the Stop: not at the reset, not across a daemon restart between the Stop and
// the reset, for a plain chat and a Round chat alike. A message sent after the
// Stop runs normally; a Stop with a run in flight is unchanged; a Stop that meets
// the reset either keeps the re-run from starting or stops it as a run.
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
const { lift } = require('./appd-lift');
const Q = require('../lib/chatqueue');
const resumeLib = require('../lib/resume');

const BLOCK = 24380;
const PORT = BLOCK + (process.pid % 20);
let tmp, token, daemon, port, claudeLog;
let daemonOut = '';
let plainNoteId = null;

const PLAIN = crypto.randomUUID();   // a device chat waiting for the reset, two messages queued behind it
const ROUND = crypto.randomUUID();   // a Round run held for the reset, on this host
const AFTER = crypto.randomUUID();   // stopped during the wait, then sent a new message
const CONTROL = crypto.randomUUID(); // waiting for the reset and never stopped: proves the reset comes
const ACTIVE = crypto.randomUUID();  // no stall, a run in flight
const RACE = crypto.randomUUID();    // waiting, stopped as the reset arrives
const T0 = Math.floor(Date.now() / 1000) - 3600;
const STALL_AT = (T0 + 60) * 1000;
const STOP_NOTE = /automatic re-run was cancelled/;
const QUEUED = /queued (one|two) \(stop\)/;

/** A stall that waits: the reset is hours away and no reset has been seen yet. */
const stallOf = (userText) => ({
  at: STALL_AT, window: 'session', why: 'the window has not reset yet',
  resetsAt: Date.now() + 6 * 3600 * 1000, userText, attempts: 0,
});

// `--version` answers at once and is not a run. A run logs its argv and stdin,
// then answers; a turn that says "take your time" holds for 30 s first, so a
// Stop finds it in flight.
const STUB = `#!/usr/bin/env node
if (process.argv[2] === '--version') { console.log('0.0.0 (stub)'); process.exit(0); }
const fs = require('fs');
let stdin = '';
process.stdin.on('data', (d) => { stdin += d; });
process.stdin.on('end', () => {
  fs.appendFileSync(process.env.HG_CLAUDE_LOG, JSON.stringify({ argv: process.argv.slice(2), stdin, at: Date.now() }) + '\\n');
  const say = (o) => process.stdout.write(JSON.stringify(o) + '\\n');
  say({ type: 'system', subtype: 'init', session_id: '22222222-2222-4222-8222-222222222222' });
  const finish = () => {
    say({ type: 'assistant', message: { model: 'claude-opus-5', content: [{ type: 'text', text: 'done' }] } });
    say({ type: 'result', subtype: 'success', is_error: false, num_turns: 1, duration_ms: 12, result: 'done' });
    process.exit(0);
  };
  if (/take your time/.test(stdin)) setTimeout(finish, 30000); else finish();
});
`;

function writeChat(dataDir, meta, msgs) {
  const dir = path.join(dataDir, 'chats', meta.id);
  fs.mkdirSync(dir, { recursive: true });
  fs.writeFileSync(path.join(dir, 'meta.json'), JSON.stringify(meta));
  fs.writeFileSync(path.join(dir, 'messages.jsonl'), msgs.map((m) => `${JSON.stringify(m)}\n`).join(''));
}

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
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-stopstall-'));
  for (const d of ['bin', 'data', 'state', 'claude', 'home']) fs.mkdirSync(path.join(tmp, d));
  fs.writeFileSync(path.join(tmp, 'bin', 'claude'), STUB, { mode: 0o755 });
  claudeLog = path.join(tmp, 'claude-runs.jsonl');
  fs.writeFileSync(claudeLog, '');
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  const data = path.join(tmp, 'data');
  const turn = (text) => [{ type: 'user', text, ts: T0 }, { type: 'error', text: 'You have hit your session limit', ts: T0 + 60 }];
  const plain = { id: PLAIN, title: 'plain stalled', host: 'device-a', pending: [], stall: stallOf('stalled turn (plain)') };
  for (const [i, text] of ['queued one (stop)', 'queued two (stop)'].entries()) {
    const pushed = Q.pushPending(plain, text, T0 + 120 + i);
    assert.ok(pushed && pushed.ok !== false, JSON.stringify(pushed));
  }
  writeChat(data, plain, turn('stalled turn (plain)'));
  writeChat(data, { id: ROUND, title: 'a scheduled run', roundId: 'stop-round', pending: [], stall: stallOf('stalled turn (round)') }, turn('stalled turn (round)'));
  writeChat(data, { id: AFTER, title: 'after', pending: [], stall: stallOf('stalled turn (after)') }, turn('stalled turn (after)'));
  writeChat(data, { id: CONTROL, title: 'control', pending: [], stall: stallOf('stalled turn (control)') }, turn('stalled turn (control)'));
  writeChat(data, { id: RACE, title: 'race', pending: [], stall: stallOf('take your time (race)') }, turn('take your time (race)'));
  writeChat(data, { id: ACTIVE, title: 'active', pending: [] }, []);
  await startDaemon();
});

after(async () => {
  if (daemon) await stopDaemon(daemon);
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('1 a Stop during the wait cancels the re-run with one note: stable id, newest page only, once; the queue goes as today', async () => {
  for (const id of [PLAIN, ROUND, AFTER]) {
    const stop = await api('POST', `/v1/chats/${id}/cancel`);
    assert.strictEqual(stop.status, 409, `no run, so the answer stays 409: ${JSON.stringify(stop)}`);
    const m = readMeta(id);
    assert.ok(m.stall && m.stall.cancelledAt, `the stall is marked cancelled on the meta: ${JSON.stringify(m.stall)}`);
    assert.ok(!m.stall.resumedAt, 'and not re-run');
    assert.strictEqual(stopNotes(m).length, 1, `one note: ${JSON.stringify(m.closingNotes)}`);
    assert.strictEqual((m.pending || []).length, 0, 'the queue is emptied');
  }
  const p = readMeta(PLAIN);
  const dropped = (p.closingNotes || []).filter((n) => QUEUED.test(n.text || ''));
  assert.strictEqual(dropped.length, 1, `the queue's note as today: ${JSON.stringify(p.closingNotes)}`);
  assert.match(dropped[0].text, /not delivered/);
  assert.match(dropped[0].text, /queued two \(stop\)/);
  plainNoteId = stopNotes(p)[0].id;
  const notes = JSON.stringify(p.closingNotes);
  const again = await api('POST', `/v1/chats/${PLAIN}/cancel`);
  assert.strictEqual(again.status, 409, JSON.stringify(again));
  assert.strictEqual(JSON.stringify(readMeta(PLAIN).closingNotes), notes, 'a second Stop adds no note');
  const first = await api('GET', `/v1/chats/${PLAIN}/transcript`);
  for (const [label, page] of [['newest', first], ['newest again', await api('GET', `/v1/chats/${PLAIN}/transcript`)]]) {
    assert.strictEqual(page.status, 200, `${label}: ${JSON.stringify(page).slice(0, 400)}`);
    const shown = (page.body.events || []).filter((e) => STOP_NOTE.test(e.text || ''));
    assert.deepStrictEqual(shown.map((e) => e.noteId), [plainNoteId], `${label}: the note once, by its id`);
    assert.ok(!(page.body.events || []).some((e) => e.queued), `${label}: nothing left queued`);
  }
  const top = Number.isFinite(first.body.windowStart) ? first.body.windowStart : 2;
  const reads = [`until=${top}`, 'offset=0'];
  if (first.body.nextOffset != null) reads.push(`offset=${first.body.nextOffset}`);
  for (const q of reads) {
    const page = await api('GET', `/v1/chats/${PLAIN}/transcript?${q}`);
    assert.strictEqual(page.status, 200, `${q}: ${JSON.stringify(page).slice(0, 400)}`);
    assert.strictEqual((page.body.events || []).filter((e) => e.noteId != null).length, 0, `a ${q} read carries no note`);
  }
});

test('2 a message sent after the Stop starts a normal run at once, and only that turn is sent', async () => {
  const sent = await api('POST', `/v1/chats/${AFTER}/messages`, { text: 'a new question after the stop' });
  assert.ok(sent.status < 300, JSON.stringify(sent));
  assert.ok(!(sent.body && sent.body.queued), `run, not queued: ${JSON.stringify(sent.body)}`);
  await until(() => ran(/a new question after the stop/).length === 1, 45_000, 'the new run');
  await until(async () => (await api('GET', `/v1/chats/${AFTER}`)).body.running === false, 45_000, 'the new run to end');
  assert.strictEqual(ran(/stalled turn \(after\)/).length, 0, 'the stalled turn is not sent with it');
});

test('3 a Stop with a run in flight is unchanged: 200, the run is cancelled, no re-run note', async () => {
  const sent = await api('POST', `/v1/chats/${ACTIVE}/messages`, { text: 'take your time (active)' });
  assert.ok(sent.status < 300, JSON.stringify(sent));
  await until(() => ran(/take your time \(active\)/).length === 1, 45_000, 'the run to start');
  const stop = await api('POST', `/v1/chats/${ACTIVE}/cancel`);
  assert.strictEqual(stop.status, 200, JSON.stringify(stop));
  assert.deepStrictEqual(stop.body, { ok: true });
  await until(async () => (await api('GET', `/v1/chats/${ACTIVE}`)).body.running === false, 45_000, 'the cancelled run to end');
  assert.strictEqual(stopNotes(readMeta(ACTIVE)).length, 0, 'no re-run note on a chat that was not waiting');
});

test('4 at the reset, after a restart: nothing stopped is sent, the control is re-run, and a Stop meeting the reset never lets a re-run begin after its answer', async () => {
  await stopDaemon(daemon);
  daemon = null;
  // The reset, seen on the active window, newer than every stall.
  fs.writeFileSync(path.join(tmp, 'data', 'headroom.json'), JSON.stringify({ resets: [{ window: 'session', at: Date.now() }] }));
  await startDaemon();
  const [stop] = await Promise.all([api('POST', `/v1/chats/${RACE}/cancel`), tick()]);
  await until(async () => { await tick(); return ran(/stalled turn \(control\)/).length === 1; }, 45_000, 'the control re-run at the reset');
  await tick();
  await wait(500);
  for (const [id, re] of [[PLAIN, /stalled turn \(plain\)/], [ROUND, /stalled turn \(round\)/], [AFTER, /stalled turn \(after\)/]]) {
    assert.strictEqual(ran(re).length, 0, `${re}: nothing is sent after the Stop`);
    const m = readMeta(id);
    assert.ok(m.stall && m.stall.cancelledAt && !m.stall.resumedAt, `${re}: still cancelled across the restart ${JSON.stringify(m.stall)}`);
    assert.strictEqual(stopNotes(m).length, 1, `${re}: still one note`);
    const msgs = (await api('GET', `/v1/chats/${id}`)).body.messages || [];
    assert.ok(!msgs.some((x) => x.type === 'system' && /resumed after the limit reset/.test(x.text || '')), `${re}: no re-run`);
  }
  assert.strictEqual(ran(QUEUED).length, 0, 'no queued message is sent');
  const page = await api('GET', `/v1/chats/${PLAIN}/transcript`);
  assert.deepStrictEqual((page.body.events || []).filter((e) => STOP_NOTE.test(e.text || '')).map((e) => e.noteId),
    [plainNoteId], 'the same note, by the same id, after the restart');
  const r = readMeta(RACE);
  if (stop.status === 409) {
    assert.strictEqual(ran(/take your time \(race\)/).length, 0, 'the Stop came first: the re-run never starts');
    assert.ok(r.stall.cancelledAt && !r.stall.resumedAt, JSON.stringify(r.stall));
    assert.strictEqual(stopNotes(r).length, 1, 'one note');
  } else {
    assert.strictEqual(stop.status, 200, `the re-run came first, and that Stop stops it as a run: ${JSON.stringify(stop)}`);
    assert.ok(r.stall.resumedAt && !r.stall.cancelledAt, JSON.stringify(r.stall));
    assert.strictEqual(stopNotes(r).length, 0, 'no second note for a run the Stop cancelled');
    await until(async () => (await api('GET', `/v1/chats/${RACE}`)).body.running === false, 45_000, 'the stopped re-run to end');
  }
  const n = ran(/take your time \(race\)/).length;
  await tick();
  await wait(1000);
  assert.strictEqual(ran(/take your time \(race\)/).length, n, 'no re-run begins after the Stop was answered');
  assert.strictEqual((await api('GET', `/v1/chats/${RACE}`)).body.running, false);
});

test('5 the race in the daemon\'s own code: a Stop landing while the reset pass reads the chat keeps the re-run from starting; a re-run already started is left to the Stop to cancel as a run; a Round closes once', async () => {
  const copy = (o) => JSON.parse(JSON.stringify(o));
  const now = Date.now();
  const store = new Map();
  const said = [];
  const started = [];
  const finished = [];
  const activeRuns = new Map();
  let gate = Promise.resolve();
  const stalled = (id, extra = {}) => store.set(id, {
    id, title: id, pending: [], ...extra,
    stall: { at: now - 60_000, window: 'session', resetsAt: now - 1000, userText: `the stalled turn (${id})`, attempts: 0 },
  });
  const { fns } = lift(['resumeStalledChats', 'rerunStalledRun', 'waitingForReset', 'stopStalledRerun'], {
    log: () => {},
    CHATS_DIR: path.join(os.tmpdir(), 'no-such-chats-dir'),
    fs: { promises: { readdir: async () => [...store.keys()] } },
    resumeLib,
    resetSeenFor: resumeLib.resetSeenFor,
    chatStallsPending: false,
    activeRuns,
    loadMeta: (id) => (store.has(id) ? copy(store.get(id)) : null),
    loadMetaAsync: (id) => { const snap = store.has(id) ? copy(store.get(id)) : null; return gate.then(() => snap); },
    updateMeta: (id, fn) => { const m = store.get(id); if (!m) return null; fn(m); return m; },
    saveMeta: (m) => { store.set(m.id, copy(m)); },
    appendMsg: (id, rec) => { said.push({ id, ...rec }); },
    startRunAnywhere: (meta, text) => {
      started.push({ id: meta.id, text });
      activeRuns.set(meta.id, { chatId: meta.id });
      return { run: {} };
    },
    giveUpOnStalledRun: () => assert.fail('nothing here gives up'),
    finishRoundRun: (meta, failure) => { finished.push({ id: meta.id, failure }); },
  });
  const ctx = { now, activeWindows: {}, resetWindows: new Map([['session', now - 1000]]) };
  const settings = { autoResume: true };
  const notesOf = (id) => said.filter((r) => r.id === id && r.type === 'system' && STOP_NOTE.test(r.text || ''));

  // (a) The pass has read the chat, still waiting, when the Stop lands.
  stalled('c1');
  let open;
  gate = new Promise((r) => { open = r; });
  const pass = fns.resumeStalledChats(settings, ctx);
  await new Promise((r) => setImmediate(r));
  assert.strictEqual(fns.stopStalledRerun('c1'), true, 'the Stop finds the chat waiting');
  open();
  await pass;
  assert.deepStrictEqual(started, [], 'no re-run begins after the Stop');
  const c1 = store.get('c1');
  assert.ok(c1.stall.cancelledAt && !c1.stall.resumedAt, JSON.stringify(c1.stall));
  assert.strictEqual(stopNotes(c1).length, 1, 'one note on the meta');
  assert.strictEqual(notesOf('c1').length, 1, 'one note in the store');
  assert.strictEqual(fns.stopStalledRerun('c1'), false, 'a second Stop finds nothing to cancel');
  assert.strictEqual(stopNotes(store.get('c1')).length, 1, 'and adds no note');

  // (b) The re-run started first: no longer a wait, so the route's run branch cancels it.
  stalled('c2');
  gate = Promise.resolve();
  await fns.resumeStalledChats(settings, ctx);
  assert.deepStrictEqual(started.map((s) => s.id), ['c2'], 'the control is re-run; the stopped chat is not');
  assert.strictEqual(fns.stopStalledRerun('c2'), false, 'a started re-run is not a wait');
  assert.ok(activeRuns.has('c2'), 'it is an active run, for the Stop to cancel');
  assert.strictEqual(notesOf('c2').length, 0, 'no re-run note beside the run\'s own cancel');

  // (c) A Round run held for the reset is closed by the Stop, once; never while a run of its own is in flight.
  stalled('r1', { roundId: 'round-1' });
  assert.strictEqual(fns.stopStalledRerun('r1'), true);
  assert.deepStrictEqual(finished.map((f) => f.id), ['r1'], 'the held Round run is filed');
  assert.match(finished[0].failure, /cancelled/);
  assert.strictEqual(fns.stopStalledRerun('r1'), false);
  stalled('r2', { roundId: 'round-2' });
  activeRuns.set('r2', { chatId: 'r2' });
  assert.strictEqual(fns.stopStalledRerun('r2'), true, 'the wait is cancelled');
  assert.deepStrictEqual(finished.map((f) => f.id), ['r1'], 'the run in flight files the Round when it settles');
  activeRuns.delete('r2');
  await fns.resumeStalledChats(settings, ctx);
  assert.deepStrictEqual(started.map((s) => s.id), ['c2'], 'no stopped chat is re-run at the reset');
});
