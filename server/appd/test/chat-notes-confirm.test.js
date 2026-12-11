'use strict';
// Confirming check of the chat notes: a dropped queued message is said on the
// chat's page (a note kept on the meta, with a stable noteId, only on the
// newest read); a Stop with no run answers 409 and empties a queue with a note.
// FINDING = fails on the commit that brought the chat notes; GUARD = holds there,
// except GUARD 2, restated after that commit: it kept the queue on a Stop with no
// run, so GUARD 2 is red there by design.
//
//   1 GUARD    a Stop during a plain chat's run: the queued message is dropped
//              and said exactly once on the newest page, after what the run had
//              said, with the same noteId on a second read and none on a since
//              read; nothing is left queued and no new run takes the message.
//   2 GUARD    a Stop with no run is a 409 that empties a queue with one note
//              quoting it; with nothing queued it is a 409 that changes nothing.
//   3 FINDING  a plain chat's drop note older than its newest page's first event
//              is on NO page: the newest page skips it as "history above", and an
//              `until` page (the history above) never carries a note.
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
const Q = require('../lib/chatqueue');

const PORT = 21460 + (process.pid % 20);
let tmp, token, daemon, port;
let daemonOut = '';

const LOCAL = crypto.randomUUID(); // a plain local chat the stub runs
const IDLE = crypto.randomUUID(); // a plain chat with a queued message and no run
const LONG = crypto.randomUUID(); // a plain chat that went on long after a drop
const NOTE = 'A message you sent was not delivered, because the run was cancelled. (confirm note 3c1)';

function writeChat(dataDir, meta, msgs) {
  const dir = path.join(dataDir, 'chats', meta.id);
  fs.mkdirSync(dir, { recursive: true });
  fs.writeFileSync(path.join(dir, 'meta.json'), JSON.stringify(meta));
  fs.writeFileSync(path.join(dir, 'messages.jsonl'), msgs.map((m) => `${JSON.stringify(m)}\n`).join(''));
}

const readMeta = (id) => JSON.parse(fs.readFileSync(path.join(tmp, 'data', 'chats', id, 'meta.json'), 'utf8'));
const notesOf = (events) => (events || []).filter((e) => e.noteId != null);
const stubPid = () => {
  try { return Number(fs.readFileSync(path.join(tmp, 'stub.pid'), 'utf8')) || null; } catch { return null; }
};
const alive = (pid) => { try { process.kill(pid, 0); return true; } catch { return false; } };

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

async function waitFor(what, fn, ms = 30000) {
  const end = Date.now() + ms;
  for (;;) {
    let v = null;
    try { v = await fn(); } catch { v = null; }
    if (v) return v;
    if (Date.now() > end) assert.fail(`timed out waiting for ${what}\n${daemonOut.slice(-1500)}`);
    await new Promise((r) => setTimeout(r, 100));
  }
}

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-cnotes-'));
  for (const d of ['bin', 'data', 'state', 'claude', 'home']) fs.mkdirSync(path.join(tmp, d));
  // The stub run: names a session, writes its transcript where the chat page
  // reads it, then works for a minute (long enough to be stopped).
  const stubJs = path.join(tmp, 'bin', 'claude-stub.js');
  fs.writeFileSync(stubJs, [
    "const fs = require('fs'); const path = require('path'); const crypto = require('crypto');",
    "if (process.argv.includes('--version')) { console.log('0.0.0 (stub)'); process.exit(0); }",
    "const at = process.argv.indexOf('--session-id');",
    "const sid = at > 0 ? process.argv[at + 1] : crypto.randomUUID();",
    `fs.writeFileSync(${JSON.stringify(path.join(tmp, 'stub.pid'))}, String(process.pid));`,
    `const dir = ${JSON.stringify(path.join(tmp, 'claude', 'projects', '-scratch'))};`,
    'fs.mkdirSync(dir, { recursive: true });',
    "const rec = { type: 'user', message: { role: 'user', content: 'first' }, timestamp: new Date(Date.now() - 5000).toISOString(), sessionId: sid, uuid: crypto.randomUUID() };",
    "fs.writeFileSync(path.join(dir, sid + '.jsonl'), JSON.stringify(rec) + '\\n');",
    "console.log(JSON.stringify({ type: 'system', subtype: 'init', session_id: sid }));",
    'setTimeout(() => process.exit(0), 60000);',
  ].join('\n'));
  fs.writeFileSync(path.join(tmp, 'bin', 'claude'),
    `#!/bin/sh\nexec ${JSON.stringify(process.execPath)} ${JSON.stringify(stubJs)} "$@"\n`, { mode: 0o755 });
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  const data = path.join(tmp, 'data');
  const ts = Math.floor(Date.now() / 1000) - 3600;
  writeChat(data, { id: LOCAL, title: 'plain chat', pending: [] }, []);
  const idle = { id: IDLE, title: 'idle chat', host: 'device-a', pending: [] };
  const pushed = Q.pushPending(idle, 'keep me queued', ts + 20);
  assert.ok(pushed && pushed.ok !== false, JSON.stringify(pushed));
  writeChat(data, idle, [
    { type: 'user', text: 'hello', ts },
    { type: 'assistant', text: 'hi', ts: ts + 10 },
  ]);
  // A Stop's note at ts + 1000, then four hundred more events: more than the
  // newest page (400) holds, so the note is older than that page's first event.
  const later = [];
  for (let i = 0; i < 400; i += 1) {
    later.push({ type: i % 2 ? 'assistant' : 'user', text: `later ${i}`, ts: ts + 2000 + i });
  }
  writeChat(data, {
    id: LONG, title: 'long chat', host: 'device-a', pending: [],
    closingNotes: [{ id: `n${ts + 1000}-0`, ts: ts + 1000, text: NOTE }],
  }, [
    { type: 'user', text: 'one', ts: ts + 900 },
    { type: 'assistant', text: 'two', ts: ts + 910 },
    ...later,
  ]);
  port = await freePortInBlock(21460, PORT);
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
    },
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  daemon.stdout.on('data', (b) => { daemonOut += b; });
  daemon.stderr.on('data', (b) => { daemonOut += b; });
  await ownDaemon(daemon, () => daemonOut, port);
});

after(async () => {
  if (daemon) await stopDaemon(daemon);
  const pid = tmp ? stubPid() : null;
  if (pid && alive(pid)) { try { process.kill(pid); } catch { /* gone */ } }
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('1 GUARD: a Stop during a plain chat run drops the queued message and says so once, on the newest page only', async () => {
  const sent = await api('POST', `/v1/chats/${LOCAL}/messages`, { text: 'first' });
  assert.ok(sent.status < 300, JSON.stringify(sent));
  await waitFor('the run to name its session', () => readMeta(LOCAL).claudeSessionId && stubPid());
  const queued = await api('POST', `/v1/chats/${LOCAL}/messages`, { text: 'second, sent while the run works' });
  assert.ok(queued.status < 300 && queued.body && queued.body.queued, JSON.stringify(queued));
  assert.strictEqual((readMeta(LOCAL).pending || []).length, 1, 'queued behind the run');
  const stop = await api('POST', `/v1/chats/${LOCAL}/cancel`);
  assert.strictEqual(stop.status, 200, JSON.stringify(stop));
  // Settled: the stopped run is gone and the chat is idle, so settleRun's own
  // cancel drop has had its turn too.
  await waitFor('the stopped run to settle', () => !alive(stubPid()) && !readMeta(LOCAL).running);
  await new Promise((r) => setTimeout(r, 300));
  const page = await api('GET', `/v1/chats/${LOCAL}/transcript`);
  assert.strictEqual(page.status, 200, JSON.stringify(page));
  const events = page.body.events || [];
  const shape = JSON.stringify(events.map((e) => [e.seq, e.kind, e.ts, e.noteId || null, !!e.queued]));
  const notes = notesOf(events);
  assert.strictEqual(notes.length, 1, `one note: ${shape}`);
  assert.match(notes[0].text, /not delivered, because the run was cancelled/);
  assert.match(notes[0].text, /second, sent while the run works/);
  assert.ok(!events.some((e) => e.queued), `nothing left queued: ${shape}`);
  assert.strictEqual(page.body.pending, 0);
  const said = events.findIndex((e) => e.kind === 'user');
  if (said !== -1) assert.ok(events.indexOf(notes[0]) > said, `the note follows what was said before it: ${shape}`);
  const again = await api('GET', `/v1/chats/${LOCAL}/transcript`);
  assert.deepStrictEqual(notesOf(again.body.events).map((e) => e.noteId), [notes[0].noteId], 'the same note on a second read');
  if (page.body.nextOffset != null) {
    const since = await api('GET', `/v1/chats/${LOCAL}/transcript?offset=${page.body.nextOffset}`);
    assert.strictEqual(since.status, 200, JSON.stringify(since));
    assert.strictEqual(notesOf(since.body.events).length, 0, 'a since read adds no note');
  }
  // A Stop still stops: the message is not kept, and no new run took it.
  const m = readMeta(LOCAL);
  assert.strictEqual((m.pending || []).length, 0);
  assert.ok(!m.running, 'no run started after the Stop');
  assert.strictEqual((m.closingNotes || []).length, 1, JSON.stringify(m.closingNotes));
});

test('2 GUARD: a Stop with no run is a 409 that empties a queue with one note, and changes nothing with no queue', async () => {
  assert.strictEqual((readMeta(IDLE).pending || []).length, 1, 'precondition: one queued message');
  const stop = await api('POST', `/v1/chats/${IDLE}/cancel`);
  assert.strictEqual(stop.status, 409, JSON.stringify(stop));
  const m = readMeta(IDLE);
  assert.strictEqual((m.pending || []).length, 0, 'the queue is emptied');
  assert.strictEqual((m.closingNotes || []).length, 1, `one note: ${JSON.stringify(m.closingNotes)}`);
  const page = await api('GET', `/v1/chats/${IDLE}/transcript`);
  assert.strictEqual(page.status, 200, JSON.stringify(page));
  const events = page.body.events || [];
  assert.ok(!events.some((e) => e.queued), `nothing left queued: ${JSON.stringify(events)}`);
  const notes = notesOf(events);
  assert.strictEqual(notes.length, 1, JSON.stringify(events));
  assert.match(notes[0].text, /not delivered/);
  assert.match(notes[0].text, /keep me queued/);
  // No run and nothing queued: a 409 that changes nothing and adds no note.
  const was = readMeta(IDLE);
  const again = await api('POST', `/v1/chats/${IDLE}/cancel`);
  assert.strictEqual(again.status, 409, JSON.stringify(again));
  assert.deepStrictEqual(readMeta(IDLE), was, 'queue and meta unchanged');
  const reread = await api('GET', `/v1/chats/${IDLE}/transcript`);
  assert.deepStrictEqual(notesOf(reread.body.events).map((e) => e.noteId), [notes[0].noteId], 'no new note');
});

test("3 FINDING: a plain chat's drop note older than its newest page is said on some page", async () => {
  const newest = await api('GET', `/v1/chats/${LONG}/transcript`);
  assert.strictEqual(newest.status, 200, JSON.stringify(newest).slice(0, 400));
  const top = Number.isFinite(newest.body.windowStart) ? newest.body.windowStart : 2;
  const above = await api('GET', `/v1/chats/${LONG}/transcript?until=${top}`);
  assert.strictEqual(above.status, 200, JSON.stringify(above).slice(0, 400));
  const onNewest = (newest.body.events || []).filter((e) => /confirm note 3c1/.test(e.text || '')).length;
  const onAbove = (above.body.events || []).filter((e) => /confirm note 3c1/.test(e.text || '')).length;
  assert.strictEqual(onNewest + onAbove, 1,
    `the drop is said once across the pages: newest ${onNewest} (${(newest.body.events || []).length} events from ${top}), above ${onAbove} (${(above.body.events || []).length} events)`);
});
