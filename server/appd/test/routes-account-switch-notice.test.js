'use strict';
// An automatic switch of the account and its notice, against a real daemon with two saved logins: the one in use is
// nearly used up, so the daemon goes over to the other and says which of the sessions that run will stop for it.
// (What it says when: account-switch-notice.test.js.)
//
// SAFETY: both logins are made up, and usage and identity come from servers of the test's own on this host. Never
// touches a real session, never starts a real `claude`, never reaches a real relay: the sessions run `cat`, are named
// `switched-<pid>-*` and live on a PRIVATE `-L` socket, and the relay is a script in the test's own folder.

const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const fs = require('node:fs');
const http = require('node:http');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');

let PORT = 29740 + (process.pid % 20);
const { freePortInBlock, ownDaemon } = require('./daemon-port');
require('./retry-fetch');
const { stopDaemon } = require('./stop-daemon');
const PFX = `switched-${process.pid}`;
const TMUX_SOCK = `huginn-switched-${process.pid}`;
const uuid = (n) => `00000000-0000-4000-8000-0000000000${n}`;
const LOGINS = {
  'tok-one': { email: 'one@example.test', uuid: uuid('a1'), session: 96 },
  'tok-two': { email: 'two@example.test', uuid: uuid('b2'), session: 10 },
};
const [ONE, TWO] = Object.values(LOGINS);
const THREE = uuid('c3');

let tmp, token, daemon;
const servers = [];
const readOr = (f) => { try { return fs.readFileSync(f, 'utf8'); } catch { return ''; } };
const wait = (ms) => new Promise((r) => { setTimeout(r, ms); });
const credentials = (name) => ({ claudeAiOauth: { accessToken: name, refreshToken: `refresh-${name}`, expiresAt: Date.now() + 24 * 3600_000, subscriptionType: 'max', scopes: ['user:profile'] } });
const active = () => JSON.parse(readOr(path.join(tmp, 'claude', '.credentials.json')) || '{}').claudeAiOauth;

/** A server of the test's own that answers each login for itself. */
async function endpoint(answer) {
  const s = http.createServer((req, res) => {
    const login = LOGINS[String(req.headers.authorization || '').replace(/^Bearer\s+/, '')];
    res.writeHead(login ? 200 : 401, { 'content-type': 'application/json' });
    res.end(JSON.stringify(login ? answer(login) : {}));
  });
  servers.push(s);
  await new Promise((r) => { s.listen(0, '127.0.0.1', r); });
  return `http://127.0.0.1:${s.address().port}/`;
}

/** A session that runs a Claude Code of [version], started with the login of [account]. */
function session(suffix, version, account) {
  const name = `${PFX}-${suffix}`;
  const sessionId = crypto.randomUUID();
  const transcript = path.join(tmp, 'claude', 'projects', 'p', `${sessionId}.jsonl`);
  fs.writeFileSync(transcript, [
    { type: 'session-owner', accountUuid: account, via: 'login', sessionId },
    { type: 'user', message: { role: 'user', content: 'Go on.' }, timestamp: new Date().toISOString(), sessionId },
  ].map((r) => `${JSON.stringify(r)}\n`).join(''));
  execFileSync('tmux', ['-L', TMUX_SOCK, 'new-session', '-d', '-s', name, '-c', tmp, '-x', '80', '-y', '24', 'cat']);
  fs.writeFileSync(path.join(tmp, 'state', name), JSON.stringify({ state: 'running', sessionId, transcript, cwd: tmp, ts: Date.now() }));
  fs.writeFileSync(path.join(tmp, 'claude', 'sessions', `${suffix}.json`), JSON.stringify({ sessionId, pid: process.pid, version, name, startedAt: Date.now() }));
  return name;
}

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-switched-'));
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  for (const d of ['data/accounts', 'state', 'home', 'claude/projects/p', 'claude/sessions']) fs.mkdirSync(path.join(tmp, d), { recursive: true });
  fs.writeFileSync(path.join(tmp, 'relay.sh'), `printf '%s\\0' "$2" >> ${path.join(tmp, 'relayed')}\n`);
  fs.writeFileSync(path.join(tmp, 'claude', '.credentials.json'), JSON.stringify(credentials('tok-one')), { mode: 0o600 });
  fs.writeFileSync(path.join(tmp, 'data', 'accounts', `${TWO.uuid}.json`), JSON.stringify({
    slug: TWO.uuid, email: TWO.email, accountUuid: TWO.uuid, credentials: credentials('tok-two'), savedAt: Math.floor(Date.now() / 1000),
  }), { mode: 0o600 });
  // Claude Code's own file, beside its folder.
  fs.writeFileSync(path.join(tmp, 'claude.json'), JSON.stringify({
    approvedAccountMoves: { [`oauth:${THREE}:${uuid('0f')}>oauth:${TWO.uuid}:${uuid('0f')}`]: true },
    oauthAccount: { accountUuid: ONE.uuid, emailAddress: ONE.email },
  }));
  const resets = new Date(Date.now() + 3600_000).toISOString();
  const usage = await endpoint((l) => ({ limits: [
    { kind: 'session', percent: l.session, severity: 'normal', resets_at: resets },
    { kind: 'weekly_all', percent: 5, severity: 'normal', resets_at: resets },
  ] }));
  const identity = await endpoint((l) => ({ account: { email_address: l.email, uuid: l.uuid } }));

  const logFile = path.join(tmp, 'daemon.log');
  const logFd = fs.openSync(logFile, 'a');
  PORT = await freePortInBlock(29740, PORT, 20);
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
      HUGINN_APPD_USAGE_URL: usage,
      HUGINN_APPD_OAUTH_ACCOUNT_URL: identity,
      HUGINN_APPD_PLAN_TTL_MS: '1000',
      HUGINN_APPD_TELEGRAM_SCRIPT: path.join(tmp, 'relay.sh'),
    },
    stdio: ['ignore', logFd, logFd],
  });
  daemon.on('error', (e) => { throw e; });
  await ownDaemon(daemon, () => readOr(logFile), PORT);
});

after(async () => {
  try { execFileSync('tmux', ['-L', TMUX_SOCK, 'kill-server'], { stdio: 'ignore' }); } catch { /* no server */ }
  await stopDaemon(daemon);
  for (const s of servers) s.close();
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('an automatic switch says which of the running sessions will stop for it', async () => {
  const build = session('build', '2.1.355', ONE.uuid);
  session('same', '2.1.355', TWO.uuid);
  session('agreed', '2.1.355', THREE);
  session('old', '2.1.322', ONE.uuid);
  for (const by = Date.now() + 60_000; !readOr(path.join(tmp, 'relayed'));) {
    if (Date.now() > by) throw new Error(`no notice\n${readOr(path.join(tmp, 'daemon.log')).slice(-3000)}`);
    // The switch is asked for by the settings: saving them has the daemon look at once.
    const r = await fetch(`http://127.0.0.1:${PORT}/v1/headroom/settings`, {
      method: 'PATCH', headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json' },
      body: JSON.stringify({ accountSwitch: { enabled: true, threshold: 95, margin: 20 } }),
    });
    assert.equal(r.status, 200);
    await wait(1_200);
  }
  assert.equal(active().accessToken, 'tok-two');
  const [text, ...more] = readOr(path.join(tmp, 'relayed')).split('\0').filter(Boolean);
  assert.deepEqual(more, []);
  assert.match(text.split('\n')[0], /switched Claude account$/);
  assert.match(text.split('\n')[1], /^one@example\.test hit 96% \(.*\) — now on two@example\.test at 10%\. /);
  assert.equal(text.split('%. ')[1], `1 running session (${build}) will stop at one of its next steps, and then ask how to go on. `
    + '1 on an older Claude Code keeps the old account until it restarts.');
});
