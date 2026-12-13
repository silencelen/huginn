'use strict';
// E8 check harness (untracked helper, not a test file): a scratch daemon on a
// free port with a private tmux socket, scratch HUGINN_APPD_* dirs, a scratch
// Claude folder and ccusage off. Never the real ~/.claude.
require('./no-owner-contact');
require('./tmux-cleanup');

const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');
const { spawn, execFileSync } = require('node:child_process');
require('./retry-fetch');
const { stopDaemon } = require('./stop-daemon');
const { ownDaemon } = require('./daemon-port');   // the daemon answering is the one this start spawned

const wait = (ms) => new Promise((r) => setTimeout(r, ms));

function procField(pid, key) {
  try {
    const m = new RegExp(`^${key}:\\s+(\\d+)`, 'm').exec(fs.readFileSync(`/proc/${pid}/status`, 'utf8'));
    return m ? Number(m[1]) : 0;
  } catch { return 0; }
}
const rssOf = (pid) => procField(pid, 'VmRSS') * 1024;
const threadsOf = (pid) => procField(pid, 'Threads');

async function startDaemon({ port, tag }) {
  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), `appd-e8${tag}-`));
  const token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  for (const d of ['data', 'state', 'claude', 'projects']) fs.mkdirSync(path.join(tmp, d));
  const sock = `huginn-e8${tag}-${process.pid}`;
  const base = `http://127.0.0.1:${port}`;
  const child = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
    env: {
      ...process.env,
      HUGINN_APPD_PORT: String(port),
      HUGINN_APPD_BIND: '127.0.0.1',
      HUGINN_APPD_CLAUDE_DIR: path.join(tmp, 'claude'),
      HUGINN_USAGE_CCUSAGE: '0',
      HUGINN_APPD_DATA: path.join(tmp, 'data'),
      HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
      HUGINN_APPD_STATE_DIR: path.join(tmp, 'state'),
      HUGINN_APPD_WORKDIR: tmp,
      HUGINN_APPD_TMUX_SOCKET: sock,
    },
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  let errText = '';
  let saidByDaemon = '';   // what this daemon prints, for ownDaemon
  child.stdout.on('data', (b) => { saidByDaemon += b; });
  child.stderr.on('data', (b) => { errText = (errText + b.toString()).slice(-20000); saidByDaemon += b; });
  const exited = new Promise((resolve) => child.once('exit', (code, signal) => resolve({ code, signal })));
  const api = async (pathname, { signal } = {}) => {
    const res = await fetch(base + pathname, { headers: { authorization: `Bearer ${token}` }, signal });
    const text = await res.text();
    let body = null;
    try { body = JSON.parse(text); } catch { /* not JSON */ }
    return { status: res.status, text, body };
  };
  const sh = (args) => execFileSync('tmux', ['-L', sock, ...args], { encoding: 'utf8' }).trim();
  for (let i = 0; i < 300; i++) {
    try { if ((await api('/v1/ping')).status === 200) break; } catch { /* not up */ }
    await wait(100);
  }
  await ownDaemon(child, () => saidByDaemon, port);   // what answered is this daemon, or the error says what it printed
  if ((await api('/v1/scratchpads')).status === 401) throw new Error(`port ${port} is held by another huginn-appd`);
  const sessions = [];
  return {
    tmp, token, child, base, api, sh, exited,
    stderr: () => errText,
    alive: () => child.exitCode === null && child.signalCode === null,
    /** A live tmux session whose hook state names `file`. */
    session(name, file, sessionId) {
      sh(['new-session', '-d', '-s', name, '-c', tmp, '-x', '80', '-y', '24', 'cat >/dev/null']);
      sessions.push(name);
      fs.writeFileSync(path.join(tmp, 'state', name), JSON.stringify({
        state: 'idle', sessionId, transcript: file, cwd: tmp, ts: Math.floor(Date.now() / 1000),
      }));
    },
    async stop() {
      await stopDaemon(child);
      for (const s of sessions) { try { sh(['kill-session', '-t', `=${s}`]); } catch { /* gone */ } }
      try { sh(['kill-server']); } catch { /* no server */ }
      fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
    },
  };
}

module.exports = { startDaemon, wait, rssOf, threadsOf };
