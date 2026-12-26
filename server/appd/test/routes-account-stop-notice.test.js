'use strict';
// The notice of sessions that Claude Code stopped because the host's account changed, against a real daemon that is
// started again twice: once in the minute in which it still waits for others, once after it was sent. It goes out
// once, for both sessions, in the daemon's own words. (What it says when: alert-account-stop.test.js.)
//
// SAFETY: never touches a real session, never starts a real `claude`, never reaches a real relay. The sessions run
// `cat`, are named `notice-<pid>-*` and live on a PRIVATE `-L` socket; the relay is a script in the test's own folder.

const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');

let PORT = 29720 + (process.pid % 20);
const { freePortInBlock, ownDaemon } = require('./daemon-port');
require('./retry-fetch');
const { stopDaemon } = require('./stop-daemon');
const TMUX_SOCK = `huginn-notice-${process.pid}`;
const NAMES = ['a', 'b'].map((n) => `notice-${process.pid}-${n}`);
const LINES = fs.readFileSync(path.join(__dirname, 'fixtures', 'transcripts', 'account-refused.jsonl'), 'utf8').trimEnd().split('\n');

let tmp, daemon;
const readOr = (f) => { try { return fs.readFileSync(f, 'utf8'); } catch { return ''; } };
const wait = (ms) => new Promise((r) => { setTimeout(r, ms); });
const until = async (what, is, ms = 45_000) => {
  for (const by = Date.now() + ms; ;) {
    const v = is();
    if (v) return v;
    if (Date.now() > by) throw new Error(`never: ${what}\n${readOr(path.join(tmp, 'daemon.log')).slice(-3000)}`);
    await wait(50);
  }
};
const STATE = () => path.join(tmp, 'data', 'alerts.json');
const alertState = () => { try { return JSON.parse(fs.readFileSync(STATE(), 'utf8')); } catch { return {}; } };
const relayed = () => readOr(path.join(tmp, 'relayed')).split('\0').filter(Boolean);
const transcriptOf = (name) => path.join(tmp, 'claude', 'projects', 'p', `${name}.jsonl`);

async function start() {
  const logFile = path.join(tmp, 'daemon.log');
  const logFd = fs.openSync(logFile, 'w');
  PORT = await freePortInBlock(29720, PORT, 20);
  daemon = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
    env: {
      ...process.env,
      HOME: path.join(tmp, 'home'),
      HUGINN_APPD_PORT: String(PORT),
      HUGINN_APPD_BIND: '127.0.0.1',
      HUGINN_APPD_CLAUDE_DIR: path.join(tmp, 'claude'),
      HUGINN_USAGE_CCUSAGE: '0',
      HUGINN_APPD_DATA: path.join(tmp, 'data'),
      HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
      HUGINN_APPD_STATE_DIR: path.join(tmp, 'state'),
      HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
      HUGINN_APPD_WORKDIR: tmp,
      HUGINN_APPD_STARTUP_GRACE_MS: '0',
      HUGINN_APPD_TELEGRAM_SCRIPT: path.join(tmp, 'relay.sh'),
    },
    stdio: ['ignore', logFd, logFd],
  });
  daemon.on('error', (e) => { throw e; });
  await ownDaemon(daemon, () => readOr(logFile), PORT);
}
const stop = async () => { await stopDaemon(daemon); daemon = null; };

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-notice-'));
  fs.writeFileSync(path.join(tmp, 'token'), crypto.randomBytes(32).toString('hex'), { mode: 0o600 });
  for (const d of ['data', 'state', 'home', 'claude/projects/p']) fs.mkdirSync(path.join(tmp, d), { recursive: true });
  // `bash <script> --message <text> --source huginn-app`
  fs.writeFileSync(path.join(tmp, 'relay.sh'), `printf '%s\\0' "$2" >> ${path.join(tmp, 'relayed')}\n`);
  for (const name of NAMES) {
    fs.writeFileSync(transcriptOf(name), `${LINES.slice(0, -1).join('\n')}\n`);
    execFileSync('tmux', ['-L', TMUX_SOCK, 'new-session', '-d', '-s', name, '-c', tmp, '-x', '80', '-y', '24', 'cat']);
    fs.writeFileSync(path.join(tmp, 'state', name), JSON.stringify({ state: 'running', sessionId: crypto.randomUUID(), transcript: transcriptOf(name), cwd: tmp, ts: Date.now() }));
  }
});

after(async () => {
  try { execFileSync('tmux', ['-L', TMUX_SOCK, 'kill-server'], { stdio: 'ignore' }); } catch { /* no server */ }
  if (daemon) await stop();
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('two sessions that stop are one notice, sent once over two restarts of the daemon', async () => {
  await start();
  await until('a first look with both at work', () => NAMES.every((n) => ((alertState().prev || {}).sessions || {})[n] === 'running'));
  for (const name of NAMES) fs.appendFileSync(transcriptOf(name), `${LINES.at(-1)}\n`);
  const waiting = await until('both stops seen', () => {
    const { accountStops = {} } = alertState().prev || {};
    return NAMES.every((n) => accountStops[n]) && accountStops;
  });
  assert.deepEqual(NAMES.map((n) => waiting[n].saidAt), [null, null]);
  assert.deepEqual(relayed(), [], 'others may stop as well');

  // The daemon is away for the rest of that minute.
  await stop();
  const st = alertState();
  for (const n of NAMES) st.prev.accountStops[n].seenAt -= 60_000;
  fs.writeFileSync(STATE(), JSON.stringify(st));
  await start();
  await until('the notice', () => relayed().length);
  assert.deepEqual(relayed().map((t) => t.split('\n')[1]), [
    `2 Claude Code sessions stopped: ${NAMES.join(', ')}. They were started with another account. `
    + 'Your next message to each brings up the question of how it goes on.',
  ]);

  await until('the notice kept on disk', () => NAMES.every((n) => ((alertState().prev || {}).accountStops || {})[n]?.saidAt));
  await stop();
  const { prevAt } = alertState();
  await start();
  await until('a look after that', () => alertState().prevAt > prevAt);
  assert.equal(relayed().length, 1);
});
