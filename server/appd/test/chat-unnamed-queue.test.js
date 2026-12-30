'use strict';
// A chat's first message is at work and Claude Code has not named its session yet: there is no transcript to read. What is sent now waits
// in the server's queue, and a Stop drops it with a note, as in any chat. Both were nowhere to be read: the page answered 409 until a
// session had its name, and for good when the run was stopped before that. Asked with `X-Huginn-Chat-Record: 1`, the page is the server's
// own record of the chat until there is a transcript.
//
// The stand-in for claude names its session when the test lets it, never by the clock.
//
// SAFETY: a scratch daemon on a free port, a private tmux socket, scratch HUGINN_APPD_* dirs, ccusage off. Never the real ~/.claude.
require('./no-owner-contact');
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

const PORT = 28340 + (process.pid % 20);
let tmp, token, daemon, port;
let said = '';

// NAME:<gate> in a message: the session has no name before <gates>/<gate> is there. END:<gate>: the answer comes when that is there.
// BARE: it is named and has no transcript yet. DIES: it ends with an error and without a name.
const STUB = `#!/usr/bin/env node
if (process.argv[2] === '--version') { console.log('0.0.0 (stub)'); process.exit(0); }
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');
let inp = '';
process.stdin.on('data', (c) => { inp += c; });
process.stdin.on('end', async () => {
  fs.appendFileSync(path.join(process.env.STUB_DIR, 'runs'), JSON.stringify(inp) + String.fromCharCode(10));
  const gate = async (word) => {
    const name = (inp.match(new RegExp(word + ':([a-z0-9-]+)')) || [])[1];
    while (name && !fs.existsSync(path.join(process.env.STUB_DIR, 'gates', name))) await new Promise((r) => setTimeout(r, 20));
  };
  await gate('NAME');
  if (inp.includes('DIES')) { console.error('no such model'); process.exit(1); }
  const at = process.argv.indexOf('--resume');
  const sid = at > 0 ? process.argv[at + 1] : crypto.randomUUID();
  const file = path.join(process.env.STUB_DIR, 'claude', 'projects', 'p', sid + '.jsonl');
  const rec = (o) => fs.appendFileSync(file, JSON.stringify({ sessionId: sid, uuid: crypto.randomUUID(), timestamp: new Date().toISOString(), ...o }) + String.fromCharCode(10));
  const say = (o) => console.log(JSON.stringify(o));
  if (!inp.includes('BARE')) rec({ type: 'user', message: { role: 'user', content: inp } });
  say({ type: 'system', subtype: 'init', session_id: sid });
  await gate('END');
  const message = { role: 'assistant', content: [{ type: 'text', text: 'done' }] };
  rec({ type: 'assistant', message });
  say({ type: 'assistant', message });
  say({ type: 'result', is_error: false, duration_ms: 5, num_turns: 1 });
});
`;

async function api(pathname, { headers, ...init } = {}) {
  const res = await fetch(`http://127.0.0.1:${port}${pathname}`, { ...init, headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json', ...headers } });
  return { status: res.status, body: await res.json() };
}
const post = (pathname, body = {}) => api(pathname, { method: 'POST', body: JSON.stringify(body) });

async function until(what, fn) {
  const end = Date.now() + 60_000;
  for (;;) {
    const v = await fn();
    if (v) return v;
    if (Date.now() > end) throw new Error(`never: ${what}\n${said.slice(-2000)}`);
    await new Promise((r) => { setTimeout(r, 50); });
  }
}

const open = (gate) => fs.writeFileSync(path.join(tmp, 'gates', gate), '');
const runs = () => fs.readFileSync(path.join(tmp, 'runs'), 'utf8').split('\n').filter(Boolean).map((l) => JSON.parse(l));
/** The page as an app that knows of it asks for it, and as one from before does. */
const page = (id, more = '') => api(`/v1/chats/${id}/transcript?limit=400${more}`, { headers: { 'x-huginn-chat-record': '1' } });
const older = (id, more = '') => api(`/v1/chats/${id}/transcript?limit=400${more}`);
const chat = async (id) => (await api(`/v1/chats/${id}`)).body;
const words = (p) => {
  assert.strictEqual(p.status, 200, JSON.stringify(p.body));
  assert.deepStrictEqual(p.body.events.map((e) => e.seq), p.body.events.map((_, i) => i + 1), 'numbered as they stand');
  return p.body.events.map((e) => `${e.kind}${e.queued ? ' (waits)' : ''}: ${e.text}`);
};

/** A chat whose first message is at work. */
async function begun(first) {
  const made = await post('/v1/chats', { mode: 'ask' });
  assert.strictEqual(made.status, 201, JSON.stringify(made.body));
  const n = runs().length;
  assert.strictEqual((await post(`/v1/chats/${made.body.id}/messages`, { text: first })).status, 202);
  await until('the run', () => runs().slice(n).includes(first));
  return made.body.id;
}
async function send(id, text) {
  const r = await post(`/v1/chats/${id}/messages`, { text });
  assert.deepStrictEqual([r.status, r.body.queued], [202, true], JSON.stringify(r.body));
  return r.body.pendingId;
}
const ended = (id) => until('the end of the run', async () => (await chat(id)).running === false);

async function start() {
  said = '';
  port = await freePortInBlock(28340, PORT);
  daemon = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
    env: {
      ...process.env,
      PATH: `${path.join(tmp, 'bin')}:${process.env.PATH}`,
      HOME: path.join(tmp, 'home'),
      STUB_DIR: tmp,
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
  daemon.stdout.on('data', (b) => { said += b; });
  daemon.stderr.on('data', (b) => { said += b; });
  await ownDaemon(daemon, () => said, port);
}

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-unnamed-'));
  for (const d of ['bin', 'data', 'state', 'claude/projects/p', 'home', 'gates']) fs.mkdirSync(path.join(tmp, d), { recursive: true });
  fs.writeFileSync(path.join(tmp, 'bin', 'claude'), STUB, { mode: 0o755 });
  fs.writeFileSync(path.join(tmp, 'runs'), '');
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  await start();
});

after(async () => {
  if (daemon) await stopDaemon(daemon);
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('what waits is seen before the session has its name, can be reworded and taken back, and is sent', async () => {
  const id = await begun('pears NAME:a END:a2');
  const one = await send(id, 'apples');
  const two = await send(id, 'plums');
  const p = await page(id);
  assert.deepStrictEqual(words(p), ['user: pears NAME:a END:a2', 'user (waits): apples', 'user (waits): plums']);
  assert.deepStrictEqual(p.body.events.slice(1).map((e) => e.pendingId), [one, two]);
  assert.deepStrictEqual([p.body.running, p.body.pending], [true, 2]);

  assert.strictEqual((await post(`/v1/chats/${id}/pending/${one}/edit`, { text: 'red apples' })).body.result, 'edited');
  assert.strictEqual((await post(`/v1/chats/${id}/pending/${two}/delete`)).body.result, 'deleted');
  assert.deepStrictEqual(words(await page(id)), ['user: pears NAME:a END:a2', 'user (waits): red apples']);

  open('a');
  await until('the name', async () => (await chat(id)).claudeSessionId);
  assert.deepStrictEqual(words(await page(id)), ['user: pears NAME:a END:a2', 'user (waits): red apples'], 'from the transcript now');
  open('a2');
  await until('both answers', async () => (await chat(id)).turns === 2);
  assert.deepStrictEqual(words(await page(id)), ['user: pears NAME:a END:a2', 'assistant: done', 'user: red apples', 'assistant: done']);
});

test('what waits when it is stopped before its name says that it was not sent, and goes on saying it', async () => {
  const id = await begun('pears NAME:never');
  await send(id, 'apples');
  assert.strictEqual((await post(`/v1/chats/${id}/cancel`)).status, 200);
  await ended(id);
  const stopped = words(await page(id));
  assert.strictEqual(stopped.length, 3, stopped.join('\n'));
  assert.strictEqual(stopped[0], 'user: pears NAME:never');
  assert.ok(stopped.includes('system: cancelled'), stopped.join('\n'));
  const note = stopped.find((w) => w.includes('was not delivered'));
  assert.ok(note && note.includes('“apples”') && note.includes('Send it again'), stopped.join('\n'));
  assert.ok(!runs().includes('apples'), 'and it was not sent');

  assert.strictEqual((await post(`/v1/chats/${id}/messages`, { text: 'plums' })).status, 202);
  await until('the answer', async () => (await chat(id)).turns === 1);
  const on = words(await page(id));
  assert.ok(on.includes(note) && on.includes('user: plums'), on.join('\n'));
});

test('two sent at once and a Stop pressed twice: both are named, once', async () => {
  const id = await begun('pears NAME:never');
  await Promise.all([send(id, 'apples'), send(id, 'plums')]);
  assert.deepStrictEqual(words(await page(id)).slice(1).sort(), ['user (waits): apples', 'user (waits): plums']);
  await Promise.all([post(`/v1/chats/${id}/cancel`), post(`/v1/chats/${id}/cancel`)]);
  await ended(id);
  const notes = words(await page(id)).filter((w) => w.includes('not delivered'));
  assert.deepStrictEqual([notes.length, notes[0].includes('“apples”'), notes[0].includes('“plums”')], [1, true, true], notes.join('\n'));
});

test('a run that is stopped with a name and without a transcript has its words, too', async () => {
  const id = await begun('pears BARE END:never');
  await until('the name', async () => (await chat(id)).claudeSessionId);
  await send(id, 'apples');
  assert.deepStrictEqual(words(await page(id)), ['user: pears BARE END:never', 'user (waits): apples']);
  assert.strictEqual((await post(`/v1/chats/${id}/cancel`)).status, 200);
  await ended(id);
  const stopped = words(await page(id));
  assert.ok(stopped.includes('user: pears BARE END:never') && stopped.some((w) => w.includes('was not delivered') && w.includes('apples')), stopped.join('\n'));
});

test('one that ends by itself without a name says why, and what waited is sent', async () => {
  const id = await begun('pears NAME:c DIES');
  await send(id, 'apples NAME:c2');
  open('c');
  await until('the next run', () => runs().includes('apples NAME:c2'));
  const p = words(await page(id));
  assert.deepStrictEqual([p[0], p.length, p[2]], ['user: pears NAME:c DIES', 3, 'user: apples NAME:c2'], p.join('\n'));
  assert.match(p[1], /^system: .*no such model/s);
  open('c2');
  await until('the answer', async () => (await chat(id)).turns === 1);
});

test('nothing changes for a chat nobody wrote in, for an app that does not ask, and for a reader who goes by offsets', async () => {
  const made = await post('/v1/chats', { mode: 'ask' });
  const none = await page(made.body.id);
  assert.deepStrictEqual([none.status, none.body.error], [409, 'chat has not run yet']);
  const id = await begun('pears NAME:never');
  await send(id, 'apples');
  const old = await older(id);
  assert.deepStrictEqual([old.status, old.body.error], [409, 'chat has not run yet']);
  const p = await page(id);
  // The next page is the transcript's, whose places are others: whoever goes on from this one begins at its start.
  assert.deepStrictEqual([p.status, p.body.nextOffset, p.body.windowStart, p.body.truncated], [200, 0, 0, false]);
  for (const at of ['&offset=0', '&offset=2', '&until=1']) assert.strictEqual((await page(id, at)).status, 409, at);
  assert.strictEqual((await post(`/v1/chats/${id}/cancel`)).status, 200);
  await ended(id);
});

test('a restart in the middle loses neither', async () => {
  const id = await begun('pears NAME:never');
  await send(id, 'apples NAME:e');
  await stopDaemon(daemon);
  await start();
  await until('what waited', () => runs().includes('apples NAME:e'));
  const p = words(await page(id));
  assert.deepStrictEqual([p[0], p[p.length - 1]], ['user: pears NAME:never', 'user: apples NAME:e'], p.join('\n'));
  open('e');
  await until('the answer', async () => (await chat(id)).turns === 1);
});
