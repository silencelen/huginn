'use strict';
// Hostile check of the Round closing notes (finishRoundRun keeps a dropped
// message's note on meta.closingNotes; the transcript route puts a sealed
// chat's closing notes at the end of the newest page; a sealed local chat with
// no session gets its store page instead of a 409).
// FINDING = fails on the commit that brought the closing notes; GUARD = holds there.
//
//   1 FINDING  a Round run whose usage-limit re-run is abandoned: the give-up
//              drains the queue BEFORE finishRoundRun, with a store-only note,
//              so finishRoundRun finds nothing to keep and the sealed chat's
//              page never says the message was dropped.
//   2 FINDING  a since read (`offset` = the nextOffset just answered) of a
//              sealed chat hands the closing note back again: a reader that
//              appends what is new shows it once per read.
//   3 GUARD    a sealed chat with no session, read by a fresh daemon (as after a
//              restart): its store page, the note once and last, none on an
//              `until` page; an unsealed chat with no session still 409s; an
//              unknown chat id 404s with nothing of the other chat in it.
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
const R = require('../lib/rounds');
const Q = require('../lib/chatqueue');

const PORT = 14120 + (process.pid % 20);
let tmp, token, daemon, port;
let daemonOut = '';

const SEALED = crypto.randomUUID();
const OPEN = crypto.randomUUID();
const NOTE = 'A message you sent was not delivered, because this round finished. (check note 7f3)';

function writeChat(dataDir, meta, msgs) {
  const dir = path.join(dataDir, 'chats', meta.id);
  fs.mkdirSync(dir, { recursive: true });
  fs.writeFileSync(path.join(dir, 'meta.json'), JSON.stringify(meta));
  fs.writeFileSync(path.join(dir, 'messages.jsonl'), msgs.map((m) => `${JSON.stringify(m)}\n`).join(''));
}

async function api(pathname) {
  const res = await fetch(`http://127.0.0.1:${port}${pathname}`, {
    headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json' },
  });
  const text = await res.text();
  let body = null;
  try { body = JSON.parse(text); } catch { body = text; }
  return { status: res.status, body };
}

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-rnotes-'));
  for (const d of ['bin', 'data', 'state', 'claude', 'home']) fs.mkdirSync(path.join(tmp, d));
  // No run is started here; the stub only keeps any probe off a real claude.
  fs.writeFileSync(path.join(tmp, 'bin', 'claude'), '#!/bin/sh\necho "0.0.0 (stub)"\n', { mode: 0o755 });
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  // Written before the daemon starts: what an earlier daemon left on disk.
  const ts = Math.floor(Date.now() / 1000) - 600;
  writeChat(path.join(tmp, 'data'), {
    id: SEALED, title: 'nightly check', roundId: 'r-gone', sealed: true, endedAt: ts + 60,
    roundStatus: 'ok', pending: [], closingNotes: [{ ts: ts + 60, text: NOTE }],
  }, [
    { type: 'user', text: 'Look around.', ts },
    { type: 'assistant', text: 'All quiet.', ts: ts + 30 },
    { type: 'result', ok: true, ts: ts + 31 },
    { type: 'system', text: NOTE, ts: ts + 60 },
  ]);
  writeChat(path.join(tmp, 'data'), { id: OPEN, title: 'not yet', pending: [] }, []);
  port = await freePortInBlock(14120, PORT);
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
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('1 FINDING: a Round run whose usage-limit re-run is abandoned keeps the dropped message on meta.closingNotes, where its page reads it', () => {
  const ts = Math.floor(Date.now() / 1000);
  const disk = new Map();
  const msgs = [];
  const logs = [];
  const save = (m) => { disk.set(m.id, JSON.stringify(m)); };
  const load = (id) => (disk.has(id) ? JSON.parse(disk.get(id)) : null);
  const round = { id: 'r1', title: 'nightly check', notifyWhen: 'attention', runs: [], currentChatId: 'c1' };
  const meta = {
    id: 'c1', roundId: 'r1', reportTag: 'T1', roundStartedAt: ts - 60,
    stall: { at: (ts - 30) * 1000, userText: 'Look around.' }, pending: [],
  };
  const pushed = Q.pushPending(meta, 'and check the backups too', ts - 20);
  assert.ok(pushed && pushed.ok !== false, JSON.stringify(pushed));
  save(meta);
  msgs.push(
    { type: 'user', text: 'Look around.', ts: ts - 60 },
    { type: 'result', ok: false, errorText: 'the usage limit was reached', ts: ts - 30 },
  );
  const { fns } = lift(['giveUpOnStalledRun', 'finishRoundRun', 'pushRoundRun', 'droppedNote'], {
    log: (s) => { logs.push(String(s)); },
    roundsLib: R,
    drainPending: Q.drainPending,
    loadMeta: load,
    saveMeta: save,
    updateMeta: (id, fn) => { const m = load(id); if (!m) return null; fn(m); save(m); return m; },
    appendMsg: (id, rec) => { msgs.push(rec); },
    loadMsgs: () => msgs.slice(),
    loadRound: () => round,
    updateRound: (id, fn) => { fn(round); return round; },
    activeRuns: new Map(),
    fs: { rmSync: () => {} },
    chatDir: (id) => `/nonexistent/${id}`,
    deliverRoundReport: async () => {},
  }, { constants: ['MAX_RUN_HISTORY'] });

  fns.giveUpOnStalledRun('c1', 'no reset time was ever seen');
  const closed = load('c1');
  assert.equal(closed.sealed, true, `the run is closed and sealed (log: ${logs.join(' | ')})`);
  assert.equal((closed.pending || []).length, 0, 'the queue is drained');
  assert.ok(msgs.some((m) => m.type === 'system' && /not delivered/.test(m.text || '')), 'the store has a note');
  const notes = (Array.isArray(closed.closingNotes) ? closed.closingNotes : [])
    .filter((n) => /and check the backups too/.test(String(n.text || '')));
  assert.equal(notes.length, 1,
    `the dropped message is said once where the sealed chat is read: closingNotes=${JSON.stringify(closed.closingNotes)}`);
});

test('2 FINDING: a since read (offset = the nextOffset just answered) of a sealed chat does not hand its closing note back again', async () => {
  const page = await api(`/v1/chats/${SEALED}/transcript`);
  assert.equal(page.status, 200, JSON.stringify(page.body));
  assert.equal(page.body.events.filter((e) => e.text === NOTE).length, 1, JSON.stringify(page.body.events));
  const since = await api(`/v1/chats/${SEALED}/transcript?offset=${page.body.nextOffset}`);
  assert.equal(since.status, 200, JSON.stringify(since.body));
  assert.equal(since.body.events.filter((e) => e.text === NOTE).length, 0,
    `nothing is new since ${page.body.nextOffset}, yet the read answered ${JSON.stringify(since.body.events)}`);
});

test('3 GUARD: a sealed chat with no session shows its store page, the note once and last; unsealed still 409; an unknown id 404s', async () => {
  const page = await api(`/v1/chats/${SEALED}/transcript`);
  assert.equal(page.status, 200, JSON.stringify(page.body));
  const ev = page.body.events;
  assert.deepEqual(ev.map((e) => e.kind), ['user', 'assistant', 'system'], JSON.stringify(ev));
  assert.equal(ev.filter((e) => e.text === NOTE).length, 1, 'the store record is not shown beside the note');
  assert.equal(ev[ev.length - 1].text, NOTE, 'the note is the last word');
  const back = await api(`/v1/chats/${SEALED}/transcript?until=${page.body.nextOffset}`);
  assert.equal(back.status, 200, JSON.stringify(back.body));
  assert.equal(back.body.events.filter((e) => e.text === NOTE).length, 0, 'an until page carries no tail');
  const small = await api(`/v1/chats/${SEALED}/transcript?limit=1`);
  assert.equal(small.status, 200, JSON.stringify(small.body));
  assert.equal(small.body.events.filter((e) => e.text === NOTE).length, 1, 'a one-record newest page still ends on it');
  const earlier = await api(`/v1/chats/${SEALED}/transcript?until=${small.body.windowStart}&limit=1`);
  assert.equal(earlier.status, 200, JSON.stringify(earlier.body));
  assert.equal(earlier.body.events.filter((e) => e.text === NOTE).length, 0, 'the page before it has none');
  const open = await api(`/v1/chats/${OPEN}/transcript`);
  assert.equal(open.status, 409, `an unsealed chat with no session: ${JSON.stringify(open.body)}`);
  const none = await api(`/v1/chats/${crypto.randomUUID()}/transcript`);
  assert.equal(none.status, 404, JSON.stringify(none.body));
  const said = JSON.stringify(none.body);
  assert.ok(!said.includes(SEALED) && !said.includes('not delivered') && !said.includes('nightly'), said);
});
