'use strict';
// The final review's copy of asks-rig.js, which can start another version of the daemon on the same folders (`use`).
// A daemon of a test's own with sessions that ask something: panes that draw what they are given, requests parked as
// hooks/huginn-permission-hook parks them, and the title hook's notes. Not a test file. The daemon can be ended (as a stop
// and as a kill) and started again on the same folders, with the sessions left as they are.

require('./no-owner-contact');   // before any daemon is spawned
require('./retry-fetch');
const { spawn, execFileSync } = require('node:child_process');
const crypto = require('node:crypto');
const fs = require('node:fs');
const net = require('node:net');
const os = require('node:os');
const path = require('node:path');
const { appdEnv } = require('./appd-env');
const { stopDaemon } = require('./stop-daemon');
const { untilDrawn } = require('./until-drawn');

const RULE = '─'.repeat(60);
const DASH = '╌'.repeat(60);
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
/** The Bash dialog of Claude Code 2.1.306 about `command`. */
const bashDialog = (command, { tail = [] } = {}) => [
  RULE, ' Bash command', DASH, ...command.split('\n').map((l) => ` ${l}`), DASH,
  ' Do you want to proceed?', ' ❯ 1. Yes', '   2. Yes, and always allow access to /srv/x from this project', '   3. No', '',
  ' Esc to cancel · Tab to amend', ...tail,
];
const BOX = [RULE, '❯ ', RULE, '  ⏸ manual mode on'];

const freePort = () => new Promise((resolve, reject) => {
  const s = net.createServer();
  s.once('error', reject);
  s.listen(0, '127.0.0.1', () => { const { port } = s.address(); s.close(() => resolve(port)); });
});

function rig(label, extraEnv = {}, { root = null, bin: firstBin = null } = {}) {
  let bin = firstBin || path.join(__dirname, '..', 'huginn-appd.js');
  const sock = `huginn-${label}-${process.pid}`;
  const tmp = root || fs.mkdtempSync(path.join(os.tmpdir(), `appd-${label}-`));
  const state = path.join(tmp, 'state');
  for (const d of ['state', 'data']) fs.mkdirSync(path.join(tmp, d), { recursive: true });
  const token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  const r = { sock, tmp, state, token, daemon: null, base: null, log: '' };
  r.tmux = (...args) => execFileSync('tmux', ['-L', sock, ...args], { encoding: 'utf8' });

  r.start = async (more = {}) => {
    const port = await freePort();
    r.base = `http://127.0.0.1:${port}`;
    const child = spawn(process.execPath, [bin], {
      env: appdEnv(tmp, {
        HUGINN_APPD_PORT: String(port), HUGINN_APPD_BIND: '127.0.0.1', HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
        HUGINN_APPD_TMUX_SOCKET: sock, ...extraEnv, ...more,
      }),
      stdio: ['ignore', 'pipe', 'pipe'],
    });
    r.daemon = child;
    for (const s of [child.stdout, child.stderr]) s.on('data', (b) => { r.log += b; });
    for (let i = 0; i < 600; i++) {
      if (child.exitCode !== null) break;
      try { if ((await r.api('/v1/ping')).status === 200) return child; } catch { /* not yet */ }
      await wait(100);
    }
    throw new Error(`the daemon did not come up\n${r.log.slice(-3000)}`);
  };
  /** From the next start on it is this daemon. */
  r.use = (to) => { bin = to; };
  r.kill = async () => {
    const gone = new Promise((ok) => r.daemon.once('exit', ok));
    r.daemon.kill('SIGKILL');
    await gone;
  };
  r.stop = () => stopDaemon(r.daemon);
  r.end = async () => {
    try { r.tmux('kill-server'); } catch { /* none */ }
    await stopDaemon(r.daemon);
    fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
  };

  r.api = async (p, init = {}) => {
    const res = await fetch(r.base + p, { ...init,
      headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json', ...(init.headers || {}) } });
    const text = await res.text();
    let body = null;
    try { body = JSON.parse(text); } catch { /* none */ }
    return { status: res.status, body, text };
  };
  r.post = (p, body = {}) => r.api(p, { method: 'POST', body: JSON.stringify(body) });
  // Long: on a busy machine a scene of 13 s took 69 s. It costs nothing where what is waited for comes.
  r.until = async (what, fn, ms = 90_000) => {
    const by = Date.now() + ms;
    for (;;) {
      const v = await fn();
      if (v) return v;
      if (Date.now() > by) throw new Error(`waited in vain for ${what}\n--- the daemon said ---\n${r.log.split('\n').slice(-25).join('\n')}`);
      await wait(60);
    }
  };

  let n = 0;
  /**
   * A session whose pane draws what is in `frame` (r.draw changes it) and writes down each message that is sent (`typed`), and
   * what was typed where no prompt box was (`other`). [title]: what its program is called; [writes]: that writes the messages
   * into its `transcript`, as Claude Code does; [then]: a command for when it has ended.
   */
  r.session = async (rows, { name = `${label}-${process.pid}-${n++}`, state: word = 'attention', sid = crypto.randomUUID(), title = '', writes = false, then = '', ...more } = {}) => {
    const s = { name, sid, frame: path.join(tmp, `${name}.frame`), keys: path.join(tmp, `${name}.keys`) };
    fs.writeFileSync(s.frame, rows.join('\n'));
    fs.writeFileSync(s.keys, '');
    r.tmux('new-session', '-d', '-s', name, '-c', tmp, '-x', '100', '-y', '40',
      `env FRAME='${s.frame}' KEYS='${s.keys}' TITLE='${title}' TRANSCRIPT='${writes ? more.transcript : ''}' '${process.execPath}' '${path.join(__dirname, 'fixtures', 'stub-frame.js')}'${then ? `; ${then}` : ''}`);
    s.draw = (to) => { fs.writeFileSync(`${s.frame}.new`, to.join('\n')); fs.renameSync(`${s.frame}.new`, s.frame); };
    /** Draws [to] and comes back once the pane shows it, all of it and nothing else. */
    s.shows = (to) => {
      const plain = (rows) => rows.map((l) => l.trimEnd()).join('\n').trim();
      s.draw(to);
      untilDrawn(sock, name, { test: (screen) => plain(screen.split('\n')) === plain(to) });
    };
    /** The box lets go of nothing at an Enter until [words] are in it; null: it does as ever. */
    s.stuck = (words) => (words === null ? fs.rmSync(`${s.frame}.stuck`, { force: true }) : fs.writeFileSync(`${s.frame}.stuck`, words));
    s.typed = () => fs.readFileSync(s.keys, 'utf8').split('\n').filter(Boolean).map((l) => JSON.parse(l));
    s.other = () => { try { return fs.readFileSync(`${s.keys}.other`, 'utf8').split('\n').filter(Boolean).map((l) => JSON.parse(l)); } catch { return []; } };
    /** In one step, as the hook does it: a daemon that reads an empty file takes the run for ended. */
    s.word = (w, extra = {}) => {
      const next = path.join(state, `${name}.${process.pid}.tmp`);
      fs.writeFileSync(next, JSON.stringify({ state: w, sessionId: s.sid, cwd: tmp, ts: Date.now(), ...more, ...extra }));
      fs.renameSync(next, path.join(state, name));
    };
    s.word(word);
    untilDrawn(sock, name, { test: (screen) => screen.includes(rows.filter((l) => l.trim()).pop().trim()) });
    return s;
  };
  let seq = 0;
  /** A request of `s` whose hook waits (this process stands for it). */
  r.park = (s, fields) => {
    const dir = path.join(state, '.perm', s.name);
    fs.mkdirSync(dir, { recursive: true });
    const id = `${Date.now()}${String(seq++).padStart(6, '0')}-${process.pid}`;
    const file = path.join(dir, `${id}.json`);
    fs.writeFileSync(file, JSON.stringify({ v: 1, id, pid: process.pid, sessionId: s.sid, ts: Date.now(), pane: true, ...fields }));
    return { id, dir, file, end: () => fs.rmSync(file, { force: true }) };
  };
  r.note = (kind, s, input, ts = Math.floor(Date.now() / 1000)) => {
    fs.mkdirSync(path.join(state, `.${kind}`), { recursive: true });
    fs.writeFileSync(path.join(state, `.${kind}`, s.name), JSON.stringify({
      v: 1, tool: kind === 'ask' ? 'AskUserQuestion' : 'ExitPlanMode', sessionId: s.sid, ts, input }));
  };
  return r;
}

module.exports = { rig, wait, bashDialog, BOX, RULE };

/** The daemon of the release before this one, where FINAL_REVIEW_OLD names it (`git archive appd-v3.32.0 server | tar -x -C <folder>`); else null, and its half is left out. */
const OLD = (() => { const p = process.env.FINAL_REVIEW_OLD || ''; return p && fs.existsSync(p) ? p : null; })();
module.exports.OLD = OLD;
module.exports.NEW = path.join(__dirname, '..', 'huginn-appd.js');
