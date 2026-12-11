'use strict';
// Second confirming check of the chat notes: a Stop with no run on a Round chat
// that is held for a usage-limit reset, and where a chat's notes sit on its pages
// across reads, a small page, offsets, `until` and a daemon restart.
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

const PORT = 22740 + (process.pid % 20);
let tmp, token, daemon, port;
let daemonOut = '';

const ROUND = crypto.randomUUID(); // a Round chat held for a reset: two messages queued, no run
const LONG = crypto.randomUUID(); // a chat with one note above its newest page and one inside it
const T0 = Math.floor(Date.now() / 1000) - 7200;
const OLD_ID = `n${T0 + 1000}-0`;
const MID_TS = T0 + 2100;
const MID_ID = `n${MID_TS}-1`;
const QUOTED = /queued one \(confirm2\)/;

function writeChat(dataDir, meta, msgs) {
  const dir = path.join(dataDir, 'chats', meta.id);
  fs.mkdirSync(dir, { recursive: true });
  fs.writeFileSync(path.join(dir, 'meta.json'), JSON.stringify(meta));
  fs.writeFileSync(path.join(dir, 'messages.jsonl'), msgs.map((m) => `${JSON.stringify(m)}\n`).join(''));
}

const readMeta = (id) => JSON.parse(fs.readFileSync(path.join(tmp, 'data', 'chats', id, 'meta.json'), 'utf8'));
const notesOf = (events) => (events || []).filter((e) => e.noteId != null);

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

async function startDaemon() {
  daemonOut = '';
  port = await freePortInBlock(22740, PORT);
  const d = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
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
  daemon = d;
  d.stdout.on('data', (b) => { daemonOut += b; });
  d.stderr.on('data', (b) => { daemonOut += b; });
  await ownDaemon(d, () => daemonOut, port);
}

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-cnotes2-'));
  for (const d of ['bin', 'data', 'state', 'claude', 'home']) fs.mkdirSync(path.join(tmp, d));
  // Nothing in this file may start a run: a claude that only answers --version.
  fs.writeFileSync(path.join(tmp, 'bin', 'claude'), '#!/bin/sh\necho "0.0.0 (stub)"\nexit 0\n', { mode: 0o755 });
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  const data = path.join(tmp, 'data');
  // Held for a reset that is hours away: no run, and the re-run is not due.
  const round = {
    id: ROUND, title: 'a scheduled run', host: 'device-a', roundId: 'confirm2-round', pending: [],
    stall: { at: (T0 + 40) * 1000, why: 'waiting for the reset', resetsAt: Date.now() + 6 * 3600 * 1000, userText: 'the stalled turn', attempts: 1 },
  };
  for (const [i, text] of ['queued one (confirm2)', 'queued two (confirm2)'].entries()) {
    const pushed = Q.pushPending(round, text, T0 + 20 + i);
    assert.ok(pushed && pushed.ok !== false, JSON.stringify(pushed));
  }
  writeChat(data, round, [
    { type: 'user', text: 'run the round', ts: T0 },
    { type: 'assistant', text: 'working on it', ts: T0 + 10 },
  ]);
  const later = [];
  for (let i = 0; i < 400; i += 1) {
    later.push({ type: i % 2 ? 'assistant' : 'user', text: `later ${i}`, ts: T0 + 2000 + i });
  }
  writeChat(data, {
    id: LONG, title: 'long chat', host: 'device-a', pending: [],
    closingNotes: [
      { id: OLD_ID, ts: T0 + 1000, text: 'A message you sent was not delivered. (confirm2 old note)' },
      { id: MID_ID, ts: MID_TS, text: 'A message you sent was not delivered. (confirm2 mid note)' },
    ],
  }, [
    { type: 'user', text: 'one', ts: T0 + 900 },
    { type: 'assistant', text: 'two', ts: T0 + 910 },
    ...later,
  ]);
  await startDaemon();
});

after(async () => {
  if (daemon) await stopDaemon(daemon);
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('1 GUARD: a Stop with no run on a Round chat held for a reset empties its queue with one note, and never calls a dropped message delivered', async () => {
  const was = readMeta(ROUND);
  assert.strictEqual((was.pending || []).length, 2, 'precondition: two queued messages');
  const ids = was.pending.map((p) => p.id);
  const stop = await api('POST', `/v1/chats/${ROUND}/cancel`);
  assert.strictEqual(stop.status, 409, JSON.stringify(stop));
  const m = readMeta(ROUND);
  assert.strictEqual((m.pending || []).length, 0, 'the queue is emptied');
  const quoting = (m.closingNotes || []).filter((n) => QUOTED.test(n.text));
  assert.strictEqual(quoting.length, 1, `one note: ${JSON.stringify(m.closingNotes)}`);
  assert.match(quoting[0].text, /not delivered/);
  assert.match(quoting[0].text, /queued two \(confirm2\)/);
  assert.ok(!m.running, 'no run started');
  for (const id of ids) {
    const del = await api('POST', `/v1/chats/${ROUND}/pending/${id}/delete`);
    const result = del.body && del.body.result;
    assert.ok(result !== 'already_delivered' && result !== 'deleted', `a dropped message is neither delivered nor still queued: ${JSON.stringify(del)}`);
  }
  const notes = JSON.stringify(readMeta(ROUND).closingNotes);
  const again = await api('POST', `/v1/chats/${ROUND}/cancel`);
  assert.strictEqual(again.status, 409, JSON.stringify(again));
  assert.strictEqual(JSON.stringify(readMeta(ROUND).closingNotes), notes, 'a second Stop adds no note');
  const page = await api('GET', `/v1/chats/${ROUND}/transcript`);
  assert.strictEqual(page.status, 200, JSON.stringify(page).slice(0, 400));
  const events = page.body.events || [];
  assert.ok(!events.some((e) => e.queued), `nothing left queued: ${JSON.stringify(events)}`);
  assert.strictEqual(events.filter((e) => QUOTED.test(e.text || '')).length, 1, JSON.stringify(events));
  assert.strictEqual(page.body.pending, 0);
});

function checkNewest(page, label) {
  assert.strictEqual(page.status, 200, `${label}: ${JSON.stringify(page).slice(0, 400)}`);
  const events = page.body.events || [];
  const shape = JSON.stringify(events.slice(0, 3).map((e) => [e.seq, e.kind, e.ts, e.noteId || null]));
  assert.deepStrictEqual(notesOf(events).map((e) => e.noteId), [OLD_ID, MID_ID], `${label}: each note once ${shape}`);
  assert.strictEqual(events[0].noteId, OLD_ID, `${label}: the note older than the page opens it ${shape}`);
  const k = events.findIndex((e) => e.noteId === MID_ID);
  assert.ok(k > 0 && k < events.length - 1, `${label}: the mid note at ${k} of ${events.length}`);
  assert.ok(events[k - 1].ts <= MID_TS && events[k + 1].ts > MID_TS, `${label}: the mid note sits at its time`);
  return page.body;
}

test('2 GUARD: each note once on the newest page, at its place, across reads, a small page, offsets, until and a restart; the restart quotes no Round queue again', async () => {
  const first = checkNewest(await api('GET', `/v1/chats/${LONG}/transcript`), 'newest');
  checkNewest(await api('GET', `/v1/chats/${LONG}/transcript`), 'newest again');
  const small = await api('GET', `/v1/chats/${LONG}/transcript?limit=50`);
  assert.strictEqual(small.status, 200, JSON.stringify(small).slice(0, 400));
  const se = small.body.events || [];
  assert.deepStrictEqual(notesOf(se).map((e) => se.indexOf(e)), [0, 1], 'both notes open a page newer than them');
  assert.deepStrictEqual(notesOf(se).map((e) => e.noteId), [OLD_ID, MID_ID]);
  const top = Number.isFinite(first.windowStart) ? first.windowStart : 2;
  const above = await api('GET', `/v1/chats/${LONG}/transcript?until=${top}`);
  assert.strictEqual(above.status, 200, JSON.stringify(above).slice(0, 400));
  assert.ok((above.body.events || []).length > 0, 'the history above is there');
  assert.strictEqual(notesOf(above.body.events).length, 0, 'an until page carries none');
  for (const off of [0, first.nextOffset]) {
    if (off == null) continue;
    const since = await api('GET', `/v1/chats/${LONG}/transcript?offset=${off}`);
    assert.strictEqual(since.status, 200, JSON.stringify(since).slice(0, 400));
    assert.strictEqual(notesOf(since.body.events).length, 0, `an offset=${off} read carries none`);
  }
  await stopDaemon(daemon);
  daemon = null;
  await startDaemon();
  checkNewest(await api('GET', `/v1/chats/${LONG}/transcript`), 'after a restart');
  const r = readMeta(ROUND);
  assert.strictEqual((r.pending || []).length, 0, 'the queue stays empty');
  assert.strictEqual((r.closingNotes || []).filter((n) => QUOTED.test(n.text)).length, 1, JSON.stringify(r.closingNotes));
  assert.ok(!r.running, 'no run started by the restart');
  const rp = await api('GET', `/v1/chats/${ROUND}/transcript`);
  assert.strictEqual((rp.body.events || []).filter((e) => QUOTED.test(e.text || '')).length, 1, JSON.stringify(rp.body).slice(0, 600));
});
