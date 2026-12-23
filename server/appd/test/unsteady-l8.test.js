'use strict';

// A RED UNDER LOAD THAT WAS THE PRODUCT'S, REPRODUCED ON PURPOSE (2026-12-11).
//
// push-retire.test.js went red on a loaded box: it saw push.json without the
// dead token and read clients.json that same moment, and clients.json was not
// there yet. The cause was the daemon's, not the test's: a retirement saved
// push.json synchronously and the phone's row (clients.json) off the loop
// (lib/statefile.js), so the token left first and the row only when the async
// write landed, on a congested disk seconds later. A crash, an OOM kill or a
// power cut in between keeps a row that can never be retired: the only thing
// that drops it is a dead-token verdict, and no token is left to get one for.
//
// Here the clients.json save is made slow on purpose (a preloaded shim holds
// its rename), so the order shows on any box: the tokens leave push.json only
// once clients.json is on disk without their rows, and when that save does not
// land in time the token stays for the next verdict, which then retires both.

const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');

require('./no-owner-contact'); // before any daemon is spawned
require('./tmux-cleanup');
require('./retry-fetch');
const { freePortInBlock, ownDaemon } = require('./daemon-port');
const { stopDaemon } = require('./stop-daemon');

// PORT ALLOCATION: see the table in push-retire.test.js; this file owns
// 19580-19599 (19580 + pid%20, moved within the block by freePortInBlock).
let PORT = 19580 + (process.pid % 20);
const TMUX_SOCK = `huginn-l8-${process.pid}`;
const INSTALL = `l8-inst-${process.pid}`;
const TOKEN_STR = `l8-tok-${process.pid}`;
const INSTALL2 = `l8-inst2-${process.pid}`;
const TOKEN2 = `l8-tok2-${process.pid}`;

let tmp, token, daemon;
let out = '';

/** The `claude` a Round runs: one report, nothing else. */
const STUB = `#!/usr/bin/env node
const F = String.fromCharCode(96, 96, 96);
const NL = String.fromCharCode(10);
let inp = '';
process.stdin.on('data', (c) => { inp += c; });
process.stdin.on('end', () => {
  const TAG = (inp.match(/THIS RUN'S TAG: ([A-Za-z0-9_-]{1,64})/) || [])[1] || '';
  const FENCE = F + 'huginn-report' + (TAG ? ' ' + TAG : '');
  const body = JSON.stringify({ status: 'ok', headline: 'nothing to report', goalMet: true, items: [] });
  console.log(JSON.stringify({ type: 'system', subtype: 'init', session_id: 'stub-' + process.pid }));
  console.log(JSON.stringify({ type: 'assistant', message: { content: [{ type: 'text',
    text: 'Here is what I found.' + NL + NL + FENCE + NL + body + NL + F }] } }));
  console.log(JSON.stringify({ type: 'result', is_error: false, duration_ms: 5, num_turns: 1 }));
});
`;

/**
 * Preloaded into the daemon. FCM answers UNREGISTERED for every token (the
 * verdict a retirement hangs off). The rename that lands clients.json waits as
 * many ms as the file L8_DELAY says, read at each save. Each landing of either
 * file is noted, in order, in L8_TIMES.
 */
const SHIM = `'use strict';
const fs = require('node:fs');
const real = globalThis.fetch;
globalThis.fetch = async (input, init) => {
  const url = String(input && input.url ? input.url : input);
  const json = (status, obj) => new Response(JSON.stringify(obj), {
    status, headers: { 'content-type': 'application/json' },
  });
  if (url.includes('oauth2.googleapis.com')) return json(200, { access_token: 'stub-access', expires_in: 3600 });
  if (url.includes('fcm.googleapis.com')) {
    return json(404, { error: { status: 'NOT_FOUND', message: 'requested entity was not found',
      details: [{ errorCode: 'UNREGISTERED' }] } });
  }
  return real(input, init);
};
const note = (what) => { try { fs.appendFileSync(process.env.L8_TIMES, Date.now() + ' ' + what + '\\n'); } catch {} };
const rename = fs.promises.rename;
fs.promises.rename = async function (from, to) {
  if (String(to).endsWith('push.json')) { const r = await rename.call(this, from, to); note('push.json on disk'); return r; }
  if (!String(to).endsWith('clients.json')) return rename.call(this, from, to);
  let ms = 0;
  try { ms = Number(fs.readFileSync(process.env.L8_DELAY, 'utf8')) || 0; } catch {}
  note('clients.json save begins');
  if (ms) await new Promise((r) => setTimeout(r, ms));
  const r = await rename.call(this, from, to);
  note('clients.json on disk');
  return r;
};
const renameSync = fs.renameSync;
fs.renameSync = function (from, to) {
  const r = renameSync.call(this, from, to);
  if (String(to).endsWith('push.json')) note('push.json on disk');
  return r;
};
`;

const wait = (ms) => new Promise((r) => setTimeout(r, ms));
async function api(pathname, init = {}) {
  const res = await fetch(`http://127.0.0.1:${PORT}${pathname}`, {
    ...init,
    headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json', ...(init.headers || {}) },
  });
  let body = null;
  try { body = await res.json(); } catch { /* no body */ }
  return { status: res.status, body };
}
function readState(name) {
  try { return JSON.parse(fs.readFileSync(path.join(tmp, 'data', name), 'utf8')); } catch { return null; }
}
const setDelay = (ms) => fs.writeFileSync(path.join(tmp, 'delay'), String(ms));
/** What the shim noted, oldest first: "<ms> <what>". */
function times() {
  try { return fs.readFileSync(path.join(tmp, 'times.log'), 'utf8').trim().split('\n').filter(Boolean); } catch { return []; }
}
async function until(fn, ms, step = 20) {
  const end = Date.now() + ms;
  while (Date.now() < end) { if (fn()) return true; await wait(step); }
  return false;
}
const has = (obj, s) => !!obj && JSON.stringify(obj).includes(s);

/** A phone: a push registration and a check-in, the two rows a dead token joins. */
async function enrol(install, tok) {
  const reg = await api('/v1/push/register', {
    method: 'POST', body: JSON.stringify({ installId: install, token: tok, model: 'Pixel 9' }),
  });
  assert.equal(reg.status, 200, JSON.stringify(reg.body));
  await api('/v1/watch', { headers: { 'x-huginn-client': install, 'x-huginn-notify': '1' } });
  const listed = await api('/v1/clients');
  assert.ok(listed.body.clients.some((c) => c.id === install), 'the panel lists the phone');
}
/** A Round whose report is pushed: the shortest honest path to a send. */
async function fireRound() {
  const round = (await api('/v1/rounds', {
    method: 'POST',
    body: JSON.stringify({
      title: 'retire me', prompt: 'Check things.',
      schedule: { kind: 'weekly', days: [0], at: '19:00', tz: 'America/Los_Angeles' },
      notifyWhen: 'always',
    }),
  })).body;
  const fired = await api(`/v1/rounds/${round.id}/run`, { method: 'POST' });
  assert.equal(fired.status, 202, JSON.stringify(fired.body));
}

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-l8-'));
  const bin = path.join(tmp, 'bin');
  fs.mkdirSync(bin);
  fs.writeFileSync(path.join(bin, 'claude'), STUB, { mode: 0o755 });
  for (const d of ['data', 'state', 'claude']) fs.mkdirSync(path.join(tmp, d));
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  const shim = path.join(tmp, 'shim.js');
  fs.writeFileSync(shim, SHIM);
  // A real key: the sender signs a real JWT with it. It never leaves this directory.
  const { privateKey } = crypto.generateKeyPairSync('rsa', { modulusLength: 2048 });
  const keyFile = path.join(tmp, 'fcm-service-account.json');
  fs.writeFileSync(keyFile, JSON.stringify({
    type: 'service_account', project_id: 'huginn-test', client_email: 'user@example.com',
    private_key: privateKey.export({ type: 'pkcs8', format: 'pem' }).toString(),
    token_uri: 'https://oauth2.googleapis.com/token',
  }), { mode: 0o600 });

  PORT = await freePortInBlock(19580, PORT);
  daemon = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
    env: {
      ...process.env,
      NODE_OPTIONS: `${process.env.NODE_OPTIONS || ''} --require ${shim}`.trim(),
      PATH: `${bin}:${process.env.PATH}`,
      HUGINN_FCM_KEY: keyFile,
      HUGINN_APPD_PORT: String(PORT),
      HUGINN_APPD_BIND: '127.0.0.1',
      HUGINN_APPD_CLAUDE_DIR: path.join(tmp, 'claude'),
      HUGINN_USAGE_CCUSAGE: '0',
      HUGINN_APPD_DATA: path.join(tmp, 'data'),
      HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
      HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
      HUGINN_APPD_STATE_DIR: path.join(tmp, 'state'),
      HUGINN_APPD_WORKDIR: tmp,
      L8_TIMES: path.join(tmp, 'times.log'),
      L8_DELAY: path.join(tmp, 'delay'),
    },
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  daemon.stdout.on('data', (b) => { out += b; });
  daemon.stderr.on('data', (b) => { out += b; });
  for (let i = 0; i < 300; i++) {
    try { if ((await api('/v1/ping')).status === 200) break; } catch { /* not up */ }
    await wait(100);
  }
  await ownDaemon(daemon, () => out, PORT);
});

after(async () => {
  await stopDaemon(daemon);
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('a dead token leaves push.json only once clients.json is on disk without its phone, however slow that save', async (t) => {
  setDelay(400);   // well inside the 5 s the daemon waits for it, also on a slow disk
  await enrol(INSTALL, TOKEN_STR);
  // The registration's own landing is not the retirement's.
  await until(() => times().some((l) => l.endsWith('push.json on disk')), 30_000);
  const from = times().length;
  await fireRound();
  // Polled as push-retire.test.js does, only closer: clients.json is read the
  // moment push.json shows the token gone.
  let clients = null;
  const gone = await until(() => {
    if (has(readState('push.json'), TOKEN_STR)) return false;
    clients = readState('clients.json');
    return true;
  }, 30_000);
  // The shim notes a landing after it, at the daemon's next turn, and on a busy box this test
  // sees the file first. The order is judged once both landings are noted.
  await until(() => times().slice(from).some((l) => l.endsWith('push.json on disk')), 30_000);
  const seen = times().slice(from);
  t.diagnostic(`landed in this order: ${seen.join(' | ')}`);
  assert.ok(gone, 'the dead token is gone from push.json');
  assert.ok(clients, 'clients.json is on disk when push.json no longer holds the token');
  assert.ok(!has(clients, INSTALL), 'and without the phone: a crash here would keep a row nothing can drop');
  const rowsAt = seen.findIndex((l) => l.endsWith('clients.json on disk'));
  const tokenAt = seen.findIndex((l) => l.endsWith('push.json on disk'));
  assert.ok(rowsAt !== -1 && rowsAt < tokenAt, `clients.json lands before push.json: ${seen.join(' | ')}`);
});

test('a clients.json save that does not land in time keeps the token for the next verdict, which then retires both', async (t) => {
  setDelay(9_000);   // past the daemon's wait for it
  await enrol(INSTALL2, TOKEN2);
  const from = times().length;
  await fireRound();
  const saved = await until(() => times().slice(from).some((l) => l.endsWith('push.json on disk')), 30_000, 50);
  t.diagnostic(`first verdict: ${times().slice(from).join(' | ')}`);
  assert.ok(saved, 'the verdict was saved to push.json');
  assert.ok(has(readState('push.json'), TOKEN2), 'the token stays while its phone is still in clients.json on disk');
  // The save lands; the next verdict finds the row gone on disk and retires the token.
  setDelay(0);
  assert.ok(await until(() => times().slice(from).some((l) => l.endsWith('clients.json on disk')), 30_000, 50),
    'the slow clients.json save landed');
  await fireRound();
  assert.ok(await until(() => !has(readState('push.json'), TOKEN2), 30_000), 'the next verdict retires the token');
  const clients = readState('clients.json');
  assert.ok(clients && !has(clients, INSTALL2), 'and clients.json has no row for the phone');
});
