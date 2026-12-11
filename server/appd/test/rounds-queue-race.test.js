'use strict';
// A message queued into a running Round, and dropped when that Round closes,
// must leave its note where the person reads the chat: the transcript page.
//
// routes-rounds' "refused, not swallowed" case went red on a loaded box. Its
// send landed mid-run (899 ms after the fire at CPUQuota=10%), was queued with
// a 202, and the daemon dropped it at the close and wrote the note to the
// chat's own store, messages.jsonl. The transcript page never reads that note:
// a local chat's page is Claude's transcript file plus the queue, and a remote
// chat's page leaves store notes out. So a person saw their message queued,
// then saw it disappear, with nothing in the chat saying what became of it.
//
// The gate below holds each run open until the test lets it finish, so every
// send here lands mid-run because of the gate, not because of the timing.
//
// PORT ALLOCATION: 19780 + pid%20 -> 19780-19799 (port-blocks.test.js checks
// every file's block against every other file's).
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

const PORT = 19780 + (process.pid % 20);
let tmp, token, daemon, port;
let daemonOut = '';
const wait = (ms) => new Promise((r) => setTimeout(r, ms));

/**
 * The stub claude. GATE:<name> in the prompt holds the run until the test
 * creates <gates>/<name>. UUIDRUN makes it a real-shaped run: a uuid session and
 * a Claude transcript file where the daemon looks for one. Without UUIDRUN the
 * session id is not a uuid, so the daemon stores none (routes-rounds' stub).
 * No backticks and no dollar-brace in this body: it is a template literal.
 */
const STUB = `#!/usr/bin/env node
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');
const F = String.fromCharCode(96, 96, 96);
const NL = String.fromCharCode(10);
let inp = '';
process.stdin.on('data', (c) => { inp += c; });
process.stdin.on('end', () => {
  const real = inp.includes('UUIDRUN');
  const sid = real ? crypto.randomUUID() : 'stub-' + process.pid;
  let file = null;
  const rec = (o) => {
    if (!file) return;
    const base = { sessionId: sid, uuid: crypto.randomUUID(), timestamp: new Date().toISOString() };
    fs.appendFileSync(file, JSON.stringify(Object.assign(base, o)) + NL);
  };
  if (real) {
    const dir = path.join(process.env.STUB_PROJECTS_DIR, process.env.STUB_WORKDIR.replace(/[/]/g, '-'));
    fs.mkdirSync(dir, { recursive: true });
    file = path.join(dir, sid + '.jsonl');
    rec({ type: 'user', message: { role: 'user', content: inp } });
  }
  console.log(JSON.stringify({ type: 'system', subtype: 'init', session_id: sid }));
  const gate = (inp.match(/GATE:([a-z0-9-]+)/) || [])[1];
  const finish = () => {
    const TAG = (inp.match(/THIS RUN'S TAG: ([A-Za-z0-9_-]{1,64})/) || [])[1] || '';
    const text = 'Here is what I found.' + NL + NL + F + 'huginn-report' + (TAG ? ' ' + TAG : '') + NL
      + JSON.stringify({ status: 'ok', headline: 'all quiet', items: [] }) + NL + F;
    rec({ type: 'assistant', message: { role: 'assistant', content: [{ type: 'text', text }] } });
    console.log(JSON.stringify({ type: 'assistant', message: { content: [{ type: 'text', text }] } }));
    console.log(JSON.stringify({ type: 'result', is_error: false, duration_ms: 5, num_turns: 1 }));
  };
  if (!gate) return finish();
  const until = Date.now() + 120000;
  const t = setInterval(() => {
    if (fs.existsSync(path.join(process.env.STUB_GATE_DIR, gate)) || Date.now() > until) {
      clearInterval(t);
      finish();
    }
  }, 50);
});
`;

async function api(pathname, init = {}) {
  const res = await fetch(`http://127.0.0.1:${port}${pathname}`, {
    ...init,
    headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json' },
  });
  const text = await res.text();
  let body = null;
  try { body = JSON.parse(text); } catch { body = text; }
  return { status: res.status, body };
}

async function until(what, fn, ms = 60_000) {
  const end = Date.now() + ms;
  for (;;) {
    const v = await fn();
    if (v) return v;
    if (Date.now() > end) throw new Error(`timed out waiting for ${what}`);
    await wait(100);
  }
}

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-rqrace-'));
  for (const d of ['bin', 'data', 'state', 'claude', 'home', 'gates']) fs.mkdirSync(path.join(tmp, d));
  fs.writeFileSync(path.join(tmp, 'bin', 'claude'), STUB, { mode: 0o755 });
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  port = await freePortInBlock(19780, PORT);
  daemon = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
    env: {
      ...process.env,
      PATH: `${path.join(tmp, 'bin')}:${process.env.PATH}`,
      HOME: path.join(tmp, 'home'),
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
      STUB_GATE_DIR: path.join(tmp, 'gates'),
      STUB_PROJECTS_DIR: path.join(tmp, 'claude', 'projects'),
      STUB_WORKDIR: tmp,
    },
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  daemon.stdout.on('data', (b) => { daemonOut += b; });
  daemon.stderr.on('data', (b) => { daemonOut += b; });
  await ownDaemon(daemon, () => daemonOut, port);
});

after(async () => {
  if (daemon) await stopDaemon(daemon);
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

/** A Round fired with its run held at [gate]; returns the round and chat ids. */
async function fireHeld(gate, marker) {
  const made = await api('/v1/rounds', {
    method: 'POST',
    body: JSON.stringify({
      title: `held ${gate}`,
      prompt: `Look around. GATE:${gate} ${marker}`,
      schedule: { kind: 'daily', at: '07:00', tz: 'America/Los_Angeles' },
    }),
  });
  assert.ok(made.status === 200 || made.status === 201, JSON.stringify(made.body));
  const fired = await api(`/v1/rounds/${made.body.id}/run`, { method: 'POST' });
  assert.equal(fired.status, 202, JSON.stringify(fired.body));
  return { roundId: made.body.id, chatId: fired.body.chatId };
}

/** Sends [words] into the held run, lets the run finish, waits for its record. */
async function sendThenClose({ roundId, chatId }, gate, words) {
  const sent = await api(`/v1/chats/${chatId}/messages`, { method: 'POST', body: JSON.stringify({ text: words }) });
  assert.equal(sent.status, 202, `a send into a run in flight is queued: ${JSON.stringify(sent.body)}`);
  assert.equal(sent.body.queued, true);
  fs.writeFileSync(path.join(tmp, 'gates', gate), '');
  await until('the round to record its run', async () => (await api(`/v1/rounds/${roundId}`)).body.lastRun);
}

function assertNoteShown(page, chatId, words) {
  assert.equal(page.status, 200, `the chat must be readable: ${JSON.stringify(page.body)}`);
  const events = page.body.events || [];
  assert.ok(!events.some((e) => e.queued), 'nothing still shows as queued');
  const note = events.find((e) => e.kind === 'system' && (e.text || '').includes('was not delivered'));
  assert.ok(note, `the drop must be said where the chat is read; the page held: ${events.map((e) => e.kind)}`);
  assert.ok(note.text.includes(words), 'the note quotes the message, the only copy left');
  assert.ok(note === events[events.length - 1], 'the note is the last thing in the closed chat');
  // The daemon's own store says the same: the drop itself is by design.
  const store = fs.readFileSync(path.join(tmp, 'data', 'chats', chatId, 'messages.jsonl'), 'utf8');
  assert.ok(store.includes('was not delivered'));
}

test('a message dropped when a Round closes is shown in a real-shaped chat', async () => {
  const held = await fireHeld('real', 'UUIDRUN');
  // What a person looking at the running Round sees: its transcript, live.
  await until('the run to name its session', async () =>
    (await api(`/v1/chats/${held.chatId}/transcript`)).status === 200);
  const words = 'one more place to look, please';
  const sent = await api(`/v1/chats/${held.chatId}/messages`, { method: 'POST', body: JSON.stringify({ text: words }) });
  assert.equal(sent.status, 202, JSON.stringify(sent.body));
  const queued = await api(`/v1/chats/${held.chatId}/transcript`);
  assert.ok((queued.body.events || []).some((e) => e.queued && e.text === words), 'the person sees it queued');
  fs.writeFileSync(path.join(tmp, 'gates', 'real'), '');
  await until('the round to record its run', async () => (await api(`/v1/rounds/${held.roundId}`)).body.lastRun);
  assertNoteShown(await api(`/v1/chats/${held.chatId}/transcript`), held.chatId, words);
});

test('a closed Round chat whose run named no session shows its store, note included', async () => {
  const held = await fireHeld('nosession', '');
  const words = 'a thought I had while it ran';
  await sendThenClose(held, 'nosession', words);
  assertNoteShown(await api(`/v1/chats/${held.chatId}/transcript`), held.chatId, words);
});

test('a chat that is not closed and has no session still says it has not run', async () => {
  const made = await api('/v1/chats', { method: 'POST', body: JSON.stringify({ mode: 'ask' }) });
  assert.equal(made.status, 201, JSON.stringify(made.body));
  const fresh = await api(`/v1/chats/${made.body.id}/transcript`);
  assert.equal(fresh.status, 409);
  assert.match(fresh.body.error, /has not run yet/);
  // Ran, but never named a session and is not sealed: it can run again, and a
  // page drawn from the store now would change source under a reader's offsets.
  const sent = await api(`/v1/chats/${made.body.id}/messages`, { method: 'POST', body: JSON.stringify({ text: 'hello' }) });
  assert.equal(sent.status, 202, JSON.stringify(sent.body));
  await until('the plain run to end', async () => (await api(`/v1/chats/${made.body.id}`)).body.running === false);
  const ran = await api(`/v1/chats/${made.body.id}/transcript`);
  assert.equal(ran.status, 409, JSON.stringify(ran.body));
});
