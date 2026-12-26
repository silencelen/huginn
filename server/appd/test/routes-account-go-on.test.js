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
// fixtures/fake-claude-account.js under the name `claude`, are named `goon-<pid>-*` and live on a PRIVATE `-L` socket.

const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const fs = require('node:fs');
const http = require('node:http');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');

let PORT = 29820 + (process.pid % 20);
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

/** A shell of somebody's with this [prompt]. The first word of the message is a command there, which leaves its mark in `ran`. */
const shell = (prompt) => {
  const rc = inTmp(`rc-${Buffer.from(prompt).toString('hex')}`);
  fs.writeFileSync(rc, `PS1='${prompt}'\nGo() { echo "Go $*" >> '${inTmp('ran')}'; }\n`);
  return `bash --noprofile --rcfile ${rc} -i`;
};
/** The stand-in for conversation [name] of `of`, as a command. */
function claude(name, account, more = {}) {
  const sessionId = crypto.randomUUID();
  const file = inTmp(`${name}.json`);
  of.set(name, { name, sessionId, transcript: inTmp('claude', 'projects', 'p', `${sessionId}.jsonl`), cwd: tmp, account, org: ORG,
    state: inTmp('state', PFX + name), config: inTmp('claude.json'), said: inTmp('said'), running: inTmp('claude', 'sessions'), ...more });
  fs.writeFileSync(file, JSON.stringify(of.get(name)));
  append(name, { type: 'session-owner', accountUuid: account, via: 'login' }, { type: 'user', message: { role: 'user', content: 'the task' } }, WORKS);
  return `env HG_FAKE_SESSION=${file} ${inTmp('claude-code', 'claude')} ${CLAUDE}`;
}
/**
 * A session at work, started with [account]. A shell with the prompt [behind] is left there once Claude Code has ended, as
 * `cc` starts a session; or somebody has typed it at a shell's prompt, [byHand]. With [through] it has a terminal of its
 * own, and `script` passes on what is typed.
 */
async function session(name, account, { behind = null, byHand = null, through = false, ...more } = {}) {
  const run = through ? `script -qc '${claude(name, account, more)}' /dev/null` : claude(name, account, more);
  const { sessionId, transcript, cwd, state } = of.get(name);
  sh(['new-session', '-d', '-s', PFX + name, '-c', tmp, '-x', '80', '-y', '24', byHand ? shell(byHand) : behind ? `${run}; exec ${shell(behind)}` : run]);
  of.get(name).pane = sh(['display-message', '-p', '-t', `=${PFX}${name}:`, '#{pane_id}']).trim();
  if (byHand) {
    await until(`${name}: its shell`, () => paneOf(name).includes(byHand.trim()));
    press(name, '-l', run);
    press(name, 'Enter');
  }
  // Not before that: a state from the second before a session's birth is another one's, of the same name.
  fs.writeFileSync(state, JSON.stringify({ state: 'running', sessionId, transcript, cwd, ts: Date.now() }));
  await until(`${name}: its prompt box`, () => paneOf(name).includes('auto mode on'));
}
/** The process of the stand-in for conversation [name], by its own word. */
const pidOf = (name) => (fs.readdirSync(inTmp('claude', 'sessions')).map((f) => JSON.parse(readOr(inTmp('claude', 'sessions', f)) || '{}'))
  .find((r) => r.sessionId === of.get(name).sessionId) || {}).pid;
/** The process [called] so that it was started by, however far up. */
const above = (name, called) => {
  for (let pid = pidOf(name); ;) {
    const [, comm, ppid] = /^\d+ \((.*)\) \S (\d+)/s.exec(readOr(`/proc/${pid}/stat`));
    if (comm === called) return pid;
    pid = Number(ppid);
  }
};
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
/** As a target of tmux, in a call of the daemon's: by its name, or by its pane. */
const target = (name) => `-t (=${PFX}${name}:|${of.get(name).pane})( |$)`;
/** What the daemon has typed into the session, or asked tmux to. */
const typedInto = (name) => readOr(inTmp('calls')).split('\n').filter((l) => /send-keys|paste-buffer/.test(l) && new RegExp(target(name)).test(l)).length;
/** Right before the daemon gives session [name] the message (`paste`) or its `Enter`, [happens], once: a script. When it fails, so does that call. */
function rightBefore(name, what, happens) {
  const call = what === 'paste' ? `paste-buffer .*${target(name)}` : `send-keys ${target(name).replace('( |$)', '')} Enter`;
  fs.writeFileSync(inTmp(`before-${name}`), `# ${call}\n${happens}\n`);
  fs.renameSync(inTmp(`before-${name}`), inTmp('before', name));
}
const happened = (name) => until(`${name}: the call that something happens before`, () => fs.existsSync(inTmp('begun', name)));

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
/** Those of [names] that stand in line. */
const inLine = (...names) => names.filter((n) => kept().next.some((x) => x.id === of.get(n).sessionId));
const wentOn = () => logged().split('\n').filter((l) => l.includes('go on by themselves'));
const ALERTS = () => inTmp('data', 'alerts.json');
const alertState = () => { try { return JSON.parse(readOr(ALERTS())); } catch { return {}; } };
/** The watcher whose notices reach the person has looked at the sessions, from now on. */
async function watched() {
  const since = Date.now() + 500;
  await until('a look of the watcher', () => alertState().prevAt > since);
}
async function start(gapMs = 300) {
  const from = logged().length;   // what the one before it has printed is no word of this one's
  const logFd = fs.openSync(inTmp('daemon.log'), 'a');
  PORT = await freePortInBlock(29820, PORT, 20);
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
  for (const d of ['data/accounts', 'state', 'home', 'bin', 'before', 'begun', 'claude-code', 'headroom', 'claude/projects/p', 'claude/sessions']) fs.mkdirSync(inTmp(d), { recursive: true });
  fs.symlinkSync(process.execPath, inTmp('claude-code', 'claude'));   // a program has the name it was started by
  // tmux as the daemon has it: what it is asked for goes to `calls`, after what is to happen right before it (rightBefore).
  const real = execFileSync('sh', ['-c', 'command -v tmux'], { encoding: 'utf8' }).trim();
  fs.writeFileSync(inTmp('bin', 'tmux'), `#!/bin/sh
for f in '${tmp}'/before/*; do
  [ -e "$f" ] && echo "$*" | grep -Eq -- "$(sed -n '1s/^# //p' "$f")" || continue
  mv "$f" '${tmp}/begun/' && { sh "${tmp}/begun/$(basename "$f")" || exit 1; }
done
echo "$*" >> '${tmp}/calls'
exec '${real}' "$@"
`, { mode: 0o755 });
  fs.writeFileSync(inTmp('relay.sh'), `printf '%s\\0' "$2" >> '${tmp}/relayed'\n`);   // bash <script> --message <text> …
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
  fs.writeFileSync(inTmp('go'), '');
  try { sh(['kill-server']); } catch { /* no server */ }
  await stopDaemon(daemon);
  for (const s of servers) s.close();
  const left = () => fs.readdirSync('/proc').filter((pid) => /^\d+$/.test(pid) && readOr(`/proc/${pid}/cmdline`).includes(tmp));
  // One that has a terminal of its own does not always end with the session's.
  await wait(500);
  for (const pid of left()) try { process.kill(Number(pid), 'SIGKILL'); } catch { /* it has ended */ }
  await until('each stand-in has ended with its terminal', () => !left().length, 20_000);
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
  await until('both in line', () => inLine('s1', 's2').length === 2);
  assert.equal((await api(`/v1/accounts/${THREE.uuid}/activate`, { method: 'POST', body: '{}' })).status, 200);
  await until('the switch looked at', () => kept().slug === THREE.uuid);
  fs.unlinkSync(inTmp('headroom', 'STOP'));
  await stopped(last, 'on-three');
  agree(last, THREE.uuid);
  await goesOn('on-three');
  assert.deepEqual([saidTo('s1', 's2'), inLine('s1', 's2')], [[], ['s1', 's2']]);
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

  rightBefore('k2', 'paste', `while [ ! -e '${tmp}/go' ]; do sleep 0.05; done; exit 1`);   // it does not come out of there
  await startForOne();
  await happened('k2');
  await kill();
  fs.writeFileSync(inTmp('go'), '');
  const { next, told } = kept();
  assert.deepEqual([next.map((n) => n.id), !!told[of.get('k2').sessionId]], [[of.get('k3').sessionId], true]);

  await start();
  await goesOn('k3');
  assert.deepEqual(saidTo('k1', 'k2', 'k3'), [`k1: ${MESSAGE}`, `k3: ${MESSAGE}`]);
  assert.equal(await needs('k2'), 'account', 'it waits for its person, as any that is stopped');
});

test('while one is sent on it is not said to need its person, however little of that the daemon has seen so far', async () => {
  const account = started(19);
  await Promise.all([session('n1', account), session('n2', account), session('n3', started(20))]);
  const names = ['n1', 'n2', 'n3'];
  await stop(...names);
  fs.writeFileSync(inTmp('headroom', 'STOP'), '');   // nobody goes on yet
  agree(account);
  await until('both in line', () => inLine('n1', 'n2').length === 2);
  const stops = () => (alertState().prev || {}).accountStops || {};
  await until('all three known to the watcher', () => names.every((n) => stops()[PFX + n]));

  // They have stood there for longer than the minute in which a notice waits for others that stop.
  await stopDaemon(daemon);
  const st = alertState();
  for (const n of names) st.prev.accountStops[PFX + n].seenAt -= 120_000;
  // And whatever was said of the ones before them is long ago: the next notice waits ten minutes after the last.
  for (const s of Object.values(st.prev.accountStops)) if (s.saidAt > 1) s.saidAt -= 3_600_000;
  fs.writeFileSync(ALERTS(), JSON.stringify(st));
  fs.unlinkSync(inTmp('headroom', 'STOP'));
  rightBefore('n1', 'paste', `until [ -e '${tmp}/type' ]; do sleep 0.05; done`);
  fs.writeFileSync(inTmp('n1.json.quiet'), '');
  await start();
  await happened('n1');                              // it is written down as told, and nothing is typed
  await watched();
  fs.writeFileSync(inTmp('type'), '');
  await goesOn('n1');                                // its hook has said so, and its transcript does not
  await watched();
  fs.unlinkSync(inTmp('n1.json.quiet'));
  await goesOn('n2');
  await watched();
  const relayed = readOr(inTmp('relayed')).split('\0').join('\n');
  assert.deepEqual(names.filter((n) => relayed.includes(PFX + n)), ['n3'], relayed);   // alone, or with others that stand there still
});

// ---- who has the pane in front --------------------------------------------------------------------
// The box of a Claude Code stays on the screen when that is not there any more, or not in front: the picture says nothing.
const RULE = '─'.repeat(70);
const HINT = '  ⏵⏵ auto mode on (shift+tab to cycle)';
/** What it shows instead of its empty prompt box. */
const VIEWS = {
  'shell-mode': `${RULE}\n! \n${RULE}\n  ! for shell mode\n`,
  'an-agent': `● Explore(Read the logs)\n\n${RULE}\n❯ \x1b[2mMessage @explore…\x1b[0m\n${RULE}\n${HINT}\n`,
  'the-transcript': `❯ the task\n\n● Next.\n${RULE}\n  Showing detailed transcript · ctrl+o to toggle\n`,
};
const PROMPTS = { arrow: '➜  ~ ', caret: '❯ ', dollar: '$ ' };
/** Somebody has begun a command there, and not sent it off. */
const beginsACommand = (name) => `touch '${tmp}/${name}-was-run'; echo `;
/** Its person has put it into the background (`←` in the empty box), and gone on to another one there: its row still names the first. */
const setAside = (name, now = true) => {
  const file = inTmp('claude', 'sessions', `${pidOf(name)}.json`);
  const { parkedJobId, ...at } = JSON.parse(readOr(file));
  fs.writeFileSync(file, JSON.stringify({ ...at, ...(now && { parkedJobId: 'job-1' }) }));
};
/** Its Claude Code is stopped, as by Ctrl+Z. */
const putAside = async (name) => { process.kill(pidOf(name), 'SIGSTOP'); await until(`${name}: its shell`, () => paneOf(name).includes('Stopped')); };
const windowWith = (name, command) => sh(['new-window', '-t', `=${PFX}${name}:`, '-c', tmp, command]);
const closeWindow = (name) => sh(['kill-window', '-t', `=${PFX}${name}:`]);
const backInFront = (name) => { press(name, 'C-u'); press(name, '-l', 'fg'); press(name, 'Enter'); };
/** A permission is asked for, and its person says no. */
const asks = async (name) => { fs.writeFileSync(inTmp(`${name}.json.dialog`), ''); await until(`${name}: the question`, () => paneOf(name).includes('Do you want to proceed?')); };
const saysNo = (name) => press(name, 'Escape');
/** Where the message, or its Enter, has got to that is no Claude Code at its prompt box. */
const strays = (names) => [readOr(inTmp('ran')), ...names.flatMap((n) => [
  fs.existsSync(inTmp(`${n}-was-run`)) ? `${n}: a shell has run what its person had begun` : '',
  readOr(inTmp(`${n}.json.edited`)) && `${n}: the editor got ${readOr(inTmp(`${n}.json.edited`))}`,
  readOr(inTmp(`${n}.json.answered`)).includes('APPROVED') ? `${n}: that was a yes to what is asked` : '',
  ...said().filter((l) => l.startsWith(`${n}!`)),
])].filter(Boolean);

test('it goes only where Claude Code itself has the pane in front, at its empty prompt box; the others wait for that, and stay shown as stopped', async () => {
  const [account, end] = [15, 16].map(started);
  /** name -> how its session is made, what happens there once it has stopped, and what brings Claude Code back, if anything does. */
  const cases = {
    ...Object.fromEntries(Object.entries(PROMPTS).flatMap(([p, prompt]) => [
      [`killed-${p}`, [{ behind: prompt }, async (n) => {
        process.kill(pidOf(n), 'SIGKILL');
        await until(`${n}: its shell`, () => paneOf(n).includes('Killed'));
        press(n, '-l', beginsACommand(n));
      }]],
      [`aside-${p}`, [{ byHand: prompt }, async (n) => { await putAside(n); press(n, '-l', beginsACommand(n)); }, backInFront]],
    ])),
    frozen: [{ behind: '$ ' }, async (n) => { process.kill(pidOf(n), 'SIGSTOP'); }, (n) => { process.kill(pidOf(n), 'SIGCONT'); }],
    'passed-on': [{ behind: '$ ', through: true }, async (n) => { process.kill(above(n, 'script'), 'SIGSTOP'); }, (n) => { process.kill(above(n, 'script'), 'SIGCONT'); }],
    window: [{}, async (n) => { windowWith(n, shell('❯ ')); await until(`${n}: the other window`, () => !paneOf(n).includes(RULE)); press(n, '-l', beginsACommand(n)); }, closeWindow],
    'another-claude': [{}, async (n) => { windowWith(n, claude('its-neighbour', account)); await until(`${n}: the other window`, () => of.get('its-neighbour') && pidOf('its-neighbour') && paneOf(n).includes(HINT)); }, closeWindow],
    'a-new-claude': [{}, async (n) => { windowWith(n, claude('new-neighbour', account, { running: null })); await until(`${n}: the other window`, () => !paneOf(n).includes(RULE)); await until(`${n}: its box`, () => paneOf(n).includes(HINT)); }, closeWindow],
    editor: [{}, async (n) => { fs.writeFileSync(inTmp(`${n}.json.editor`), ''); await until('the editor', () => fs.existsSync(inTmp(`${n}.json.edited`))); }, (n) => { fs.unlinkSync(inTmp(`${n}.json.editor`)); }],
    scrolled: [{}, async (n) => { sh(['copy-mode', '-t', `=${PFX}${n}:`]); }, (n) => { press(n, '-X', 'cancel'); }],
    'a-question': [{}, asks, saysNo],
    'in-the-background': [{}, async (n) => setAside(n), (n) => setAside(n, false)],
    ...Object.fromEntries(Object.entries(VIEWS).map(([v, view]) => [v, [{}, async (n) => {
      fs.writeFileSync(inTmp(`${n}.json.view`), view);
      await until(`${n}: it on the screen`, () => paneOf(n).includes(view.trimEnd().split('\n').at(-1)));
    }, (n) => { fs.unlinkSync(inTmp(`${n}.json.view`)); }]])),
  };
  const names = Object.keys(cases);
  await Promise.all([...names.map((n) => session(n, account, cases[n][0])), session('end', end)]);
  await stop(...names, 'end');
  for (const [n, [, happens]] of Object.entries(cases)) await happens(n);
  agree([account, end]);
  await goesOn('end');                               // it stopped last, so each of the others has had its turn before
  assert.deepEqual([strays(names), names.filter((n) => saidTo(n).length || paneOf(n).includes('Go on'))], [[], []], 'nothing is typed');
  assert.deepEqual(names.filter((n) => typedInto(n)), [], 'nor tried');
  assert.deepEqual(inLine(...names), names, 'each of them waits');
  const rows = (await api('/v1/sessions')).body.sessions;
  assert.deepEqual(names.filter((n) => rows.find((r) => r.name === PFX + n).needs !== 'account'), []);

  const back = names.filter((n) => cases[n][2]);
  for (const n of back) cases[n][2](n);
  await goesOn(...back);
  assert.deepEqual([strays(names), said().filter((l) => /neighbour/.test(l))], [[], []]);
  for (const n of back) assert.deepEqual(saidTo(n), [`${n}: ${MESSAGE}`]);
  assert.deepEqual(names.filter((n) => typedInto(n)).sort(), back.sort());
});

test('what changes in a pane after the daemon has looked at it, right before the message is typed or sent off', async () => {
  const [account, end] = [17, 18].map(started);
  const mux = `'${execFileSync('sh', ['-c', 'command -v tmux'], { encoding: 'utf8' }).trim()}' -L ${TMUX_SOCK}`;
  const at = (n) => `-t '=${PFX}${n}:'`;
  const shows = (n, what) => `until ${mux} capture-pane -p ${at(n)} | grep -q '${what}'; do sleep 0.02; done`;
  const begins = (n) => `${mux} send-keys ${at(n)} -l "${beginsACommand(n)}"; ${shows(n, 'was-run')}`;
  const stops = (n) => `kill -STOP ${pidOf(n)}; ${shows(n, 'Stopped')}; ${begins(n)}`;
  const otherWindow = (n) => `${mux} new-window ${at(n)} "${shell('❯ ')}"; until ! ${mux} capture-pane -p ${at(n)} | grep -q '${RULE}'; do sleep 0.02; done; ${begins(n)}`;
  const question = (n) => `touch '${tmp}/${n}.json.dialog'; ${shows(n, 'Do you want')}`;
  const parked = (n) => `sed -i 's/^{/{"parkedJobId":"job-1",/' '${tmp}/claude/sessions/${pidOf(n)}.json'`;
  const cleared = (n) => `sed -i 's/${of.get(n).sessionId}/${crypto.randomUUID()}/' '${tmp}/claude/sessions/${pidOf(n)}.json'`;   // `/clear`: the same process
  const cases = {
    'aside-1': ['paste', stops, { byHand: '❯ ' }], 'window-1': ['paste', otherWindow], 'draft-1': ['paste', (n) => `${mux} send-keys ${at(n)} -l 'half a '; ${shows(n, 'half a')}`], 'asks-1': ['paste', question],
    'cleared-1': ['paste', cleared], 'parked-1': ['paste', parked],
    'aside-2': ['Enter', stops, { byHand: '❯ ' }], 'window-2': ['Enter', otherWindow], 'asks-2': ['Enter', question],
  };
  const names = Object.keys(cases);
  await Promise.all([...names.map((n) => session(n, account, cases[n][2])), session('end-2', end)]);
  await stop(...names, 'end-2');
  for (const [n, [what, happens]] of Object.entries(cases)) rightBefore(n, what, happens(n));
  agree([account, end]);
  for (const n of names) await happened(n);
  await goesOn('end-2', 'window-1', 'window-2');       // it is Claude Code's pane that the message is for, in front or not
  assert.deepEqual(strays(names), []);
  assert.deepEqual(saidTo('aside-1', 'draft-1', 'asks-1', 'cleared-1', 'parked-1', 'aside-2', 'asks-2'), []);
  assert.deepEqual(inLine(...names), ['aside-1', 'draft-1', 'asks-1'], 'they wait');
  assert.deepEqual(['aside-1', 'draft-1', 'asks-1'].filter((n) => paneOf(n).includes('Go on')), []);
  for (const n of ['aside-1', 'draft-1', 'asks-1', 'cleared-1', 'parked-1', 'aside-2']) assert.equal(await needs(n), 'account', n);

  backInFront('aside-1');
  press('draft-1', 'C-u');
  saysNo('asks-1');
  saysNo('asks-2');
  await goesOn('aside-1', 'draft-1', 'asks-1', 'asks-2');
  assert.deepEqual([strays(names), names.filter((n) => saidTo(n).length > 1)], [[], []]);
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
