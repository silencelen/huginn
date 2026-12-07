'use strict';
// A side question (/btw) on /screen and its Dismiss route, against a throwaway
// daemon and panes that draw screens captured from Claude Code 2.1.322
// (test/fixtures/stub-btw.js): every byte the daemon types at a pane is kept,
// so "no Esc" and "exactly one Esc" are read off the pane, not assumed.
//
// SAFETY: never touches a real session. Every tmux session lives on a private
// `-L` socket that after() kills; the daemon's data, state, Claude dir and FCM
// key all point into a scratch directory, and every HUGINN_* and TMUX variable
// of the shell that runs the suite is dropped.

const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const fs = require('node:fs');
const net = require('node:net');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');

require('./no-owner-contact');
require('./tmux-cleanup');
require('./retry-fetch');
const { size, screen } = require('./btw-screens');

const TMUX_SOCK = `huginn-test-${process.pid}`;
const PFX = `btw-${process.pid}`;
const ESC = '\u001b';
const wait = (ms) => new Promise((r) => setTimeout(r, ms));

let tmp, token, daemon, base;

function freePort() {
  return new Promise((resolve, reject) => {
    const s = net.createServer();
    s.once('error', reject);
    s.listen(0, '127.0.0.1', () => {
      const { port } = s.address();
      s.close(() => resolve(port));
    });
  });
}
function sh(cmd, args) {
  if (cmd === 'tmux') args = ['-L', TMUX_SOCK, ...args];
  return execFileSync(cmd, args, { encoding: 'utf8' });
}
const readOr = (file) => (fs.existsSync(file) ? fs.readFileSync(file, 'utf8') : '');
async function api(pathname, init = {}) {
  const res = await fetch(base + pathname, {
    ...init,
    headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json', ...(init.headers || {}) },
  });
  let body = null;
  try { body = await res.json(); } catch { /* no body */ }
  return { status: res.status, body };
}
async function until(what, fn, ms = 15_000) {
  const deadline = Date.now() + ms;
  for (;;) {
    const got = await fn();
    if (got) return got;
    if (Date.now() > deadline) throw new Error(`timed out waiting for ${what}`);
    await wait(100);
  }
}
const screenOf = async (name) => (await api(`/v1/sessions/${name}/screen`)).body;
const dismiss = (name, body) => api(`/v1/sessions/${name}/side/dismiss`, { method: 'POST', body: JSON.stringify(body) });

/** A pane drawing fixtures/btw/<show>; on Esc it draws <then> when given. Keys typed at it land in `keys`. */
async function pane(suffix, show, then = '') {
  const name = `${PFX}-${suffix}`;
  const keys = path.join(tmp, `${suffix}.keys`);
  fs.writeFileSync(keys, '');
  const [w, h] = size(show);
  const q = (s) => `'${String(s).replace(/'/g, "'\\''")}'`;
  sh('tmux', ['new-session', '-d', '-s', name, '-c', tmp, '-x', String(w), '-y', String(h),
    `env HG_BTW_SHOW=${q(show)} HG_BTW_THEN=${q(then)} HG_BTW_KEYS=${q(keys)} `
    + `${q(process.execPath)} ${q(path.join(__dirname, 'fixtures', 'stub-btw.js'))}`]);
  // Drawn when the pane's last row holds something (every fixture ends on a filled row or the footer).
  await until(`${show} drawn on ${name}`, async () => {
    const rows = sh('tmux', ['capture-pane', '-p', '-t', `=${name}:`]).replace(/\n+$/, '');
    return rows.includes('Claude Code') || rows.includes('❯') || rows.includes('Esc to close');
  });
  await wait(150);
  return { name, keys };
}

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-btw-'));
  for (const d of ['state', 'data', 'claude', 'scratch']) fs.mkdirSync(path.join(tmp, d));
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  const port = await freePort();
  base = `http://127.0.0.1:${port}`;
  const env = Object.fromEntries(Object.entries(process.env).filter(([k]) => !/^(HUGINN_|TMUX)/.test(k)));
  daemon = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
    env: {
      ...env,
      HUGINN_APPD_PORT: String(port),
      HUGINN_APPD_BIND: '127.0.0.1',
      HUGINN_USAGE_CCUSAGE: '0',
      HUGINN_APPD_DATA: path.join(tmp, 'data'),
      HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
      HUGINN_APPD_STATE_DIR: path.join(tmp, 'state'),
      HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
      HUGINN_APPD_CLAUDE_DIR: path.join(tmp, 'claude'),
      HUGINN_APPD_CLAUDE_SCRATCH: path.join(tmp, 'scratch'),
      HUGINN_APPD_WORKDIR: tmp,
      HUGINN_FCM_KEY: path.join(tmp, 'no-fcm-key.json'),
      HUGINN_CLAUDE_BIN: path.join(tmp, 'no-claude-binary'),
      HUGINN_APPD_SIDE_SETTLE_MS: '400',
    },
    stdio: 'ignore',
  });
  daemon.on('error', (e) => { throw e; });
  for (let i = 0; i < 300; i++) {
    try { if ((await api('/v1/ping')).status === 200) break; } catch { /* not listening yet */ }
    await wait(100);
  }
  if ((await api('/v1/rounds')).status === 401) {
    throw new Error(`port ${port} is held by another huginn-appd that refuses this run's token`);
  }
});

after(async () => {
  try { sh('tmux', ['kill-server']); } catch { /* none left */ }
  if (daemon && daemon.exitCode === null) {
    await new Promise((resolve) => {
      const hard = setTimeout(() => { try { daemon.kill('SIGKILL'); } catch { /* gone */ } }, 3_000);
      daemon.once('exit', () => { clearTimeout(hard); resolve(); });
      daemon.kill('SIGTERM');
    });
  }
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('S2: an overlay up is one side question on /screen, with the question and the visible answer', async () => {
  const p = await pane('up', 'full-answered-100x40');
  const scr = await screenOf(p.name);
  assert.ok(scr.side, 'side present');
  assert.strictEqual(scr.side.question, 'what is two plus two? answer in one short sentence');
  assert.strictEqual(scr.side.answer, 'Two plus two is four.');
  assert.strictEqual(scr.side.cut, false);
  assert.strictEqual(scr.side.answering, false);
  assert.match(scr.side.id, /^btw-/);
  const tall = await pane('tall', 'full-history-cut-100x40');
  assert.strictEqual((await screenOf(tall.name)).side.cut, true);
});

test('S1/S6: no overlay, whatever the conversation says: no side field at all, and Dismiss types nothing', async () => {
  const live = await pane('live', 'full-answered-100x40');
  const id = (await screenOf(live.name)).side.id;
  for (const show of ['full-lookalike-100x40', 'full-closed-100x40', 'full-typed-100x40', 'inline-closed-100x40']) {
    const p = await pane(show.replace(/-\d+x\d+$/, ''), show);
    const scr = await screenOf(p.name);
    assert.ok(Array.isArray(scr.lines) && scr.lines.length, show);
    assert.ok(!('side' in scr), `${show}: no side key`);
    const r = await dismiss(p.name, { id });
    assert.strictEqual(r.status, 409, show);
    assert.strictEqual(r.body.reason, 'gone', show);
    await wait(150);
    assert.strictEqual(readOr(p.keys), '', `${show}: nothing typed`);
  }
});

test('S3: Dismiss sends exactly one Esc to that pane only, and a second Dismiss sends none', async () => {
  const a = await pane('a', 'full-answered-100x40');
  const b = await pane('b', 'full-answered-100x40');
  const id = (await screenOf(a.name)).side.id;
  const r = await dismiss(a.name, { id });
  assert.strictEqual(r.status, 200);
  assert.deepStrictEqual(r.body, { ok: true, sent: true, closed: false });
  const again = await dismiss(a.name, { id });
  assert.strictEqual(again.status, 409);
  assert.strictEqual(again.body.reason, 'pending');
  await wait(200);
  assert.strictEqual(readOr(a.keys), ESC);
  assert.strictEqual(readOr(b.keys), '', 'the other pane got nothing');
});

test('S3: two Dismiss presses at once: one Esc', async () => {
  const p = await pane('twice', 'full-running-100x40');
  const id = (await screenOf(p.name)).side.id;
  const both = await Promise.all([dismiss(p.name, { id }), dismiss(p.name, { id })]);
  assert.deepStrictEqual(both.map((r) => r.status).sort(), [200, 409]);
  await wait(200);
  assert.strictEqual(readOr(p.keys), ESC);
});

test('S3: a stale id, or none, sends nothing', async () => {
  const p = await pane('stale', 'full-running-100x40');
  const other = await pane('other', 'full-answered-100x40');
  const staleId = (await screenOf(other.name)).side.id;
  const r = await dismiss(p.name, { id: staleId });
  assert.strictEqual(r.status, 409);
  assert.strictEqual(r.body.reason, 'changed');
  assert.strictEqual(r.body.side.question, 'what is the capital of France? one word');
  for (const body of [{}, { id: '' }, { id: 7 }]) {
    assert.strictEqual((await dismiss(p.name, body)).status, 400, JSON.stringify(body));
  }
  await wait(150);
  assert.strictEqual(readOr(p.keys), '');
  assert.strictEqual(readOr(other.keys), '');
});

test('S4: Dismiss on an overlay that closes on Esc: closed, and the next read has no side', async () => {
  const p = await pane('closes', 'full-answered-100x40', 'full-closed-100x40');
  const id = (await screenOf(p.name)).side.id;
  const r = await dismiss(p.name, { id });
  assert.deepStrictEqual(r.body, { ok: true, sent: true, closed: true });
  const scr = await screenOf(p.name);
  assert.ok(!('side' in scr));
  assert.strictEqual(readOr(p.keys), ESC);
  const later = await dismiss(p.name, { id });
  assert.strictEqual(later.body.reason, 'gone');
  assert.strictEqual(readOr(p.keys), ESC, 'still one Esc');
});

test('S4: closed in the pane itself: the card goes on the next read', async () => {
  const p = await pane('own', 'inline-answered-100x40', 'inline-closed-100x40');
  const first = await screenOf(p.name);
  assert.ok(first.side);
  sh('tmux', ['send-keys', '-t', `=${p.name}:`, 'Escape']);
  await until('the overlay to close', async () => !readOr(p.keys) ? null : true);
  // ⚠ THE STUB WRITES THE KEY DOWN BEFORE IT REDRAWS, and tmux takes the redraw
  // in on its own time. A fixed 150 ms stood in for both; on a loaded host the
  // read below came first and saw the overlay still drawn. "The next read" is
  // the first one after the PANE shows the closed screen, so that is waited on.
  const closed = plainRows(screen('inline-closed-100x40'));
  await until('the closed screen drawn in the pane', async () =>
    plainRows(sh('tmux', ['capture-pane', '-p', '-t', `=${p.name}:`]).split('\n')) === closed);
  const scr = await screenOf(p.name);
  assert.ok(!('side' in scr));
});

/** Rows as tmux's plain capture holds them: no colour codes, no trailing blanks. */
function plainRows(rows) {
  const sgr = new RegExp(`${ESC}\\[[0-9;]*m`, 'g');
  const out = rows.map((l) => l.replace(sgr, '').replace(/\s+$/, ''));
  while (out.length && !out[out.length - 1]) out.pop();
  return out.join('\n');
}

test('the long poll ends when the overlay closes', async () => {
  const p = await pane('poll', 'full-answered-100x40', 'full-closed-100x40');
  const first = await screenOf(p.name);
  const held = api(`/v1/sessions/${p.name}/screen?hash=${encodeURIComponent(first.hash)}&wait=8000`);
  await wait(300);
  sh('tmux', ['send-keys', '-t', `=${p.name}:`, 'Escape']);
  const t0 = Date.now();
  const r = await held;
  assert.ok(Date.now() - t0 < 5000);
  assert.ok(!r.body.unchanged);
  assert.ok(!('side' in r.body));
});
