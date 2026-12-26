'use strict';
// After a `claude update` or a deploy the daemon starts its idle sessions again by itself. Claude Code opens the
// conversation of another account with its question, so a session that has yet to choose how it goes on is left as it
// is: its row says why, and once it has chosen it is started again like any other. One that only may be another
// account's, because the note that says whose it is was not found, is no such session.
//
// SAFETY: as routes-restart-sweep.test.js: no real `claude`, but fixtures/fake-claude.js on the daemon's PATH, a scratch
// HOME with no login in it, and sessions named `left-<pid>-*` on a PRIVATE `-L` socket.

require('./no-owner-contact');
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');

let PORT = 29800 + (process.pid % 20);
const { freePortInBlock, ownDaemon } = require('./daemon-port');
require('./retry-fetch');
const { stopDaemon } = require('./stop-daemon');
const TMUX_SOCK = `huginn-left-${process.pid}`;
const HOUR = 3600_000;
const SESSIONS = Object.fromEntries(['chooses', 'may', 'other'].map((s) => [`left-${process.pid}-${s}`, crypto.randomUUID()]));
const [CHOOSES, MAY, OTHER] = Object.keys(SESSIONS);

let tmp, home, token, daemon;
const readOr = (f) => { try { return fs.readFileSync(f, 'utf8'); } catch { return ''; } };
const sh = (args) => execFileSync('tmux', ['-L', TMUX_SOCK, ...args], { encoding: 'utf8' });
const until = async (what, is, ms = 60_000) => {
  for (const by = Date.now() + ms; ;) {
    const v = await is();
    if (v) return v;
    if (Date.now() > by) throw new Error(`never: ${what}\n${readOr(path.join(tmp, 'daemon.log')).slice(-3000)}`);
    await new Promise((ok) => { setTimeout(ok, 50); });
  }
};
async function api(pathname, init = {}) {
  const res = await fetch(`http://127.0.0.1:${PORT}${pathname}`, { ...init, headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json' } });
  let body = null;
  try { body = await res.json(); } catch { /* no body */ }
  return { status: res.status, body };
}
const rowOf = async (name) => (await api('/v1/sessions')).body.sessions.find((s) => s.name === name);
/** What `claude` was started with in that session, each time. */
const starts = (name) => readOr(path.join(tmp, `${name}.argv`)).split('\n').filter(Boolean).map((l) => JSON.parse(l));
const transcriptOf = (name) => path.join(home, '.claude', 'projects', 'p', `${SESSIONS[name]}.jsonl`);
const answered = (name, at) => fs.appendFileSync(transcriptOf(name), `${JSON.stringify({
  type: 'assistant', sessionId: SESSIONS[name], cwd: tmp, timestamp: new Date(at).toISOString(),
  message: { role: 'assistant', stop_reason: 'end_turn', content: [{ type: 'text', text: 'Done.' }] },
})}\n`);

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-left-'));
  home = path.join(tmp, 'home');
  for (const d of ['data', 'state', 'bin', 'home/.claude/projects/p']) fs.mkdirSync(path.join(tmp, d), { recursive: true });
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  fs.writeFileSync(path.join(tmp, 'pressure'), 'some avg10=0.00 avg60=0.00 avg300=0.00 total=0\nfull avg10=0.00 avg60=0.00 avg300=0.00 total=0\n');
  fs.writeFileSync(path.join(tmp, 'bin', 'claude'), `#!/bin/sh
case "$1" in --version) echo "2.1.355 (Claude Code)"; exit 0;; esac
name=$(tmux display-message -p "#S" 2>/dev/null)
export HG_FAKE_CLAUDE_OUT="${tmp}/$name.submitted" HG_FAKE_CLAUDE_ARGV_OUT="${tmp}/$name.argv"
exec ${process.execPath} ${path.join(__dirname, 'fixtures', 'fake-claude.js')} "$@"
`, { mode: 0o755 });
  // A switch a day ago, and two sessions that ran then and have not answered since.
  fs.writeFileSync(path.join(tmp, 'data', 'account-choice.json'), JSON.stringify({
    slug: 'now', account: 'now', at: Date.now() - 25 * HOUR,
    open: { [SESSIONS[CHOOSES]]: { from: 'before', askedAt: 0 }, [SESSIONS[MAY]]: { from: null, askedAt: 0 } },
  }));
  const env = {
    ...process.env,
    PATH: `${path.join(tmp, 'bin')}:${process.env.PATH}`,
    HOME: home,
    HUGINN_APPD_BIND: '127.0.0.1',
    HUGINN_APPD_CLAUDE_DIR: path.join(home, '.claude'),
    HUGINN_USAGE_CCUSAGE: '0',
    HUGINN_APPD_DATA: path.join(tmp, 'data'),
    HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
    HUGINN_APPD_STATE_DIR: path.join(tmp, 'state'),
    HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
    HUGINN_APPD_WORKDIR: tmp,
    HUGINN_APPD_PRESSURE_FILE: path.join(tmp, 'pressure'),
    HUGINN_APPD_STARTUP_GRACE_MS: '1000',
    HUGINN_APPD_RUNTIME_RECHECK_MS: '400',
    HUGINN_APPD_CYCLE_GAP_MS: '500',
    HG_FAKE_CLAUDE_BOOT_MS: '100',
    HG_FAKE_CLAUDE_BANNER_MS: '100',
  };
  const logFd = fs.openSync(path.join(tmp, 'daemon.log'), 'a');
  PORT = await freePortInBlock(29800, PORT, 20);
  daemon = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], { env: { ...env, HUGINN_APPD_PORT: String(PORT) }, stdio: ['ignore', logFd, logFd] });
  daemon.on('error', (e) => { throw e; });
  await ownDaemon(daemon, () => readOr(path.join(tmp, 'daemon.log')), PORT);
  for (const name of [CHOOSES, MAY, OTHER]) {
    const made = await api('/v1/sessions', { method: 'POST', body: JSON.stringify({ name, cwd: tmp }) });
    assert.equal(made.status, 201, JSON.stringify(made.body));
    await until(`${name}: its box`, () => sh(['capture-pane', '-p', '-t', `=${name}:`]).includes('❯'));
    answered(name, Date.now() - 2 * HOUR);
    fs.writeFileSync(path.join(tmp, 'state', name), JSON.stringify({ state: 'idle', sessionId: SESSIONS[name], transcript: transcriptOf(name), cwd: tmp, ts: Date.now() }));
    // The oldest one has the first turn, and tmux counts a session's age in seconds.
    const born = Number(sh(['display-message', '-p', '-t', `=${name}:`, '#{session_created}']));
    await until('the next second', () => Date.now() >= (born + 1) * 1000);
  }
});

after(async () => {
  try { sh(['kill-server']); } catch { /* no server */ }
  await stopDaemon(daemon);
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('an idle session that has yet to choose its account is not started again by itself, and its row says so', async () => {
  // What a deploy writes. The oldest one has the first turn, so by the time of the last one the others have had theirs.
  fs.writeFileSync(path.join(home, '.claude', 'settings.json'), JSON.stringify({ hooks: { Stop: [{ hooks: [{ type: 'command', command: 'true' }] }] } }));
  await until('the other one started again', () => starts(OTHER).length === 2);
  const { stale, auto, autoWhy } = (await rowOf(CHOOSES)).runtime;
  assert.deepEqual([stale, auto, autoWhy, starts(CHOOSES).length], [true, false, 'account', 1]);
  assert.equal(starts(MAY).length, 2, 'nothing says that this one has to choose');

  answered(CHOOSES, Date.now());
  await until('it started again as well', () => starts(CHOOSES).length === 2);
  assert.deepEqual(starts(CHOOSES)[1].slice(0, 2), ['--resume', SESSIONS[CHOOSES]]);
});
