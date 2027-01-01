'use strict';
// A chat's message has a name of its sender's (`mid`), and whoever had no answer to it asks by that whether the chat has it: against a real daemon with a
// stand-in for Claude Code.
//
// SAFETY: no real `claude`, no login, no real session: the stand-in is first on the PATH, HOME and every folder are the test's own, on a port of its own.

require('./no-owner-contact'); // before any daemon is spawned
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn } = require('node:child_process');
const fs = require('node:fs');
const http = require('node:http');
const net = require('node:net');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');
const zlib = require('node:zlib');

const { freePortInBlock, ownDaemon } = require('./daemon-port');
const { midOf, noteMid, gotMid, MIDS_MAX } = require('../lib/chatqueue');
require('./retry-fetch');
const { stopDaemon } = require('./stop-daemon');

let PORT = 29600 + (process.pid % 20);

/** Answers what it is asked, once nothing holds it. */
const CLAUDE = `#!/usr/bin/env node
const fs = require('node:fs'); const path = require('node:path'); const crypto = require('node:crypto');
const tmp = process.env.HG_NAMES_TMP; const argv = process.argv.slice(2);
if (argv[0] === '--version') { console.log('2.1.355 (Claude Code)'); process.exit(0); }
let text = ''; process.stdin.on('data', (d) => { text += d; });
process.stdin.on('end', async () => {
  fs.appendFileSync(path.join(tmp, 'runs'), JSON.stringify(text) + '\\n');
  const session_id = argv.includes('--resume') ? argv[argv.indexOf('--resume') + 1] : crypto.randomUUID();
  const say = (o) => process.stdout.write(JSON.stringify({ ...o, session_id }) + '\\n');
  const record = (o) => fs.appendFileSync(path.join(tmp, 'claude', 'projects', 'p', session_id + '.jsonl'), JSON.stringify({ ...o, sessionId: session_id, timestamp: new Date().toISOString() }) + '\\n');
  say({ type: 'system', subtype: 'init' }); record({ type: 'user', message: { role: 'user', content: text } });
  for (const by = Date.now() + 30_000; fs.existsSync(path.join(tmp, 'hold')) && Date.now() < by;) await new Promise((r) => setTimeout(r, 30));
  const message = { model: 'claude-opus-5-6', role: 'assistant', content: [{ type: 'text', text: 'Done.' }] };
  record({ type: 'assistant', message }); say({ type: 'assistant', message });
  say({ type: 'result', subtype: 'success', is_error: false, duration_ms: 5, num_turns: 1, result: 'Done.' });
});
`;

let tmp, token, daemon;
const at = (...p) => path.join(tmp, ...p);
const readOr = (f, or = '') => { try { return fs.readFileSync(f, 'utf8'); } catch { return or; } };
const wait = (ms) => new Promise((r) => { setTimeout(r, ms); });
const name = () => crypto.randomBytes(12).toString('hex');
async function until(what, fn, ms = 45_000) {
  for (const by = Date.now() + ms; ;) {
    const v = await fn();
    if (v) return v;
    if (Date.now() > by) throw new Error(`timed out waiting for ${what}\n${readOr(at('daemon.log')).slice(-2500)}`);
    await wait(40);
  }
}
async function api(method, pathname, body) {
  const res = await fetch(`http://127.0.0.1:${PORT}${pathname}`, {
    method, headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json' }, body: body === undefined ? undefined : JSON.stringify(body),
  });
  const text = await res.text();
  let parsed = text;
  try { parsed = JSON.parse(text); } catch { /* an event stream */ }
  return { code: res.status, body: parsed };
}
const newChat = async () => (await api('POST', '/v1/chats', { mode: 'ask' })).body.id;
const send = (id, text, mid, query = '') => api('POST', `/v1/chats/${id}/messages${query}`, { text, ...(mid ? { mid } : {}) });
const chat = async (id, mid) => (await api('GET', `/v1/chats/${id}${mid === undefined ? '' : `?mid=${encodeURIComponent(mid)}`}`)).body;
/** What is said of the message [mid]: true, false, or that nobody knows. */
const got = async (id, mid) => { const c = await chat(id, mid); assert.ok(c.id, JSON.stringify(c)); return 'got' in c ? c.got : 'not known'; };
const idle = (id) => until('the chat to be done', async () => { const c = (await api('GET', '/v1/chats')).body.chats.find((x) => x.id === id); return !c.running && !c.pending; });
const metaOf = (id) => JSON.parse(readOr(at('data', 'chats', id, 'meta.json')));
const hold = () => fs.writeFileSync(at('hold'), '');
const goOn = () => fs.rmSync(at('hold'), { force: true });

/** The daemon, which is sure of its names so long after it has started. */
async function starts(sure) {
  const logFd = fs.openSync(at('daemon.log'), 'a');
  PORT = await freePortInBlock(29600, PORT, 20);
  daemon = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
    env: {
      ...process.env, PATH: `${at('bin')}:${process.env.PATH}`, HOME: at('home'), HG_NAMES_TMP: tmp, HUGINN_APPD_MIDS_SURE_MS: String(sure),
      HUGINN_APPD_PORT: String(PORT), HUGINN_APPD_BIND: '127.0.0.1', HUGINN_USAGE_CCUSAGE: '0', HUGINN_APPD_DATA: at('data'), HUGINN_APPD_TOKEN_FILE: at('token'),
      HUGINN_APPD_STATE_DIR: at('state'), HUGINN_APPD_CLAUDE_DIR: at('claude'), HUGINN_APPD_WORKDIR: tmp,
      HUGINN_APPD_TMUX_SOCKET: `huginn-names-${process.pid}`, HUGINN_APPD_TELEGRAM_SCRIPT: '',
    },
    stdio: ['ignore', logFd, logFd],
  });
  daemon.on('error', (e) => { throw e; });
  await ownDaemon(daemon, () => readOr(at('daemon.log')), PORT);
}

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-names-'));
  for (const d of ['bin', 'data', 'state', 'home', 'claude/projects/p']) fs.mkdirSync(at(d), { recursive: true });
  fs.writeFileSync(at('bin', 'claude'), CLAUDE, { mode: 0o755 });
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(at('token'), token, { mode: 0o600 });
  // Nobody can say anything of a chat without names for as long as these tests take. See the last one.
  await starts(3_600_000);
});
after(async () => {
  if (daemon) await stopDaemon(daemon);
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('what is a name, and how many are kept', () => {
  for (const no of [undefined, null, '', 'short', 'a'.repeat(65), 'with a space', 'up/../down', 12345678, ['0123456789ab'], { length: 12 }]) assert.equal(midOf(no), null, JSON.stringify(no));
  for (const yes of [name(), crypto.randomUUID()]) assert.equal(midOf(yes), yes);
  const meta = {};
  noteMid(meta, null);
  assert.deepEqual([meta, gotMid(meta, 'm-0000000'), gotMid(meta, null)], [{}, null, null], 'nothing is written down yet, so nobody can say');
  for (let i = 0; i < MIDS_MAX + 5; i++) noteMid(meta, `m-${1_000_000 + i}`);
  assert.deepEqual([meta.mids.length, gotMid(meta, 'm-1000004'), gotMid(meta, 'm-1000005'), gotMid(meta, `m-${1_000_000 + MIDS_MAX + 4}`)], [MIDS_MAX, false, true, true]);
});

test('a chat says of a message by its name whether it has it, at work or not', async () => {
  const id = await newChat();
  const [first, second, other] = [name(), name(), name()];
  assert.equal(await got(id, name()), 'not known', 'of a chat that no message with a name ever came to');
  assert.equal((await send(id, 'go on', first)).code, 202);
  assert.deepEqual([await got(id, first), await got(id, name())], [true, false]);
  await idle(id);

  hold();
  assert.match((await api('POST', `/v1/chats/${id}/messages`, { text: 'go on', mid: second })).body.running ? 'runs' : 'not', /runs/);
  assert.equal(await got(id, name()), false, 'the same words were said twice, and this one is none of them');
  const waits = await send(id, 'go on', other);
  assert.deepEqual([waits.code, waits.body.queued, await got(id, other)], [202, true, true]);
  await api('POST', `/v1/chats/${id}/cancel`, {});
  goOn();
  await until('it to stop', async () => !(await chat(id)).running);
  assert.equal(await got(id, other), false, 'it was dropped as somebody stopped the chat, and Claude never had it: its words go back to whoever wrote them');
  for (const mid of ['', 'short', 'with a space']) assert.equal(await got(id, mid), 'not known', mid);
  assert.equal(await got(id), 'not known', 'and nobody asked');
  assert.deepEqual(metaOf(id).mids, [first, second]);
});

test('what waited and is dropped with a Stop is in the chat to its last word', async () => {
  const id = await newChat(); await send(id, 'begin', name()); await idle(id); hold();
  await send(id, 'go on', name());
  const words = Array.from({ length: 60 }, (_, i) => `${'  '.repeat(i % 3)}Tree ${i} wants water today.`).join('\n');
  const mid = name();
  assert.equal((await send(id, words, mid)).body.queued, true);
  assert.equal(await got(id, mid), true);
  await api('POST', `/v1/chats/${id}/cancel`, {}); goOn();
  await until('it to stop', async () => !(await chat(id)).running);
  const { events } = (await api('GET', `/v1/chats/${id}/transcript`)).body;
  assert.ok(events.some((e) => e.kind === 'system' && e.text.includes(words)), JSON.stringify(events).slice(0, 2_000));
  const row = (await api('GET', '/v1/chats')).body.chats.find((c) => c.id === id);
  assert.ok(!JSON.stringify(row).includes('Tree 41'), 'and it is not in the list, which is read all the time');
});

const runs = (words) => readOr(at('runs')).split('\n').filter((l) => l && JSON.parse(l) === words).length;
test('a message that has come runs once, however often it is sent', async () => {
  const id = await newChat(); const [mid, waiting] = [name(), name()]; hold();
  const both = await Promise.all([send(id, 'once is enough', mid), send(id, 'once is enough', mid)]);
  assert.deepEqual(both.map((r) => r.code).sort(), [202, 409]);
  assert.equal(both.find((r) => r.code === 409).body.got, true);
  assert.deepEqual([(await send(id, 'and this waits', waiting)).code, (await send(id, 'and this waits', waiting, '?stream=1')).code, (await chat(id)).pending], [202, 409, 1]);
  goOn(); await idle(id);
  assert.deepEqual([(await send(id, 'and this waits', waiting)).code, runs('once is enough'), runs('and this waits')], [409, 1, 1]);
});

// Part of it is on its way still when its sender gives up, asks, and puts the words back into the box: they were there, and their run at work as well.
test('one that comes after its sender was told that it is not there is not taken', async () => {
  for (const named of [true, false]) {
    const id = await newChat(); await send(id, 'begin', named ? name() : null); await idle(id);
    const mid = name(); const words = `${named} ${'water the plums '.repeat(200)}`.trim(); const body = JSON.stringify({ text: words, mid });
    const s = net.connect(PORT, '127.0.0.1'); let answer = '';
    s.on('data', (d) => { answer += d; }); s.on('error', () => {});
    s.write(`POST /v1/chats/${id}/messages HTTP/1.1\r\nHost: x\r\nAuthorization: Bearer ${token}\r\nContent-Type: application/json\r\nContent-Length: ${Buffer.byteLength(body)}\r\n\r\n${body.slice(0, 1200)}`);
    await wait(200);
    assert.equal(await got(id, mid), named ? false : 'not known');
    s.write(body.slice(1200));
    await until('an answer', () => answer.includes('\r\n\r\n'));
    s.destroy();
    assert.match(answer, /^HTTP\/1\.1 409 /);
    assert.deepEqual([await got(id, mid), (await chat(id)).running, runs(words)], [named ? false : 'not known', false, 0]);
    assert.equal((await send(id, words, name())).code, 202, 'sent again it is another one');
    await idle(id);
  }
});

test('one that is refused is not there', async () => {
  const id = await newChat(); const first = name(); hold();
  await send(id, 'begin', first);
  for (let i = 0; i < 20; i++) assert.equal((await send(id, `wait ${i}`, name())).code, 202);
  const over = name();
  assert.deepEqual([(await send(id, 'one too many', over)).code, await got(id, over)], [429, false]);
  const long = name();
  assert.deepEqual([(await send(id, 'x'.repeat(100_001), long)).code, await got(id, long)], [400, false]);
  await api('POST', `/v1/chats/${id}/cancel`, {}); goOn();
  await until('it to stop', async () => !(await chat(id)).running);
});

test('the names are in no answer', async () => {
  const id = await newChat(); await send(id, 'hello', name()); await idle(id);
  assert.equal(metaOf(id).mids.length, 1);
  const answers = [await chat(id), await chat(id, name()), (await api('GET', '/v1/chats')).body.chats.find((c) => c.id === id), (await api('PATCH', `/v1/chats/${id}`, { title: 'Budget' })).body];
  for (const a of answers) assert.deepEqual([a.id, 'mids' in a], [id, false]);
  assert.equal(metaOf(id).mids.length, 1, 'and they are still written down');
});

test('a message that came without an answer is there by its name', async () => {
  for (const query of ['', '?stream=1']) {
    const id = await newChat(); const mid = name();
    await new Promise((done) => {
      const req = http.request({ host: '127.0.0.1', port: PORT, method: 'POST', path: `/v1/chats/${id}/messages${query}`, headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json' } });
      req.on('error', () => {}); req.on('close', done);
      req.end(JSON.stringify({ text: 'plums', mid }), () => { setTimeout(() => req.destroy(), 5); });
    });
    await until('the daemon to have it', async () => metaOf(id).mids);
    assert.equal(await got(id, mid), true, query);
    await idle(id);
  }
});

// Its conversation is unpacked first, which takes as long as it is big. The link breaks meanwhile, and "not there" would put the words into the box again.
test('one that is still being taken is waited for', async (t) => {
  const sid = crypto.randomUUID(); const ts = Math.floor(Date.now() / 1000) - 3600;
  const line = (o) => `${JSON.stringify({ ...o, sessionId: sid, timestamp: new Date((ts - 60) * 1000).toISOString() })}\n`;
  const rows = [line({ type: 'user', message: { role: 'user', content: 'go on' } })];
  for (let i = 0; i < 40_000; i++) rows.push(line({ type: 'assistant', message: { role: 'assistant', model: 'claude-opus-5-6', content: [{ type: 'text', text: `${i} ${'a long answer '.repeat(80)}` }] } }));
  const packed = at('claude', 'projects', 'p', `${sid}.jsonl.gz`);
  const id = crypto.randomUUID(); const [before_, mid] = [name(), name()];
  const whole = zlib.gzipSync(rows.join(''), { level: 1 });
  let answered;
  /** A message for the chat [to] of [session], whose conversation is being unpacked by now: what it is unpacked into stands beside it from the first moment on. */
  const goes = async (to, session, words, called) => {
    answered = false;
    const sent = send(to, words, called).then((r) => { answered = true; return r; });
    while (!answered && !fs.readdirSync(path.dirname(packed)).some((f) => f.includes(session) && f !== `${session}.jsonl.gz`)) await wait(1);
    return { sent, when: answered ? 'unpacked sooner than it could be asked for' : 'asked for while it was being unpacked' };
  };
  const begins = (words, called) => {
    fs.rmSync(packed.slice(0, -3), { force: true }); fs.writeFileSync(packed, whole);
    fs.mkdirSync(at('data', 'chats', id), { recursive: true });
    fs.writeFileSync(at('data', 'chats', id, 'meta.json'), JSON.stringify({ id, title: 'packed', mode: 'ask', createdAt: ts, updatedAt: ts, claudeSessionId: sid, turns: 1, finishedRuns: 1, pending: [], mids: [before_] }));
    return goes(id, sid, words, called);
  };
  hold();
  const { sent, when } = await begins('go on', mid);
  t.diagnostic(when);
  const waited = await chat(id, mid);
  assert.deepEqual([waited.got, waited.running], [true, true], when);
  assert.equal((await sent).code, 202);
  goOn(); await idle(id);

  /** Somebody asks for the message [words], and is gone after [ms]. Then they are [back], and ask once more. What is said of it is what becomes of it, each time. */
  const leaves = async (words, ms, back) => {
    const called = name();
    const { sent: goes_ } = await begins(words, called);
    await new Promise((done) => {
      const req = http.request({ host: '127.0.0.1', port: PORT, path: `/v1/chats/${id}?mid=${called}`, headers: { authorization: `Bearer ${token}` } });
      req.on('error', () => {}); req.on('close', done); req.end(); setTimeout(() => req.destroy(), ms);
    });
    const sooner = answered;
    const said = back ? [await got(id, called)] : [];
    const { code } = await goes_;
    await idle(id);
    const takes = code === 202;
    assert.deepEqual([code, [...said, await got(id, called)], runs(words)], [takes ? 202 : 409, [...said.map(() => takes), takes], takes ? 1 : 0], words);
    return { takes, sooner };
  };
  // Where the disk stands still just then, it is unpacked before the daemon sees them go, or refused before they are back: not time after time.
  // Whoever asks and does not wait for the answer has given up, and has the words in the box again.
  const gone = [];
  while (gone.length < 4 && !gone.some((g) => !g.takes)) gone.push(await leaves(`and this, too ${gone.length}`, 40));
  t.diagnostic(`left before it was unpacked: ${gone.filter((g) => !g.sooner).length} of ${gone.length}`);
  assert.ok(gone.some((g) => !g.takes || g.sooner), 'nothing is sent for who has gone');

  // A link that broke again, and whoever it was asks once more: that one waits for what becomes of it.
  const back = [];
  while (back.length < 4 && !back.some((g) => g.takes)) back.push(await leaves(`and once more ${back.length}`, 20, true));
  assert.ok(back.some((g) => g.takes), 'who is back in time is waited for');

  // One that cannot be unpacked takes nothing.
  const bad = crypto.randomUUID(); const sid2 = crypto.randomUUID(); const lost = name();
  fs.writeFileSync(at('claude', 'projects', 'p', `${sid2}.jsonl.gz`), whole.subarray(0, 50_000));
  fs.mkdirSync(at('data', 'chats', bad), { recursive: true });
  fs.writeFileSync(at('data', 'chats', bad, 'meta.json'), JSON.stringify({ id: bad, title: 'damaged', mode: 'ask', createdAt: ts, updatedAt: ts, claudeSessionId: sid2, turns: 1, finishedRuns: 1, pending: [], mids: [before_] }));
  const no = await goes(bad, sid2, 'go on', lost);
  const [said, answer] = [await got(bad, lost), await no.sent];
  assert.deepEqual([answer.code, said, await got(bad, lost)], [500, false, false], JSON.stringify(answer.body));
});

// Its sender asks within seconds. What came to the version before this one, which wrote no names down, nobody asks for any more.
test('a daemon that has been there for a while knows of a chat without any name as well', async () => {
  const id = await newChat(); await send(id, 'said long ago'); await idle(id);
  const named = await newChat(); const mid = name(); await send(named, 'plums', mid); await idle(named);
  assert.equal(await got(id, name()), 'not known');
  await stopDaemon(daemon); await starts(1);
  assert.deepEqual([await got(id, name()), await got(await newChat(), name()), await got(named, mid), await got(id), await got(id, 'short')], [false, false, true, 'not known', 'not known']);
});
