'use strict';
// A message sent from the Conversation tab while the /btw overlay is up, end to end:
// held, and the Screen tab's own keys still go.
//
// The pane (test/fixtures/stub-btw.js) draws a screen captured from Claude Code
// 2.1.322 with the overlay up and keeps every byte typed at it. The overlay has
// no composer: what reaches it is read as the overlay's keys (c copy, f fork,
// x clear history, Esc close) and the message is lost. So the send must come
// back held (`delivered: false`, `blockedBy: 'modal'`, the gate's word for a
// thing on screen that swallows a message) with NOTHING typed at the pane.
//
// SAFETY: a throwaway daemon on a private `-L` tmux socket that after() kills;
// data, state, Claude dir and FCM key in a scratch directory; every HUGINN_*
// and TMUX variable of the calling shell dropped.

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
const { size } = require('./btw-screens');

const TMUX_SOCK = `huginn-test-${process.pid}`;
const PFX = `cd4-${process.pid}`;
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

async function pane(suffix, show) {
  const name = `${PFX}-${suffix}`;
  const keys = path.join(tmp, `${suffix}.keys`);
  fs.writeFileSync(keys, '');
  const [w, h] = size(show);
  const q = (s) => `'${String(s).replace(/'/g, "'\\''")}'`;
  sh('tmux', ['new-session', '-d', '-s', name, '-c', tmp, '-x', String(w), '-y', String(h),
    `env HG_BTW_SHOW=${q(show)} HG_BTW_THEN='' HG_BTW_KEYS=${q(keys)} `
    + `${q(process.execPath)} ${q(path.join(__dirname, 'fixtures', 'stub-btw.js'))}`]);
  await until(`${show} drawn on ${name}`, async () => {
    const rows = sh('tmux', ['capture-pane', '-p', '-t', `=${name}:`]);
    return rows.includes('Esc to close');
  });
  await wait(150);
  return { name, keys };
}

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-cd4-'));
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
      // The stand-in pane is up at once: no startup hold to wait out.
      HUGINN_APPD_STARTUP_GRACE_MS: '0',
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

for (const show of ['full-running-100x40', 'inline-history-cut-100x40']) {
  test(`G1 ${show}: a message sent while the /btw overlay is up is held as modal, nothing typed into the overlay`, async () => {
    const p = await pane(show.replace(/-\d+x\d+$/, ''), show);
    assert.ok((await api(`/v1/sessions/${p.name}/screen`)).body.side, 'the daemon itself reads the overlay as up');
    const r = await api(`/v1/sessions/${p.name}/keys`, {
      method: 'POST', body: JSON.stringify({ text: 'fix the flaky test, then explain', keys: ['Enter'] }),
    });
    await wait(500);
    const typed = readOr(p.keys);
    assert.strictEqual(typed, '', `typed into the overlay: ${JSON.stringify(typed)} (response ${JSON.stringify(r.body)})`);
    assert.strictEqual(r.body && r.body.delivered, false, JSON.stringify(r.body));
    assert.strictEqual(r.body && r.body.blockedBy, 'modal', JSON.stringify(r.body));
  });
}

// G3 end to end: the stub pane never repaints, which is what Claude Code looks
// like while its event loop is stalled and the first Esc still sits unread in
// the pty. The card invites a second press ("Esc went; the screen still shows
// it."); after the 5 s memo that press sends a second Esc. Once Claude Code
// catches up, Esc #1 closes the overlay and Esc #2 interrupts the turn under it.
test('G3: a pane that has not repainted since the Esc gets no second Esc, however late the second Dismiss', async () => {
  const p = await pane('stalled', 'full-running-100x40');
  const id = (await api(`/v1/sessions/${p.name}/screen`)).body.side.id;
  const first = await api(`/v1/sessions/${p.name}/side/dismiss`, { method: 'POST', body: JSON.stringify({ id }) });
  assert.deepStrictEqual(first.body, { ok: true, sent: true, closed: false });
  await wait(5_200);
  const second = await api(`/v1/sessions/${p.name}/side/dismiss`, { method: 'POST', body: JSON.stringify({ id }) });
  await wait(300);
  const escs = (readOr(p.keys).match(/\u001b/g) || []).length;
  assert.strictEqual(escs, 1, `${escs} Esc typed at a pane that never showed the first one read (second ${JSON.stringify(second.body)})`);
});

test('the Screen tab still types into the overlay (c, f, x are its keys), even with a message held ahead of it', async () => {
  const p = await pane('screenkeys', 'full-running-100x40');
  const held = await api(`/v1/sessions/${p.name}/keys`, {
    method: 'POST', body: JSON.stringify({ text: 'a message for after', keys: ['Enter'] }),
  });
  assert.strictEqual(held.body.blockedBy, 'modal', JSON.stringify(held.body));
  const typed = await api(`/v1/sessions/${p.name}/keys`, { method: 'POST', body: JSON.stringify({ text: 'c' }) });
  assert.strictEqual(typed.status, 200, JSON.stringify(typed.body));
  await until('the c at the pane', () => readOr(p.keys).includes('c'));
  assert.ok(!readOr(p.keys).includes('message'), 'and the held message is still held');
  const left = await api(`/v1/sessions/${p.name}/typing`);
  assert.strictEqual(left.body.queued, 1, JSON.stringify(left.body));
});

test('the Esc is checked inside tmux against the pane id read with the screen: a changed screen gets none', async () => {
  const { guardedEscape, ESC_SENT, ESC_HELD } = require('../lib/sidequestion');
  const p = await pane('guard', 'full-running-100x40');
  const id = sh('tmux', ['display-message', '-p', '-t', `=${p.name}:`, '#{pane_id}']).trim();
  const read = sh('tmux', ['capture-pane', '-p', '-e', '-t', id]).replace(/\n$/, '').split('\n');
  const argv = guardedEscape(id, read);
  assert.ok(argv, 'the read shows the footer');
  const q = (s) => `'${String(s).replace(/'/g, "'\\''")}'`;
  async function redraw(show) {
    const keys = path.join(tmp, `guard-${show}.keys`);
    fs.writeFileSync(keys, '');
    sh('tmux', ['respawn-pane', '-k', '-t', id, `env HG_BTW_SHOW=${q(show)} HG_BTW_THEN='' HG_BTW_KEYS=${q(keys)} `
      + `${q(process.execPath)} ${q(path.join(__dirname, 'fixtures', 'stub-btw.js'))}`]);
    const last = (s) => s.replace(/\s+$/, '').split('\n').at(-1);
    await until(`${show} drawn`, async () => last(sh('tmux', ['capture-pane', '-p', '-t', id])) === last(require('./btw-screens').screen(show).join('\n').replace(/\u001b\[[0-9;]*m/g, '')));
    await wait(150);
    return keys;
  }
  for (const show of ['full-closed-100x40', 'full-lookalike-100x40', 'full-answered-100x40', 'inline-history-cut-100x40']) {
    const keys = await redraw(show);
    const out = sh('tmux', argv);
    await wait(200);
    assert.ok(out.includes(ESC_HELD) && !out.includes(ESC_SENT), `${show}: ${out}`);
    assert.strictEqual(readOr(keys), '', `${show}: a key reached a pane that no longer showed the overlay as read`);
  }
  const keys = await redraw('full-running-100x40');
  assert.ok(sh('tmux', argv).includes(ESC_SENT), 'the same screen as read: the key goes');
  await until('the Esc', () => readOr(keys) === '\u001b');
  assert.strictEqual(guardedEscape('=name:', read), null, 'only a pane id is a target');
});
