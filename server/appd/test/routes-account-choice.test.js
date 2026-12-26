'use strict';
// Sessions that sat idle while the account was switched, against a real daemon with saved logins. Claude Code does not
// stop such a session: its first message brings up the question of how it goes on, and no hook may say so. So its pane
// is looked at until the choice is made, and its person hears of the question. Not where nothing was switched, not at a
// session that the switch does not concern, and not in the middle of a turn.
//
// SAFETY: all logins are made up, and usage and identity come from servers of the test's own on this host. Never
// touches a real session, never starts a real `claude`, never reaches a real relay: the sessions run
// fixtures/fake-claude-bp.js and fixtures/fake-account-dialog.js, are named `choice-<pid>-*` and live on a PRIVATE `-L`
// socket, and the relay is a script in the test's own folder.

const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const fs = require('node:fs');
const http = require('node:http');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');

let PORT = 29780 + (process.pid % 20);
const { freePortInBlock, ownDaemon } = require('./daemon-port');
require('./retry-fetch');
const { stopDaemon } = require('./stop-daemon');
const PFX = `choice-${process.pid}`;
const TMUX_SOCK = `huginn-choice-${process.pid}`;
const BOX = path.join(__dirname, 'fixtures', 'fake-claude-bp.js');
const QUESTION = path.join(__dirname, 'fixtures', 'fake-account-dialog.js');
const HELD_READS = path.join(__dirname, 'fixtures', 'held-reads.js');
const uuid = (n) => `00000000-0000-4000-8000-0000000000${n}`;
const LOGINS = {
  'tok-one': { email: 'one@example.test', uuid: uuid('a1') },
  'tok-two': { email: 'two@example.test', uuid: uuid('b2') },
  'tok-three': { email: 'three@example.test', uuid: uuid('c3') },
};
const [ONE, TWO, THREE] = Object.values(LOGINS);

let tmp, token, daemon, env;
const servers = [];
const sh = (args) => execFileSync('tmux', ['-L', TMUX_SOCK, ...args], { encoding: 'utf8' });
const wait = (ms) => new Promise((r) => { setTimeout(r, ms); });
const readOr = (f) => { try { return fs.readFileSync(f, 'utf8'); } catch { return ''; } };
const logged = () => readOr(path.join(tmp, 'daemon.log'));
const until = async (what, is, ms = 30_000) => {
  for (const by = Date.now() + ms; ;) {
    const v = await is();
    if (v) return v;
    if (Date.now() > by) throw new Error(`never: ${what}\n${logged().slice(-2000)}`);
    await wait(50);
  }
};
async function api(pathname, init = {}) {
  const res = await fetch(`http://127.0.0.1:${PORT}${pathname}`, {
    ...init, headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json' },
  });
  let body = null;
  try { body = await res.json(); } catch { /* no body */ }
  return { status: res.status, body };
}
const credentials = (name) => ({ claudeAiOauth: { accessToken: name, refreshToken: `refresh-${name}`, expiresAt: Date.now() + 24 * 3600_000, subscriptionType: 'max', scopes: ['user:profile'] } });
const signIn = (name) => fs.writeFileSync(path.join(tmp, 'claude', '.credentials.json'), JSON.stringify(credentials(name)), { mode: 0o600 });
/** Claude Code's own file, with the pair of accounts that was answered with "don't ask again". */
const agreed = (...pairs) => fs.writeFileSync(path.join(tmp, 'claude.json'), JSON.stringify({
  approvedAccountMoves: Object.fromEntries(pairs.map(([a, b]) => [`oauth:${a.uuid}:${uuid('0f')}>oauth:${b.uuid}:${uuid('0f')}`, true])),
}));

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

// ---- a session, and what happens to it ----------------------------------------------------------
const of = new Map();   // name -> { sessionId, transcript }
const append = (name, ...records) => fs.appendFileSync(of.get(name).transcript, records.map((r) => `${JSON.stringify({ timestamp: new Date().toISOString(), sessionId: of.get(name).sessionId, ...r })}\n`).join(''));
const message = { type: 'user', message: { role: 'user', content: 'go on' } };
const REFUSAL = JSON.parse(readOr(path.join(__dirname, 'fixtures', 'transcripts', 'account-refused.jsonl')).trimEnd().split('\n').at(-1));
delete REFUSAL.timestamp;
delete REFUSAL.sessionId;
const answer = (stop) => ({ type: 'assistant', message: { role: 'assistant', model: 'claude-opus-5', stop_reason: stop, content: [{ type: 'text', text: 'Done.' }] } });
/** An answer that is certainly after the question: one from the second in which that was seen is not told from what was before it. */
const answered = (stop) => ({ ...answer(stop), timestamp: new Date(Date.now() + 2_000).toISOString() });
/** What the title hook has written for the session. */
const hookSays = (name, state) => fs.writeFileSync(path.join(tmp, 'state', name), JSON.stringify({ state, ...of.get(name), cwd: tmp, ts: Date.now() }));
const submittedIn = (name) => readOr(path.join(tmp, `${name}.submitted`)).split('\n').filter(Boolean).map((l) => JSON.parse(l));
const paneOf = (name) => sh(['capture-pane', '-p', '-t', `=${name}:`]);
const program = (name, file) => `env HG_FAKE_CLAUDE_OUT=${path.join(tmp, `${name}.submitted`)} ${process.execPath} ${file}`;
/** The session's pane shows Claude Code's question, or its prompt box again. */
async function screen(name, file) {
  sh(['respawn-pane', '-k', '-t', `=${name}:`, program(name, file)]);
  await until(`${name}: ${path.basename(file)}`, () => paneOf(name).includes(file === QUESTION ? 'enter to confirm' : '❯'));
}
/** The session's pane shows neither of the two, as a screen does while it is drawn again. */
async function neither(name) {
  sh(['respawn-pane', '-k', '-t', `=${name}:`, 'echo one moment; exec sleep 600']);
  await until(`${name}: something else`, () => paneOf(name).startsWith('one moment'));
}
/** Its pane draws something: what is typed into the box. */
async function draws(name) {
  const was = paneOf(name);
  sh(['send-keys', '-t', `=${name}:`, '-l', 'x']);
  await until(`${name}: the box with it`, () => paneOf(name) !== was);
}

/** A session with a prompt box, started with the login of [account], whose last turn ended with [stop], and [word] from the hook. */
async function session(suffix, { account = ONE, stop = 'end_turn', word = 'idle' } = {}) {
  const name = `${PFX}-${suffix}`;
  const sessionId = crypto.randomUUID();
  of.set(name, { sessionId, transcript: path.join(tmp, 'claude', 'projects', 'p', `${sessionId}.jsonl`) });
  const at = new Date(Date.now() - 60_000).toISOString();
  append(name, { type: 'session-owner', accountUuid: account.uuid, via: 'login' }, { ...message, timestamp: at }, { ...answer(stop), timestamp: at });
  sh(['new-session', '-d', '-s', name, '-c', tmp, '-x', '80', '-y', '24', program(name, BOX)]);
  await until(`${name}: its box`, () => paneOf(name).includes('❯'));
  fs.writeFileSync(path.join(tmp, 'claude', 'sessions', `${suffix}.json`), JSON.stringify({ sessionId, pid: process.pid, version: '2.1.355', name, startedAt: Date.now() }));
  hookSays(name, word);
  return name;
}

/** How the session stands everywhere its state is shown: the list, the digest, its conversation. */
async function shown(name) {
  const row = (await api('/v1/sessions')).body.sessions.find((s) => s.name === name);
  const watch = (await api('/v1/watch')).body;
  const page = (await api(`/v1/sessions/${name}/transcript`)).body;
  assert.deepEqual([row.needs, (watch.needs || {})[name], page.needs], [undefined, undefined, undefined], `${name}: that is for one that was stopped`);
  return [row.state, watch.sessions[name], page.state];
}
const NEEDS_YOU = ['attention', 'attention', 'attention'];
/** The daemon goes through its sessions. */
const list = async (times) => { for (let i = 0; i < times; i++) assert.equal((await api('/v1/sessions')).status, 200); };

/** How often the daemon has looked at the session's pane for this question. */
const looks = (name) => readOr(path.join(tmp, 'calls')).split('\n').filter((l) => l.endsWith(` capture-pane -p -t =${name}:`)).length;
/** The same while [act] goes on. */
const looksDuring = async (name, act) => { const had = looks(name); await act(); return looks(name) - had; };
/** The daemon has seen all that the panes have drawn: it goes through its sessions and looks at none of these. */
const settled = (...names) => until('no more looks', async () => {
  const had = names.map(looks);
  await list(1);
  return names.every((n, i) => looks(n) === had[i]);
});

/** A switch, by [act], until the daemon has gone through the sessions that run. */
async function switched(act) {
  const done = () => logged().split('running sessions under the account in use now').length;
  const had = done();
  await act();
  await until('the running sessions looked at', () => done() > had);
}
const activate = async (login) => assert.equal((await api(`/v1/accounts/${login.uuid}/activate`, { method: 'POST', body: '{}' })).status, 200);
const byHand = (login) => switched(() => activate(login));
/** The disk does not answer for that session's transcript, and by the end of [act] the daemon waits there. */
async function held(name, act) {
  const { transcript } = of.get(name);
  await list(1);   // which has read its end
  fs.writeFileSync(env.HG_HELD_READS, transcript);
  await act();
  await until('the daemon waits for the disk', () => readOr(`${env.HG_HELD_READS}.waiting`).includes(transcript));
}
const released = () => { for (const f of [env.HG_HELD_READS, `${env.HG_HELD_READS}.waiting`]) fs.rmSync(f); };

const alertState = () => JSON.parse(readOr(path.join(tmp, 'data', 'alerts.json')) || '{}');
/** What the daemon's next look for alerts has seen of each session. Any file beside the hook's words brings that look on. */
async function alertLook() {
  const from = Date.now();
  await until('a look for alerts', () => { fs.writeFileSync(path.join(tmp, 'state', '.look'), ''); return alertState().prevAt >= from; });
  return alertState().prev.sessions;
}
const noticesOf = (...names) => readOr(path.join(tmp, 'relayed')).split('\0').filter((t) => names.some((n) => t.includes(n)));
/** The person has heard of each of these. */
const noticed = (...names) => until('the notices', async () => { await alertLook(); return names.every((n) => noticesOf(n).length); });

async function start() {
  const from = logged().length;   // what the one before it has printed is no word of this one's
  const logFd = fs.openSync(path.join(tmp, 'daemon.log'), 'a');
  PORT = await freePortInBlock(29780, PORT, 20);
  daemon = spawn(process.execPath, ['--require', HELD_READS, path.join(__dirname, '..', 'huginn-appd.js')], { env: { ...env, HUGINN_APPD_PORT: String(PORT) }, stdio: ['ignore', logFd, logFd] });
  daemon.on('error', (e) => { throw e; });
  await ownDaemon(daemon, () => logged().slice(from), PORT);
}

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-choice-'));
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  for (const d of ['data/accounts', 'state', 'home', 'bin', 'claude/projects/p', 'claude/sessions']) fs.mkdirSync(path.join(tmp, d), { recursive: true });
  // tmux as the daemon has it, with what it is asked for in `calls`.
  const real = execFileSync('sh', ['-c', 'command -v tmux'], { encoding: 'utf8' }).trim();
  fs.writeFileSync(path.join(tmp, 'bin', 'tmux'), `#!/bin/sh\necho "$*" >> '${tmp}/calls'\nexec '${real}' "$@"\n`, { mode: 0o755 });
  fs.writeFileSync(path.join(tmp, 'relay.sh'), `printf '%s\\0' "$2" >> ${path.join(tmp, 'relayed')}\n`);
  signIn('tok-one');
  agreed();
  for (const [name, { email, uuid: id }] of Object.entries(LOGINS)) {
    fs.writeFileSync(path.join(tmp, 'data', 'accounts', `${id}.json`), JSON.stringify({
      slug: id, email, accountUuid: id, credentials: credentials(name), savedAt: Math.floor(Date.now() / 1000),
    }), { mode: 0o600 });
  }
  const usage = await endpoint(() => ({ limits: [{ kind: 'session', percent: 5, severity: 'normal', resets_at: new Date(Date.now() + 3600_000).toISOString() }] }));
  const identity = await endpoint((l) => ({ account: { email_address: l.email, uuid: l.uuid } }));
  env = {
    ...process.env,
    PATH: `${path.join(tmp, 'bin')}:${process.env.PATH}`,
    HOME: path.join(tmp, 'home'),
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
    HUGINN_APPD_STARTUP_GRACE_MS: '0',
    HUGINN_APPD_TELEGRAM_SCRIPT: path.join(tmp, 'relay.sh'),
    HG_HELD_READS: path.join(tmp, 'held'),
  };
  await switched(start);   // its first look at the login, before any session is there
  // tmux ends with its last session, and refuses a new one while it does.
  sh(['new-session', '-d', '-s', `${PFX}-keeps-tmux`, 'exec sleep 36000']);
});

after(async () => {
  try { sh(['kill-server']); } catch { /* no server */ }
  await stopDaemon(daemon);
  for (const s of servers) s.close();
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('where nothing was switched, no pane is looked at for it', async () => {
  const name = await session('unswitched');
  assert.equal(await looksDuring(name, async () => { await draws(name); await list(3); }), 0);
  await screen(name, QUESTION);
  assert.equal(await looksDuring(name, async () => assert.deepEqual(await shown(name), ['idle', 'idle', 'idle'])), 0);
  sh(['kill-session', '-t', `=${name}`]);
});

test('a session that was idle at the switch needs its person as soon as its first message brings the question up', async () => {
  const silent = await session('silent');
  const hooked = await session('hooked');
  const other = await session('other', { account: TWO });
  await until('all of them seen idle', async () => { const seen = await alertLook(); return [silent, hooked, other].every((n) => seen[n] === 'idle'); });
  await byHand(TWO);
  assert.deepEqual(await shown(silent), ['idle', 'idle', 'idle'], 'nothing is asked yet');

  // No hook says anything, and the message is not in the transcript either.
  const sent = await api(`/v1/sessions/${silent}/keys`, { method: 'POST', body: JSON.stringify({ text: 'go on', keys: ['Enter'] }) });
  assert.deepEqual([sent.status, sent.body.delivered], [200, true], JSON.stringify(sent.body));
  assert.deepEqual(submittedIn(silent), ['go on']);
  await screen(silent, QUESTION);
  // Both of them do, as for a message that runs.
  hookSays(hooked, 'running');
  append(hooked, message);
  assert.deepEqual(await shown(hooked), ['running', 'running', 'running'], 'that message may run');
  await screen(hooked, QUESTION);
  for (const name of [silent, hooked]) assert.deepEqual(await shown(name), NEEDS_YOU, name);

  await noticed(silent, hooked);
  assert.deepEqual(noticesOf('').filter(Boolean).map((t) => t.split('\n').slice(1).join('\n')).sort(),
    [hooked, silent].map((n) => `Claude Code session ${n} was started with another account, and asks how to go on.`));

  // What it would not have been asked is not looked for, even if it stood there.
  assert.equal(await looksDuring(other, async () => {
    await screen(other, QUESTION);
    assert.deepEqual(await shown(other), ['idle', 'idle', 'idle']);
  }), 0);
});

test('the pane is looked at when it has drawn something, not in the middle of a turn, and no more once Claude has answered', async () => {
  const [silent, hooked] = ['silent', 'hooked'].map((s) => `${PFX}-${s}`);
  const quiet = await session('quiet', { account: ONE });
  await byHand(ONE);
  await byHand(TWO);
  // The question stands, and nothing happens in the other: once each has been looked at, that is enough.
  await settled(silent, quiet);
  assert.ok(looks(quiet) >= 1);
  for (const name of [silent, quiet]) {
    assert.equal(await looksDuring(name, async () => { for (let i = 0; i < 4; i++) assert.deepEqual(await shown(name), name === quiet ? ['idle', 'idle', 'idle'] : NEEDS_YOU); }), 0);
  }

  // Answered: it goes on.
  await screen(hooked, BOX);
  assert.deepEqual(await shown(hooked), ['running', 'running', 'running']);
  assert.ok(await looksDuring(hooked, async () => { await draws(hooked); await list(1); }) >= 1, 'until its answer comes');
  append(hooked, answered('tool_use'));
  assert.equal(await looksDuring(hooked, async () => { await draws(hooked); await list(3); }), 0, 'the turn runs');
  append(hooked, answered('end_turn'));
  hookSays(hooked, 'idle');
  assert.equal(await looksDuring(hooked, async () => { await draws(hooked); await list(3); }), 0, 'the choice is made');
  // The other one's is still open.
  await screen(silent, BOX);
  assert.deepEqual(await shown(silent), ['idle', 'idle', 'idle']);
  assert.ok(await looksDuring(silent, async () => { await draws(silent); await list(1); }) >= 1);
});

test('nor after a stop, or a question that a hook has told of', async () => {
  await byHand(ONE);
  const told = await session('told');
  const stopped = await session('stopped', { word: 'running', stop: 'tool_use' });
  await byHand(TWO);
  await screen(told, QUESTION);
  hookSays(told, 'attention');
  assert.deepEqual(await shown(told), NEEDS_YOU);
  append(stopped, REFUSAL);
  assert.equal((await api('/v1/sessions')).body.sessions.find((s) => s.name === stopped).needs, 'account');
  for (const name of [told, stopped]) {
    await screen(name, BOX);
    append(name, message, answered('end_turn'));
    hookSays(name, 'idle');
    assert.deepEqual(await shown(name), ['idle', 'idle', 'idle']);
    assert.equal(await looksDuring(name, async () => { await draws(name); await list(3); }), 0, name);
  }
});

test('an answer that comes before any question does not end it: the login may still be in memory', async () => {
  await byHand(ONE);
  const name = await session('worked', { word: 'running', stop: 'tool_use' });
  await byHand(TWO);
  assert.equal(await looksDuring(name, async () => { await draws(name); await list(3); }), 0, 'in the middle of its turn it would be refused');
  append(name, answer('end_turn'));
  hookSays(name, 'idle');
  await screen(name, QUESTION);
  assert.deepEqual(await shown(name), NEEDS_YOU);
});

test('it is known after a restart of the daemon', async () => {
  const name = `${PFX}-worked`;
  const since = async () => (await api('/v1/sessions')).body.sessions.find((s) => s.name === name).stateSince;
  const was = await since();
  await stopDaemon(daemon);
  await start();
  assert.deepEqual(await shown(name), NEEDS_YOU);
  assert.equal(await since(), was, 'since it was first seen');
});

test('"don\'t ask again" in one session is the choice of every other from the same account', async () => {
  const [name, other] = ['worked', 'told'].map((s) => `${PFX}-${s}`);
  assert.ok(await looksDuring(other, async () => { await draws(other); await list(1); }) >= 1);
  agreed([ONE, TWO]);
  await screen(name, BOX);
  append(name, message, answered('end_turn'));
  await list(1);
  await until('that no other is looked at', async () => await looksDuring(other, async () => { await draws(other); await list(1); }) === 0);
});

test('where the daemon knows of no switch, a session of another account has the choice to make all the same', async () => {
  const name = await session('foreign', { account: THREE });
  const unknown = await session('unknown');
  fs.writeFileSync(of.get(unknown).transcript, readOr(of.get(unknown).transcript).split('\n').slice(1).join('\n'));
  await stopDaemon(daemon);
  fs.rmSync(path.join(tmp, 'data', 'account-choice.json'));
  await switched(start);
  await screen(name, QUESTION);
  assert.deepEqual(await shown(name), NEEDS_YOU);
  assert.equal(await looksDuring(unknown, async () => { await draws(unknown); await list(3); }), 0);
});

test('a switch back ends it for one that has asked nothing yet, and any other begins it, however the login came to be another', async () => {
  agreed();
  const name = await session('back');
  // A sign-in that nobody asked the daemon for; saving its settings has it look at the login at once.
  await switched(async () => { signIn('tok-three'); await api('/v1/headroom/settings', { method: 'PATCH', body: '{}' }); });
  assert.ok(await looksDuring(name, async () => { await draws(name); await list(1); }) >= 1);
  await byHand(ONE);
  assert.equal(await looksDuring(name, async () => { await draws(name); await list(3); }), 0);
});

test('a question on the screen stands until it is answered, whatever account is in use by then', async () => {
  const name = await session('stands');
  await byHand(TWO);
  await screen(name, QUESTION);
  assert.deepEqual(await shown(name), NEEDS_YOU);
  await noticed(name);
  for (const login of [ONE, THREE, ONE]) {
    await byHand(login);
    assert.deepEqual(await shown(name), NEEDS_YOU, login.email);
    assert.equal((await alertLook())[name], 'attention', login.email);
  }
  assert.equal(noticesOf(name).length, 1);
  // It is gone, and the account in use is its own: there is nothing to choose any more.
  await screen(name, BOX);
  assert.deepEqual(await shown(name), ['idle', 'idle', 'idle']);
  assert.equal(await looksDuring(name, async () => { await draws(name); await list(3); }), 0);
});

test('one that is off the screen for a while is not answered by that, but once the prompt box is there', async () => {
  const name = await session('blinks');
  for (const login of [TWO, ONE]) {
    await byHand(login);
    await screen(name, QUESTION);
    assert.deepEqual(await shown(name), NEEDS_YOU, login.email);
    await neither(name);
    await settled(name);
    await screen(name, QUESTION);
    assert.deepEqual(await shown(name), NEEDS_YOU, `${login.email}: it is there again`);
  }
  await screen(name, BOX);
  assert.deepEqual(await shown(name), ['idle', 'idle', 'idle']);
  assert.equal(await looksDuring(name, async () => { await draws(name); await list(3); }), 0);
});

test('nor is it gone while the daemon goes through the sessions after the next switch', async () => {
  const names = [await session('gap-one'), await session('gap-two')];
  await byHand(TWO);
  for (const name of names) {
    await screen(name, QUESTION);
    assert.deepEqual(await shown(name), NEEDS_YOU);
  }
  await noticed(...names);
  await held(names[1], () => activate(THREE));
  const seen = await alertLook();
  await switched(released);
  for (const name of names) {
    assert.deepEqual([seen[name], (await alertLook())[name]], ['attention', 'attention'], name);
    assert.deepEqual(await shown(name), NEEDS_YOU, name);
    assert.equal(noticesOf(name).length, 1, name);
  }
});

test('a daemon that is stopped in the middle of that begins again', async () => {
  await byHand(ONE);
  const [name, other] = [await session('cut-off'), await session('cut-off-two', { account: TWO })];
  await held(name, () => activate(TWO));
  await stopDaemon(daemon);
  released();
  await switched(start);
  await screen(name, QUESTION);
  assert.deepEqual(await shown(name), NEEDS_YOU);
  assert.equal(await looksDuring(other, async () => { await draws(other); await list(3); }), 0, 'it goes on with its own account');
  await screen(name, BOX);

  // Also where the account from before that switch is in use again by then.
  await held(other, () => activate(ONE));
  await stopDaemon(daemon);
  released();
  signIn('tok-two');
  await switched(start);
  assert.equal(await looksDuring(other, async () => { await draws(other); await list(3); }), 0);
});
