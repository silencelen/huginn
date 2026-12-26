'use strict';
// One session is answered with "Continue, and don't ask again", and the others that were started with the same account
// go on by themselves, against a real daemon, a private tmux and a stand-in for Claude Code in each session: the
// daemon sees the answer in Claude Code's own file and types the one message, through each session's own queue.
//
// What happened is read from the stand-ins, in the order in which it reached them. That something does NOT happen is
// asked once a later answer has set another session going: by then the daemon has been through all of them.
//
// SAFETY: all logins are made up, and usage and identity come from servers of the test's own on this host. Never
// touches a real session, never starts a real `claude`, never reaches a real relay: the sessions run
// fixtures/fake-claude-account.js, are named `goon-<pid>-*` and live on a PRIVATE `-L` socket.

const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const fs = require('node:fs');
const http = require('node:http');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');

let PORT = 29800 + (process.pid % 20);
const { freePortInBlock, ownDaemon } = require('./daemon-port');
require('./retry-fetch');
const { stopDaemon } = require('./stop-daemon');
const PFX = `goon-${process.pid}-`;
const TMUX_SOCK = `huginn-goon-${process.pid}`;
const CLAUDE = path.join(__dirname, 'fixtures', 'fake-claude-account.js');
const MESSAGE = 'Go on from where you stopped.';
const uuid = (n) => `00000000-0000-4000-8000-0000000000${n}`;
const [ORG, OTHER_ORG] = [uuid('0f'), uuid('1f')];
/** The saved logins of the host, which is signed in to the first. */
const LOGINS = { 'tok-two': { email: 'two@example.test', uuid: uuid('b2') }, 'tok-three': { email: 'three@example.test', uuid: uuid('c3') } };
const [TWO, THREE] = Object.values(LOGINS);
/** Accounts that sessions were started with: each answer needs a pair of its own. */
const started = (n) => uuid(`${n}`.padStart(2, 'd'));

let tmp, token, daemon, env;
const servers = [];
const sh = (args) => execFileSync('tmux', ['-L', TMUX_SOCK, ...args], { encoding: 'utf8' });
const wait = (ms) => new Promise((r) => { setTimeout(r, ms); });
const readOr = (f) => { try { return fs.readFileSync(f, 'utf8'); } catch { return ''; } };
const inTmp = (...p) => path.join(tmp, ...p);
const logged = () => readOr(inTmp('daemon.log'));
const until = async (what, is, ms = 90_000) => {
  for (const by = Date.now() + ms; ;) {
    const v = await is();
    if (v) return v;
    if (Date.now() > by) throw new Error(`never: ${what}\n${said().join('\n')}\n${logged().slice(-2500)}`);
    await wait(50);
  }
};
async function api(pathname, init = {}) {
  const res = await fetch(`http://127.0.0.1:${PORT}${pathname}`, { ...init, headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json' } });
  let body = null;
  try { body = await res.json(); } catch { /* no body */ }
  return { status: res.status, body };
}
const credentials = (name) => ({ claudeAiOauth: { accessToken: name, refreshToken: `refresh-${name}`, expiresAt: Date.now() + 24 * 3600_000, subscriptionType: 'max', scopes: ['user:profile'] } });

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

// ---- the sessions, and what happens to them -------------------------------------------------------
const of = new Map();   // name -> { sessionId, transcript, … }: fixtures/fake-claude-account.js
const REFUSAL = JSON.parse(readOr(path.join(__dirname, 'fixtures', 'transcripts', 'account-refused.jsonl')).trimEnd().split('\n').at(-1));
delete REFUSAL.timestamp;
delete REFUSAL.sessionId;
const WORKS = { type: 'assistant', message: { role: 'assistant', model: 'claude-opus-5', stop_reason: 'tool_use', content: [{ type: 'text', text: 'Next.' }] } };
const append = (name, ...records) => fs.appendFileSync(of.get(name).transcript, records.map((r) => `${JSON.stringify({ timestamp: new Date().toISOString(), sessionId: of.get(name).sessionId, ...r })}\n`).join(''));
const paneOf = (name) => sh(['capture-pane', '-p', '-t', `=${PFX}${name}:`]);
const press = (name, ...keys) => sh(['send-keys', '-t', `=${PFX}${name}:`, ...keys]);

/** A session at work, started with [account]. */
async function session(name, account, more = {}) {
  const sessionId = crypto.randomUUID();
  const file = inTmp(`${name}.json`);
  of.set(name, { name, sessionId, transcript: inTmp('claude', 'projects', 'p', `${sessionId}.jsonl`), cwd: tmp, account, org: ORG,
    state: inTmp('state', PFX + name), config: inTmp('claude.json'), said: inTmp('said'), ...more });
  fs.writeFileSync(file, JSON.stringify(of.get(name)));
  append(name, { type: 'session-owner', accountUuid: account, via: 'login' }, { type: 'user', message: { role: 'user', content: 'the task' } }, WORKS);
  sh(['new-session', '-d', '-s', PFX + name, '-c', tmp, '-x', '80', '-y', '24', `env HG_FAKE_SESSION=${file} ${process.execPath} ${CLAUDE}`]);
  // Not before that: a state from the second before a session's birth is another one's, of the same name.
  fs.writeFileSync(inTmp('state', PFX + name), JSON.stringify({ state: 'running', sessionId, transcript: of.get(name).transcript, cwd: tmp, ts: Date.now() }));
  await until(`${name}: its prompt box`, () => paneOf(name).includes('❯'));
}
const row = async (name) => (await api('/v1/sessions')).body.sessions.find((s) => s.name === PFX + name);
const needs = async (name) => (await row(name)).needs;
/** Claude Code stops them over their account, one after the other, and the daemon has seen it. */
async function stop(...names) {
  for (const name of names) { append(name, REFUSAL); await wait(5); }
  for (const name of names) await until(`${name}: stopped`, async () => await needs(name) === 'account');
}
/** Sessions that were started with [account] and stopped, in this order. */
async function stopped(account, ...names) {
  await Promise.all(names.map((n) => session(n, account)));
  await stop(...names);
}
/** What reached the sessions, in the order of events: `a: <message>`, `a?` when its question came up. */
const said = () => readOr(inTmp('said')).split('\n').filter(Boolean);
/** The same for these alone. */
const saidTo = (...names) => said().filter((l) => names.includes(l.split(/[:?]/)[0]));
const goesOn = (...names) => until(`${names.join(', ')}: the message`, () => names.every((n) => said().includes(`${n}: ${MESSAGE}`)));
/** What the daemon has typed into the session. */
const typedInto = (name) => readOr(inTmp('calls')).split('\n').filter((l) => /send-keys|paste-buffer/.test(l) && l.includes(`=${PFX}${name}:`)).length;

/** Somebody has answered for good, in sessions that were started with these accounts. */
function agree(from, to = TWO.uuid) {
  const config = JSON.parse(readOr(inTmp('claude.json')));
  config.approvedAccountMoves = { ...config.approvedAccountMoves, ...Object.fromEntries([from].flat().map((a) => [`oauth:${a}:${ORG}>oauth:${to}:${ORG}`, true])) };
  fs.writeFileSync(inTmp('claude.json.new'), JSON.stringify(config));
  fs.renameSync(inTmp('claude.json.new'), inTmp('claude.json'));
}
/** The person sends session [name] a message in its terminal, and answers the question that it brings up with the last row. */
async function answeredForGood(name) {
  press(name, '-l', 'go on');
  press(name, 'Enter');
  await until(`${name}: the question`, () => said().includes(`${name}?`) && paneOf(name).includes('enter to confirm'));
  press(name, 'Down', 'Down', 'Down');
  await until(`${name}: the caret on its last row`, () => /❯ Continue, and/.test(paneOf(name)));
  press(name, 'Enter');
  await until(`${name}: that it goes on`, () => said().includes(`${name}: go on`));
}

// ---- the daemon ------------------------------------------------------------------------------------
const kept = () => ({ moves: [], next: [], told: {}, ...JSON.parse(readOr(inTmp('data', 'account-choice.json')) || '{}') });
const wentOn = () => logged().split('\n').filter((l) => l.includes('go on by themselves'));
async function start(gapMs = 300) {
  const from = logged().length;   // what the one before it has printed is no word of this one's
  const logFd = fs.openSync(inTmp('daemon.log'), 'a');
  PORT = await freePortInBlock(29800, PORT, 20);
  daemon = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
    env: { ...env, HUGINN_APPD_PORT: String(PORT), HUGINN_APPD_GO_ON_GAP_MS: String(gapMs) }, stdio: ['ignore', logFd, logFd],
  });
  daemon.on('error', (e) => { throw e; });
  await ownDaemon(daemon, () => logged().slice(from), PORT);
}
/** No goodbye: whatever it was in the middle of stays as it is. */
async function kill() {
  const gone = new Promise((r) => { daemon.once('exit', r); });
  daemon.kill('SIGKILL');
  await gone;
}

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-goon-'));
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(inTmp('token'), token, { mode: 0o600 });
  for (const d of ['data/accounts', 'state', 'home', 'bin', 'headroom', 'claude/projects/p', 'claude/sessions']) fs.mkdirSync(inTmp(d), { recursive: true });
  // tmux as the daemon has it: what it is asked for goes to `calls`, and a paste into the session that `block` names
  // stays out for as long as that file is there, and is lost then.
  const real = execFileSync('sh', ['-c', 'command -v tmux'], { encoding: 'utf8' }).trim();
  fs.writeFileSync(inTmp('bin', 'tmux'), `#!/bin/sh
echo "$*" >> '${tmp}/calls'
if [ -e '${tmp}/block' ]; then
  case "$*" in *paste-buffer*"=$(cat '${tmp}/block'):"*)
    touch '${tmp}/blocked'
    while [ -e '${tmp}/block' ]; do sleep 0.05; done
    exit 1;;
  esac
fi
exec '${real}' "$@"
`, { mode: 0o755 });
  fs.writeFileSync(inTmp('relay.sh'), 'exit 0\n');
  fs.writeFileSync(inTmp('claude', '.credentials.json'), JSON.stringify(credentials('tok-two')), { mode: 0o600 });
  const identityBlock = ({ email, uuid: accountUuid }) => ({ accountUuid, emailAddress: email });
  fs.writeFileSync(inTmp('claude.json'), JSON.stringify({ oauthAccount: identityBlock(TWO) }));
  for (const [name, l] of Object.entries(LOGINS)) {
    fs.writeFileSync(inTmp('data', 'accounts', `${l.uuid}.json`), JSON.stringify({
      slug: l.uuid, email: l.email, accountUuid: l.uuid, oauthAccount: identityBlock(l), credentials: credentials(name), savedAt: Math.floor(Date.now() / 1000),
    }), { mode: 0o600 });
  }
  const usage = await endpoint(() => ({ limits: [{ kind: 'session', percent: 5, severity: 'normal', resets_at: new Date(Date.now() + 3600_000).toISOString() }] }));
  const identity = await endpoint((l) => ({ account: { email_address: l.email, uuid: l.uuid } }));
  env = {
    ...process.env,
    PATH: `${inTmp('bin')}:${process.env.PATH}`,
    HOME: inTmp('home'),
    HUGINN_APPD_BIND: '127.0.0.1',
    HUGINN_APPD_CLAUDE_DIR: path.join(tmp, 'claude'),
    HUGINN_USAGE_CCUSAGE: '0',
    HUGINN_APPD_DATA: inTmp('data'),
    HUGINN_HEADROOM_DIR: inTmp('headroom'),
    HUGINN_APPD_TOKEN_FILE: inTmp('token'),
    HUGINN_APPD_STATE_DIR: inTmp('state'),
    HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
    HUGINN_APPD_WORKDIR: tmp,
    HUGINN_APPD_USAGE_URL: usage,
    HUGINN_APPD_OAUTH_ACCOUNT_URL: identity,
    HUGINN_APPD_PLAN_TTL_MS: '1000',
    HUGINN_APPD_STARTUP_GRACE_MS: '0',
    HUGINN_APPD_GO_ON_LOOK_MS: '100',
    HUGINN_APPD_TELEGRAM_SCRIPT: inTmp('relay.sh'),
  };
  await start();
});

after(async () => {
  try { fs.unlinkSync(inTmp('block')); } catch { /* not there */ }
  try { sh(['kill-server']); } catch { /* no server */ }
  await stopDaemon(daemon);
  for (const s of servers) s.close();
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('one is answered for good in its terminal, and the others from that account go on, one after the other', async () => {
  const account = started(1);
  const all = ['a', 'draft', 'b', 'mine', 'off', 'third', 'c'];
  await Promise.all(all.map((n) => session(n, n === 'third' ? started(2) : account, { draft: { typed: 'half a sentence' }, mine: { typed: 'my own words' } }[n])));
  assert.equal((await api(`/v1/sessions/${PFX}off/meta`, { method: 'POST', body: JSON.stringify({ autoResume: false }) })).status, 200);
  await stop(...all);
  await answeredForGood('a');
  await goesOn('b', 'c');
  assert.deepEqual(said(), ['a?', 'a: go on', `b: ${MESSAGE}`, `c: ${MESSAGE}`], 'the two with something in their box wait, and hold nobody up');
  for (const n of ['a', 'b', 'c']) await until(`${n}: nothing is needed`, async () => await needs(n) === undefined);
  assert.equal(typedInto('a'), 0, 'its question is answered by its person alone');

  press('draft', 'C-u');
  await goesOn('draft');
  press('mine', 'Enter');
  await until('that nobody waits any more', () => kept().next.length === 0);
  assert.deepEqual(saidTo('mine', 'off', 'third'), ['mine: my own words']);
  assert.equal(typedInto('mine'), 0);
  assert.deepEqual([await needs('off'), await needs('third')], ['account', 'account']);
  assert.equal(wentOn().length, 1, wentOn().join('\n'));
  assert.doesNotMatch(wentOn()[0], /@/);
  // What the switched-off one was not told it is not told by the next answer either.
  await answeredForGood('third');
  assert.deepEqual(saidTo('off'), []);
});

test('two answers in one second set both groups going; one from before sets nobody; a question that is up is left alone', async () => {
  const [one, two, before3, last] = [3, 4, 5, 6].map(started);
  await stopped(last, 'last');                     // while one is stopped, the daemon looks
  agree(before3);
  await until('that answer known', () => kept().moves.some((p) => p.startsWith(before3)));
  await Promise.all([session('p1', one), session('p2', one), session('asks', one), session('other-org', one, { org: OTHER_ORG }), session('q1', two), session('from-before', before3)]);
  await stop('p1', 'asks', 'q1', 'other-org', 'p2', 'from-before');
  press('asks', '-l', 'what now');
  press('asks', 'Enter');
  await until('its question', () => said().includes('asks?'));
  agree([one, two]);
  await goesOn('p1', 'q1', 'p2');
  // The pair is kept by organisation as well, so this one's question comes up all the same. It is its person's.
  await until('the other organisation asks', () => said().includes('other-org?'));
  const typed = typedInto('other-org');
  agree(last);
  await goesOn('last');
  assert.deepEqual(saidTo('p1', 'q1', 'p2').map((l) => l.split(':')[0]), ['p1', 'q1', 'p2'], 'in the order they stopped');
  assert.deepEqual(saidTo('asks', 'other-org', 'from-before'), ['asks?', 'other-org?']);
  assert.deepEqual([typedInto('asks'), typedInto('other-org')], [0, typed]);
  assert.ok(!wentOn().some((l) => l.includes(`${PFX}asks`)), 'nor is it said that it goes on');
  assert.deepEqual([await needs('from-before'), (await row('other-org')).state], ['account', 'attention']);
});

test('one that stops again right after it, or later on, is left alone', async () => {
  const [account, last] = [7, 8].map(started);
  await Promise.all([session('refused', account, { refusal: REFUSAL }), session('later', account)]);
  await stop('refused', 'later');
  agree(account);
  await goesOn('refused', 'later');
  await until('later: at rest', async () => await needs('later') === undefined);
  append('later', WORKS);
  await stop('later');
  await until('refused: stopped once more', async () => await needs('refused') === 'account');
  await stopped(last, 'again-last');
  agree(last);
  await goesOn('again-last');
  assert.deepEqual(saidTo('refused', 'later'), [`refused: ${MESSAGE}`, `later: ${MESSAGE}`]);
  assert.deepEqual([await needs('refused'), await needs('later')], ['account', 'account']);
});

test('after a second switch in the middle the rest wait until the host is back on the account that was answered for', async () => {
  const [account, last] = [9, 10].map(started);
  await stopped(account, 's1', 's2');
  fs.writeFileSync(inTmp('headroom', 'STOP'), '');   // new work is held: nobody goes on
  agree(account);
  const inLine = () => ['s1', 's2'].filter((n) => kept().next.some((x) => x.id === of.get(n).sessionId));
  await until('both in line', () => inLine().length === 2);
  assert.equal((await api(`/v1/accounts/${THREE.uuid}/activate`, { method: 'POST', body: '{}' })).status, 200);
  await until('the switch looked at', () => kept().slug === THREE.uuid);
  fs.unlinkSync(inTmp('headroom', 'STOP'));
  await stopped(last, 'on-three');
  agree(last, THREE.uuid);
  await goesOn('on-three');
  assert.deepEqual([saidTo('s1', 's2'), inLine()], [[], ['s1', 's2']]);
  assert.equal((await api(`/v1/accounts/${TWO.uuid}/activate`, { method: 'POST', body: '{}' })).status, 200);
  await goesOn('s1', 's2');
});

test('the daemon is killed between two of them, and between the note and the message: nobody gets a second one', async () => {
  const account = started(11);
  await stopped(account, 'k1', 'k2', 'k3');
  await stopDaemon(daemon);
  agree(account);                                    // answered while it was down
  /** The first in line has its turn at once, the next one in an hour. */
  const startForOne = () => {
    fs.writeFileSync(inTmp('data', 'account-choice.json'), JSON.stringify({ ...kept(), toldAt: 0 }));
    return start(3600_000);
  };
  await startForOne();
  await goesOn('k1');
  await kill();

  fs.writeFileSync(inTmp('block'), `${PFX}k2`);
  await startForOne();
  await until('the paste into k2', () => fs.existsSync(inTmp('blocked')));
  await kill();
  fs.unlinkSync(inTmp('block'));
  const { next, told } = kept();
  assert.deepEqual([next.map((n) => n.id), !!told[of.get('k2').sessionId]], [[of.get('k3').sessionId], true]);

  await start();
  await goesOn('k3');
  assert.deepEqual(saidTo('k1', 'k2', 'k3'), [`k1: ${MESSAGE}`, `k3: ${MESSAGE}`]);
  assert.equal(await needs('k2'), 'account', 'it waits for its person, as any that is stopped');
});

test('one that stopped more than a day ago waits for its person, though the daemon has only just seen it', async () => {
  const account = started(14);
  await Promise.all([session('yesterday', account), session('an-hour-ago', account)]);
  for (const [name, hours] of [['yesterday', 25], ['an-hour-ago', 1]]) {
    const { state, sessionId, transcript, cwd } = of.get(name);
    append(name, { ...REFUSAL, timestamp: new Date(Date.now() - hours * 3600_000).toISOString() });
    fs.writeFileSync(state, JSON.stringify({ state: 'idle', sessionId, transcript, cwd, ts: Date.now() }));   // and that turn is over
  }
  for (const name of ['yesterday', 'an-hour-ago']) await until(`${name}: stopped`, async () => await needs(name) === 'account');
  agree(account);
  await goesOn('an-hour-ago');                       // the one that stopped first would have had its turn before
  assert.deepEqual([saidTo('yesterday'), typedInto('yesterday'), await needs('yesterday')], [[], 0, 'account']);
  assert.ok(!wentOn().some((l) => l.includes(`${PFX}yesterday`)), 'nor is it said that it goes on');
});

test('the first start of this version, on what an older one left, wakes nobody', async () => {
  const [old, last] = [12, 13].map(started);
  await stopped(old, 'days-ago');
  await stopDaemon(daemon);
  agree(old);
  const { slug, account, at, open } = kept();
  fs.writeFileSync(inTmp('data', 'account-choice.json'), JSON.stringify({ slug, account, at, open }));
  await start();
  await stopped(last, 'today');
  agree(last);
  await goesOn('today');
  assert.deepEqual([saidTo('days-ago'), await needs('days-ago')], [[], 'account']);
});
