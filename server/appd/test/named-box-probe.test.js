'use strict';
// A box in SHELL MODE (`!`) under a top rule that carries a label at its end
// (`───…─ dev ─`: the label, then exactly one rule character, the way Claude
// Code places its top-border text), against the daemon's three paths that must
// not type into shell mode: the pump's gate (a message with its Enter), the
// slash-command queue (`/context`), and the shell-command path (`shell: true`,
// which types its own `!` only when the box is NOT in shell mode yet). The same
// screens with a plain top rule are the baseline. 80 and 44 columns, `!` alone
// and `! ls` in the box.
//
// Every byte typed at a pane is kept raw (`stty raw -echo; cat > file`), and a
// live-view marker typed after the daemon's answer arrives after anything the
// answer typed, so the bytes in front of it are exactly what that send typed.
//
// SAFETY: never touches a real session. A private `-L` tmux socket, a scratch
// data, state and Claude dir, every HUGINN_* and TMUX* variable of the shell
// dropped, a claude binary that does not exist; every pane is a static screen.

const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');

require('./no-owner-contact'); // before any daemon is spawned
require('./tmux-cleanup');
require('./retry-fetch');
const { freePortInBlock, ownDaemon } = require('./daemon-port');

// PORT ALLOCATION: 26340 + pid%20 -> 26340-26359, the first free one of the block (daemon-port.js).
let PORT = 26340 + (process.pid % 20);
const TMUX_SOCK = `huginn-test-${process.pid}`;
const PFX = `nb-${process.pid}`;
const MARK = 'zq';
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
const readOr = (file) => (fs.existsSync(file) ? fs.readFileSync(file, 'utf8') : '');
const rec = (o) => `${JSON.stringify(o)}\n`;

let tmp, stateDir, token, daemon, base, logFile;

function sh(cmd, args) {
  if (cmd === 'tmux') args = ['-L', TMUX_SOCK, ...args];
  return execFileSync(cmd, args, { encoding: 'utf8' });
}
function capture(name) {
  try { return sh('tmux', ['capture-pane', '-p', '-t', `=${name}:`]); } catch { return ''; }
}
async function api(pathname, init = {}) {
  const res = await fetch(base + pathname, {
    ...init,
    headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json', ...(init.headers || {}) },
  });
  let body = null;
  try { body = await res.json(); } catch { /* no body */ }
  return { status: res.status, body };
}
async function until(what, fn, ms = 30_000) {
  const deadline = Date.now() + ms;
  for (;;) {
    const got = await fn();
    if (got) return got;
    if (Date.now() > deadline) throw new Error(`timed out waiting for ${what}`);
    await wait(100);
  }
}
const journal = (name) => readOr(logFile).split('\n').filter((l) => l.includes(name)).slice(-8).join('\n');

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-nb-'));
  stateDir = path.join(tmp, 'state');
  for (const d of ['state', 'data', 'claude', 'scratch', 'home']) fs.mkdirSync(path.join(tmp, d));
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  logFile = path.join(tmp, 'daemon.log');
  PORT = await freePortInBlock(26340, PORT);
  base = `http://127.0.0.1:${PORT}`;
  const env = Object.fromEntries(Object.entries(process.env).filter(([k]) => !/^(HUGINN_|TMUX)/.test(k)));
  const logFd = fs.openSync(logFile, 'a');
  daemon = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
    env: {
      ...env,
      HOME: path.join(tmp, 'home'),
      HUGINN_APPD_PORT: String(PORT),
      HUGINN_APPD_BIND: '127.0.0.1',
      HUGINN_USAGE_CCUSAGE: '0',
      HUGINN_APPD_DATA: path.join(tmp, 'data'),
      HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
      HUGINN_APPD_STATE_DIR: stateDir,
      HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
      HUGINN_APPD_CLAUDE_DIR: path.join(tmp, 'claude'),
      HUGINN_APPD_CLAUDE_SCRATCH: path.join(tmp, 'scratch'),
      HUGINN_APPD_WORKDIR: tmp,
      HUGINN_FCM_KEY: path.join(tmp, 'no-fcm-key.json'),
      HUGINN_CLAUDE_BIN: path.join(tmp, 'no-claude-binary'),
      HUGINN_APPD_STARTUP_GRACE_MS: '0',
    },
    stdio: ['ignore', logFd, logFd],
  });
  fs.closeSync(logFd);
  await ownDaemon(daemon, () => readOr(logFile), PORT);
  await until('the daemon to answer', async () => {
    try { return (await api('/v1/ping')).status === 200; } catch { return false; }
  });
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

/**
 * The screen: a reply, then the box in shell mode. `named`: the top rule is
 * (cols - 5 - 1) rule characters, ` dev `, one rule character; else a plain
 * rule. The closing rule is plain, and Claude Code's `! for shell mode` is under it.
 */
function screen(cols, named, row) {
  const label = ' dev ';
  const top = named ? '─'.repeat(cols - label.length - 1) + label + '─' : '─'.repeat(cols);
  return [
    '● Here is what changed in the deploy:',
    ...Array.from({ length: 12 }, (_, i) => `  - item ${i + 1}: adjusted service ${i + 1}`),
    '', top, row, '─'.repeat(cols), '  ! for shell mode',
  ];
}
const SCREENS = [];
for (const cols of [80, 44]) {
  for (const named of [true, false]) {
    for (const [rk, row] of [['bare', '! '], ['ls', '! ls']]) SCREENS.push({ cols, named, rk, row });
  }
}
const tagOf = (p, s) => `${p}-${s.named ? 'n' : 'p'}${s.cols}-${s.rk}`;

/**
 * An idle session with a finished turn on record, so no busy hold hides what the gates decide.
 * Written only once its tmux session exists, as the hook writes it: a stamp older than the
 * session's birth is a previous session's state, which the daemon drops. Returns the session id.
 */
function writeIdle(name) {
  const sid = crypto.randomUUID();
  const dir = path.join(tmp, 'claude', 'projects', 'probe');
  fs.mkdirSync(dir, { recursive: true });
  const transcript = path.join(dir, `${sid}.jsonl`);
  const ts = new Date().toISOString();
  fs.writeFileSync(transcript,
    rec({ type: 'user', message: { role: 'user', content: 'hello' }, sessionId: sid, cwd: tmp, timestamp: ts })
    + rec({ type: 'assistant', message: { role: 'assistant', content: [{ type: 'text', text: 'hi' }], stop_reason: 'end_turn' }, sessionId: sid, cwd: tmp, timestamp: ts })
    + rec({ type: 'system', subtype: 'turn_duration', durationMs: 900, sessionId: sid, timestamp: ts }));
  fs.writeFileSync(path.join(stateDir, name), JSON.stringify({ state: 'idle', sessionId: sid, transcript, cwd: tmp, ts: Date.now() }));
  return sid;
}

/**
 * The pane for one screen, every byte typed at it kept raw in `out`. Ready once the screen is drawn
 * and the daemon's session list carries this session's state, so a send reaches the gate it tests.
 */
async function boxSession(tag, s) {
  const name = `${PFX}-${tag}`;
  const scr = path.join(tmp, `${tag}.screen`);
  const out = path.join(tmp, `${tag}.keys`);
  fs.writeFileSync(scr, `${screen(s.cols, s.named, s.row).join('\n')}\n`);
  sh('tmux', ['new-session', '-d', '-s', name, '-c', tmp, '-x', String(s.cols), '-y', '30',
    `sh -c 'cat ${scr}; stty raw -echo; cat > ${out}'`]);
  const sid = writeIdle(name);
  await until(`the box in ${name}`, () => /for shell mode/.test(capture(name)) && fs.existsSync(out));
  await until(`the daemon to read the state of ${name}`, async () => {
    const { body } = await api('/v1/sessions');
    const rows = Array.isArray(body) ? body : (body && body.sessions) || [];
    return rows.some((r) => r.name === name && r.claudeSessionId === sid);
  });
  return { name, out };
}

/** What the send typed: everything in front of a live-view marker typed after its answer. */
async function typedBefore(name, out) {
  const r = await api(`/v1/sessions/${name}/keys`, { method: 'POST', body: JSON.stringify({ text: MARK }) });
  assert.equal(r.status, 200, `the marker was refused in ${name}: ${JSON.stringify(r.body)}`);
  const all = await until(`the marker in ${name}`, () => { const a = readOr(out); return a.includes(MARK) && a; });
  return all.slice(0, all.indexOf(MARK));
}

async function drive(t, prefix, send) {
  const seen = [];
  for (const s of SCREENS) {
    const tag = tagOf(prefix, s);
    const { name, out } = await boxSession(tag, s);
    const r = await send(name);
    const typed = await typedBefore(name, out);
    seen.push({ tag, s, name, out, status: r.status, body: r.body, typed });
  }
  // Whatever stayed queued has had every later screen's time to go: it must not have typed since.
  for (const x of seen) x.later = readOr(x.out).slice(x.typed.length + MARK.length);
  for (const x of seen) {
    t.diagnostic(`${x.tag}: ${x.status} ${JSON.stringify(x.body)} typed=${JSON.stringify(x.typed)} later=${JSON.stringify(x.later)}`);
  }
  return seen;
}
const why = (x) => `${x.tag}: ${x.status} ${JSON.stringify(x.body)} typed=${JSON.stringify(x.typed)} later=${JSON.stringify(x.later)}\n${journal(x.name)}`;

test('a message with its Enter: the pump gate types nothing into a box in shell mode, labelled top rule or plain', async (t) => {
  const seen = await drive(t, 'msg', (name) => api(`/v1/sessions/${name}/keys`, {
    method: 'POST', body: JSON.stringify({ text: 'please rewrite > notes.txt tomorrow', keys: ['Enter'] }),
  }));
  for (const x of seen.filter((y) => !y.s.named)) {
    assert.equal(x.status, 409, why(x));
    assert.match(String(x.body && x.body.error), /shell mode/, why(x));
  }
  for (const x of seen) {
    assert.equal(x.typed, '', `typed into the box: ${why(x)}`);
    assert.equal(x.later, '', `typed into the box later: ${why(x)}`);
  }
});

test('a slash command (/context): the queue types nothing into a box in shell mode, labelled top rule or plain', async (t) => {
  const seen = await drive(t, 'ctx', (name) => api(`/v1/sessions/${name}/context/refresh`, { method: 'POST', body: '{}' }));
  for (const x of seen.filter((y) => !y.s.named)) {
    assert.equal(x.status, 409, why(x));
    assert.match(String(x.body && x.body.error), /shell mode/, why(x));
  }
  for (const x of seen) {
    assert.equal(x.typed, '', `typed into the box: ${why(x)}`);
    assert.equal(x.later, '', `typed into the box later: ${why(x)}`);
  }
});

test('a shell command (shell: true): no `!` is typed into a box already in shell mode, and a box holding text gets nothing', async (t) => {
  const seen = await drive(t, 'cmd', (name) => api(`/v1/sessions/${name}/keys`, {
    method: 'POST', body: JSON.stringify({ text: 'ls -la', shell: true, keys: ['Enter'] }),
  }));
  for (const x of seen) {
    assert.ok(!x.typed.startsWith('!'), `a \`!\` went into a box already in shell mode: ${why(x)}`);
    if (x.s.rk === 'ls') {
      assert.equal(x.typed, '', `typed into a box holding \`! ls\`: ${why(x)}`);
      assert.equal(x.later, '', `typed into a box holding \`! ls\` later: ${why(x)}`);
    }
  }
});
