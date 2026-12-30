'use strict';
// Deleting or rewording ONE queued message, over HTTP:
//
//   POST /v1/sessions/<name>/queued/<id>/delete
//   POST /v1/sessions/<name>/queued/<id>/edit     {text}   (empty text deletes)
//   POST /v1/chats/<id>/pending/<pid>/delete|edit          (a chat's own queue)
//
// Answer `{ok, result}` with result one of deleted | edited | already_delivered
// | unknown | busy | not_editable, and for a session the fresh `ccQueue`.
//
// The pane script itself (Up, clear, retype) is driven against a fake Claude
// Code in queueedit.test.js; here the panes are stand-ins that keep every byte
// typed at them, so "nothing was typed" is a file that stayed empty.
//
// SAFETY: tmux on a private `-L` socket; data, state and Claude dirs scratch;
// every HUGINN_* variable of the calling shell dropped; no-owner-contact blanks
// the relay, the push key and the memory host. The chat's `claude` is a shim
// that sleeps.

require('./no-owner-contact'); // before any daemon is spawned
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const fs = require('node:fs');
const net = require('node:net');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');
const { untilDrawn } = require('./until-drawn');

const TMUX_SOCK = `huginn-qedit-${process.pid}`;
const PFX = `qe-${process.pid}`;
const SID = '00000000-0000-4000-8000-000000000002';
const RULE = '─'.repeat(60);
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
let tmp, shimDir, token, daemon, base, stateDir;

function freePort() {
  return new Promise((resolve, reject) => {
    const s = net.createServer();
    s.once('error', reject);
    s.listen(0, '127.0.0.1', () => { const { port } = s.address(); s.close(() => resolve(port)); });
  });
}
const tmux = (args) => execFileSync('tmux', ['-L', TMUX_SOCK, ...args], { encoding: 'utf8' });
const readOr = (f) => { try { return fs.readFileSync(f, 'utf8'); } catch { return ''; } };
async function api(pathname, init = {}) {
  const res = await fetch(base + pathname, {
    ...init,
    headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json', ...(init.headers || {}) },
  });
  let body = null;
  try { body = await res.json(); } catch { /* no body */ }
  return { status: res.status, body };
}
const post = (p, body = {}) => api(p, { method: 'POST', body: JSON.stringify(body) });
async function until(fn, ms, what) {
  const deadline = Date.now() + ms;
  while (Date.now() < deadline) {
    if (await fn()) return;
    await wait(100);
  }
  const tail = readOr(path.join(tmp, 'daemon.log')).split('\n').slice(-25).join('\n');
  throw new Error(`timed out waiting for ${what}\n--- daemon.log tail ---\n${tail}`);
}
const q = (s) => `'${String(s).replace(/'/g, "'\\''")}'`;

/** A pane that draws `frame` once and keeps every byte typed at it in `<name>.keys`. */
function staticPane(suffix, frame, marker) {
  const name = `${PFX}-${suffix}`;
  const keys = path.join(tmp, `${suffix}.keys`);
  fs.writeFileSync(path.join(tmp, `${suffix}.frame`), `${frame.join('\n')}\n`);
  tmux(['new-session', '-d', '-s', name, '-c', tmp, '-x', '100', '-y', '30',
    `sh -c 'cat ${q(path.join(tmp, `${suffix}.frame`))}; stty raw -echo; exec cat > ${q(keys)}'`]);
  untilDrawn(TMUX_SOCK, name, marker);
  return { name, keys };
}
/** fixtures/stub-dialog.js: a numbered question that a digit answers, then a composer. */
function stubPane(suffix, spec) {
  const name = `${PFX}-${suffix}`;
  const keys = path.join(tmp, `${suffix}.keys`);
  const events = path.join(tmp, `${suffix}.events`);
  tmux(['new-session', '-d', '-s', name, '-c', tmp, '-x', '100', '-y', '30',
    `env HG_STUB_SPEC=${q(JSON.stringify(spec))} HG_STUB_KEYS=${q(keys)} HG_STUB_EVENTS=${q(events)} `
    + `${q(process.execPath)} ${q(path.join(__dirname, 'fixtures', 'stub-dialog.js'))}`]);
  untilDrawn(TMUX_SOCK, name, /Enter to select/);
  return { name, keys, events };
}
const DIALOG = ['Do you want to create probe.txt?', '', '❯ 1. Yes', '  2. Yes, and do not ask again', '  3. No', '',
  'Enter to select · Esc to cancel'];
const rec = (operation, content, at = Date.now()) => JSON.stringify({
  type: 'queue-operation', operation, timestamp: new Date(at).toISOString(), sessionId: SID,
  ...(content === undefined ? {} : { content }),
});
/** A running turn with `texts` in Claude Code's own queue (a fresh transcript each time). */
let turns = 0;
function queuedTurn(name, texts) {
  const transcript = path.join(tmp, `${name}-${++turns}.jsonl`);
  const now = Date.now();
  fs.writeFileSync(transcript, [
    JSON.stringify({ type: 'user', message: { content: 'start working' } }),
    ...texts.map((t, i) => rec('enqueue', t, now - 1000 + i)),
  ].join('\n') + '\n');
  fs.writeFileSync(path.join(stateDir, name), JSON.stringify({
    state: 'running', sessionId: SID, transcript, cwd: tmp, ts: Date.now(),
  }));
  return transcript;
}
async function ccIds(name) {
  const scr = await api(`/v1/sessions/${name}/screen`);
  assert.ok(scr.body.ccQueue, `${name}: ccQueue present`);
  return scr.body.ccQueue.items;
}

let MODAL, DRAFT, HELD, CHAT_LONG_CAP;

before(async () => {
  // In memory (Linux; elsewhere the usual folder): the daemon gives a prompt a second to let go of a message, and the
  // stand-in writes that down before it does.
  tmp = fs.mkdtempSync(path.join(fs.existsSync('/dev/shm') ? '/dev/shm' : os.tmpdir(), 'appd-qedit-'));
  for (const d of ['state', 'data', 'claude', 'scratch']) fs.mkdirSync(path.join(tmp, d));
  shimDir = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-qedit-shim-'));   // on disk: a system may start nothing from memory
  stateDir = path.join(tmp, 'state');
  // A chat run that lasts long enough to queue behind, then ends.
  const shim = path.join(shimDir, 'claude');
  fs.writeFileSync(shim, '#!/bin/sh\nsleep 3\n', { mode: 0o755 });

  MODAL = staticPane('modal', DIALOG, /Enter to select/);
  DRAFT = staticPane('draft', ['● working on it', '', RULE, '❯ my own half-written thought', RULE,
    '  [x] Fable 5.2 · ctx 5%'], /half-written/);
  HELD = stubPane('held', { question: 'Do you want to create probe.txt?', options: [{ label: 'Yes' }, { label: 'No' }] });
  await wait(1100); // a state stamp must be after the session's creation second

  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  const port = await freePort();
  base = `http://127.0.0.1:${port}`;
  const env = Object.fromEntries(Object.entries(process.env).filter(([k]) => !/^(HUGINN_|TMUX)/.test(k)));
  daemon = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
    env: {
      ...env,
      PATH: `${shimDir}:${process.env.PATH}`,
      HUGINN_APPD_PORT: String(port),
      HUGINN_APPD_BIND: '127.0.0.1',
      HUGINN_USAGE_CCUSAGE: '0',
      HUGINN_APPD_DATA: path.join(tmp, 'data'),
      HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
      HUGINN_APPD_STATE_DIR: stateDir,
      HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
      HUGINN_APPD_CLAUDE_DIR: path.join(tmp, 'claude'),
      HUGINN_APPD_CLAUDE_SCRATCH: path.join(tmp, 'scratch'),
      HUGINN_APPD_WORKDIR: tmp,
      HUGINN_APPD_STARTUP_GRACE_MS: '0',
      HUGINN_APPD_QUEUE_EDIT_WAIT_MS: '1500',
      HUGINN_CLAUDE_BIN: shim,
    },
    stdio: ['ignore', fs.openSync(path.join(tmp, 'daemon.log'), 'a'), fs.openSync(path.join(tmp, 'daemon.log'), 'a')],
  });
  for (let i = 0; i < 300; i++) {
    try { if ((await api('/v1/ping')).status === 200) break; } catch { /* not up */ }
    await wait(100);
  }
  CHAT_LONG_CAP = 100_000;
});

after(async () => {
  try { tmux(['kill-server']); } catch { /* none left */ }
  if (daemon && daemon.exitCode === null) {
    const gone = new Promise((r) => daemon.once('exit', r));
    daemon.kill('SIGTERM');
    await Promise.race([gone, wait(5_000)]);
  }
  for (const d of [tmp, shimDir]) if (d) fs.rmSync(d, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

// ---- Claude Code's own queue: what holds the job, and what is refused ------------

test('a dialog on screen: the edit job waits, gives up with busy, and nothing is typed', async () => {
  queuedTurn(MODAL.name, ['please also do this']);
  const [item] = await ccIds(MODAL.name);
  assert.equal(item.editable, true);
  const r = await post(`/v1/sessions/${MODAL.name}/queued/${item.id}/delete`);
  assert.equal(r.status, 200);
  assert.equal(r.body.ok, false);
  assert.equal(r.body.result, 'busy');
  assert.equal(r.body.blockedBy, 'modal');
  assert.ok(r.body.ccQueue && r.body.ccQueue.items.length === 1, 'the fresh queue rides on the answer');
  await wait(300);
  assert.equal(readOr(MODAL.keys), '', 'not one byte reached the pane');
  const typing = await api(`/v1/sessions/${MODAL.name}/typing`);
  assert.equal(typing.body.queued, 0, 'the job that gave up is not left waiting in the send queue');
});

test('a draft in the prompt: the job waits and gives up with busy; the draft is never touched', async () => {
  queuedTurn(DRAFT.name, ['please also do this']);
  const [item] = await ccIds(DRAFT.name);
  const r = await post(`/v1/sessions/${DRAFT.name}/queued/${item.id}/edit`, { text: 'reworded' });
  assert.equal(r.body.ok, false);
  assert.equal(r.body.result, 'busy');
  assert.equal(r.body.blockedBy, 'draft');
  await wait(300);
  assert.equal(readOr(DRAFT.keys), '', 'no C-u, no Up, no text');
});

test('a system item is never on the wire and is not_editable; an id nobody has seen is unknown; nothing typed', async () => {
  const note = '<task-notification>\n<task-id>t1</task-id>\n</task-notification>';
  const file = queuedTurn(MODAL.name, [note, 'typed one']);
  const items = await ccIds(MODAL.name);
  assert.deepEqual(items.map((i) => i.text), ['typed one'], 'the harness item is not a queued message (appd 3.29)');
  // Its id as lib/ccqueue.js makes it: no client has it from the wire, and one
  // that sends it anyway is told it is not a message of theirs.
  const r = fs.readFileSync(file, 'utf8').split('\n').filter(Boolean).map((l) => JSON.parse(l)).find((o) => o.content === note);
  const sysId = crypto.createHash('sha256').update(`${r.sessionId}\0${r.timestamp}\0${note}`).digest('hex').slice(0, 12);
  const a = await post(`/v1/sessions/${MODAL.name}/queued/${sysId}/delete`);
  assert.deepEqual([a.status, a.body.ok, a.body.result], [200, false, 'not_editable']);
  const b = await post(`/v1/sessions/${MODAL.name}/queued/ffffffffffff/delete`);
  assert.deepEqual([b.status, b.body.ok, b.body.result], [200, false, 'unknown']);
  assert.equal(readOr(MODAL.keys), '');
});

test('edit: a body without text is a 400, text over the send cap is a 413; a bad id or session is a 404', async () => {
  queuedTurn(MODAL.name, ['typed one']);
  const [item] = await ccIds(MODAL.name);
  const none = await post(`/v1/sessions/${MODAL.name}/queued/${item.id}/edit`, {});
  assert.equal(none.status, 400);
  const big = await post(`/v1/sessions/${MODAL.name}/queued/${item.id}/edit`, { text: 'x'.repeat(100_001) });
  assert.equal(big.status, 413);
  assert.equal(readOr(MODAL.keys), '');
  assert.equal((await post(`/v1/sessions/${MODAL.name}/queued/not-an-id/delete`)).status, 404);
  assert.equal((await post(`/v1/sessions/${PFX}-nobody/queued/ffffffffffff/delete`)).status, 404);
});

// ---- held by appd: removed or replaced in place --------------------------------

test('a held message that is taken out twice: the second answer is unknown, never gone', async () => {
  const sent = await post(`/v1/sessions/${HELD.name}/keys`, { text: 'taken out twice', keys: ['Enter'] });
  assert.equal(sent.body.delivered, false, JSON.stringify(sent.body));
  const out = () => post(`/v1/sessions/${HELD.name}/queued/${sent.body.sendId}/delete`);
  assert.equal((await out()).body.result, 'deleted');
  // What an app hears that asks again because the first answer got lost.
  assert.deepEqual([(await out()).body.result, (await api(`/v1/sessions/${HELD.name}/typing`)).body.queued], ['unknown', 0]);
});

test('a message held by appd behind a dialog: edit replaces it, delete removes it, empty text deletes', async () => {
  const send = (text) => post(`/v1/sessions/${HELD.name}/keys`, { text, keys: ['Enter'] });
  const a = await send('first message as typed');
  assert.equal(a.status, 200, JSON.stringify(a.body));
  assert.equal(a.body.delivered, false);
  assert.equal(a.body.blockedBy, 'modal');
  assert.match(a.body.sendId, /^[0-9a-f]{12}$/, 'the send answer names the entry');
  const b = await send('this one goes');
  const c = await send('and this one too');

  const e = await post(`/v1/sessions/${HELD.name}/queued/${a.body.sendId}/edit`, { text: 'second wording' });
  assert.deepEqual([e.status, e.body.ok, e.body.result], [200, true, 'edited']);
  const d = await post(`/v1/sessions/${HELD.name}/queued/${b.body.sendId}/delete`);
  assert.deepEqual([d.body.ok, d.body.result], [true, 'deleted']);
  const z = await post(`/v1/sessions/${HELD.name}/queued/${c.body.sendId}/edit`, { text: '' });
  assert.deepEqual([z.body.ok, z.body.result], [true, 'deleted']);
  assert.equal((await api(`/v1/sessions/${HELD.name}/typing`)).body.queued, 1);
  assert.equal(readOr(HELD.keys), '', 'nothing typed while held');

  // The dialog is answered; the one survivor goes in, as edited.
  tmux(['send-keys', '-t', `=${HELD.name}:`, '1']);
  await until(() => readOr(HELD.keys).includes('second wording'), 20_000, 'the edited message to be typed');
  const typed = readOr(HELD.keys);
  assert.ok(!typed.includes('first message as typed'), 'the old wording never went in');
  assert.ok(!typed.includes('this one goes') && !typed.includes('and this one too'), 'the deleted ones never went in');
  await until(async () => (await api(`/v1/sessions/${HELD.name}/typing`)).body.queued === 0, 20_000, 'the queue to empty');
  const late = await post(`/v1/sessions/${HELD.name}/queued/${a.body.sendId}/edit`, { text: 'too late' });
  assert.deepEqual([late.body.ok, late.body.result], [false, 'already_delivered']);
});

// ---- a chat's pending queue ------------------------------------------------------

test('chat pending: edit and delete by id while the run is busy; a delivered id is already_delivered', async () => {
  const made = await post('/v1/chats', { title: 'queue edit' });
  assert.equal(made.status, 201, JSON.stringify(made.body));
  const id = made.body.id;
  const first = await post(`/v1/chats/${id}/messages`, { text: 'start the run' });
  assert.ok([200, 202].includes(first.status), JSON.stringify(first.body));
  const p2 = await post(`/v1/chats/${id}/messages`, { text: 'queued two' });
  const p3 = await post(`/v1/chats/${id}/messages`, { text: 'queued three' });
  assert.equal(p2.status, 202, JSON.stringify(p2.body));
  assert.match(p2.body.pendingId, /^[0-9a-f]{12}$/);
  assert.notEqual(p2.body.pendingId, p3.body.pendingId);

  const big = await post(`/v1/chats/${id}/pending/${p2.body.pendingId}/edit`, { text: 'x'.repeat(CHAT_LONG_CAP + 1) });
  assert.equal(big.status, 413);
  const e = await post(`/v1/chats/${id}/pending/${p2.body.pendingId}/edit`, { text: 'queued two, reworded' });
  assert.deepEqual([e.status, e.body.ok, e.body.result], [200, true, 'edited']);
  const d = await post(`/v1/chats/${id}/pending/${p3.body.pendingId}/delete`);
  assert.deepEqual([d.body.ok, d.body.result], [true, 'deleted']);
  const u = await post(`/v1/chats/${id}/pending/ffffffffffff/delete`);
  assert.deepEqual([u.body.ok, u.body.result], [false, 'unknown']);

  const metaFile = path.join(tmp, 'data', 'chats', id, 'meta.json');
  const pending = JSON.parse(readOr(metaFile)).pending;
  assert.deepEqual(pending.map((x) => [x.id, x.text]), [[p2.body.pendingId, 'queued two, reworded']]);

  // The run ends and the queue is delivered; the id is spent.
  await until(() => {
    const m = JSON.parse(readOr(metaFile) || '{}');
    return Array.isArray(m.pendingDelivered) && m.pendingDelivered.includes(p2.body.pendingId);
  }, 20_000, 'the queue to drain');
  const late = await post(`/v1/chats/${id}/pending/${p2.body.pendingId}/edit`, { text: 'too late' });
  assert.deepEqual([late.body.ok, late.body.result], [false, 'already_delivered']);
  const gone = await post(`/v1/chats/${id}/pending/${p3.body.pendingId}/delete`);
  assert.deepEqual([gone.body.ok, gone.body.result], [false, 'unknown'], 'a deleted id is not one that was delivered');
});

// ---- end to end through the pane: a stand-in Claude Code with a queue ----------

test('Claude Code\'s own queue, end to end: delete one, then edit another by its id from before', async () => {
  const name = `${PFX}-cc`;
  const transcript = path.join(tmp, 'cc.jsonl');
  const submitted = path.join(tmp, 'cc.submitted');
  const note = '<task-notification>\n<task-id>t9</task-id>\n</task-notification>';
  fs.writeFileSync(transcript, `${JSON.stringify({ type: 'user', message: { content: 'start working' } })}\n`);
  tmux(['new-session', '-d', '-s', name, '-c', tmp, '-x', '100', '-y', '30',
    `env HG_CCQ_TRANSCRIPT=${q(transcript)} HG_CCQ_LOG=${q(submitted)} `
    + `HG_CCQ_QUEUED=${q(JSON.stringify(['one', note, 'two\nwith a second line', 'three']))} `
    + `${q(process.execPath)} ${q(path.join(__dirname, 'fixtures', 'fake-cc-queue.js'))}`]);
  untilDrawn(TMUX_SOCK, name, /Press up to edit queued messages/);
  await wait(1100);
  fs.writeFileSync(path.join(stateDir, name), JSON.stringify({
    state: 'running', sessionId: SID, transcript, cwd: tmp, ts: Date.now(),
  }));
  const items = await ccIds(name);
  // The notification is queued too, but it is the harness's: not on the wire (appd 3.29).
  assert.deepEqual(items.map((i) => i.text), ['one', 'two\nwith a second line', 'three']);
  const [one, two, three] = items;
  assert.ok(two.editable && three.editable);
  const lines = () => readOr(submitted).split('\n').filter(Boolean).map((l) => JSON.parse(l));

  const del = await post(`/v1/sessions/${name}/queued/${two.id}/delete`);
  assert.deepEqual([del.status, del.body.ok, del.body.result], [200, true, 'deleted'], JSON.stringify(del.body));
  assert.deepEqual(lines(), ['one', 'three'], 'the survivors typed back, one message each, in order');
  assert.ok(del.body.ccQueue, 'the fresh queue rides on the answer');
  assert.deepEqual(del.body.ccQueue.items.map((i) => i.text), ['one', 'three']);

  // The old id of `three` — retyped, so it has a new one now — still finds it.
  const ed = await post(`/v1/sessions/${name}/queued/${three.id}/edit`, { text: 'three, reworded' });
  assert.deepEqual([ed.body.ok, ed.body.result], [true, 'edited'], JSON.stringify(ed.body));
  assert.deepEqual(lines(), ['one', 'three', 'one', 'three, reworded']);
  assert.deepEqual(ed.body.ccQueue.items.map((i) => i.text), ['one', 'three, reworded']);
  assert.ok(!lines().includes('INTERRUPTED'), 'never an Escape');
  // `one`'s first id went back into the input with Up: it is not a delivered message.
  const stale = await post(`/v1/sessions/${name}/queued/${one.id}/delete`);
  assert.ok(['deleted', 'unknown'].includes(stale.body.result), JSON.stringify(stale.body));
});
