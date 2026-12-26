'use strict';
// A session that Claude Code stopped because the host's account changed, against a real daemon: it reads
// `attention` with `needs: "account"` in the session list and on its conversation, until a message to it is answered or
// has brought up Claude Code's question. In the watch digest only `needs` says so, beside the word of its hook. A message
// still goes to it at once: nothing is asked on its screen yet.
//
// SAFETY: never touches a real session and never starts a real `claude`. The stand-ins are fixtures/fake-claude-bp.js
// and fixtures/fake-account-dialog.js, in sessions named `stopped-<pid>-*` on a PRIVATE `-L` socket.

const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');

let PORT = 29700 + (process.pid % 20);
const { freePortInBlock, ownDaemon } = require('./daemon-port');
require('./retry-fetch');
const { stopDaemon } = require('./stop-daemon');
const { holdFor, SOFT_END_FLOOR_MS } = require('./load-budget');
const PFX = `stopped-${process.pid}`;
const TMUX_SOCK = `huginn-stopped-${process.pid}`;
const FAKE = path.join(__dirname, 'fixtures', 'fake-claude-bp.js');
const ASKS = path.join(__dirname, 'fixtures', 'fake-account-dialog.js');   // the question is on its screen
const REFUSED = fs.readFileSync(path.join(__dirname, 'fixtures', 'transcripts', 'account-refused.jsonl'), 'utf8');
const RECORDS = REFUSED.trimEnd().split('\n').map((l) => JSON.parse(l));
const SINCE = Math.floor(Date.parse(RECORDS.at(-1).timestamp) / 1000);

let tmp, token, daemon;
const sh = (args) => execFileSync('tmux', ['-L', TMUX_SOCK, ...args], { encoding: 'utf8' });
const wait = (ms) => new Promise((r) => { setTimeout(r, ms); });
const readOr = (f) => { try { return fs.readFileSync(f, 'utf8'); } catch { return ''; } };
const until = async (what, is, ms = 20_000) => {
  for (const by = Date.now() + ms; ;) {
    const v = await is();
    if (v) return v;
    if (Date.now() > by) throw new Error(`never: ${what}\n${readOr(path.join(tmp, 'daemon.log')).slice(-2000)}`);
    await wait(50);
  }
};
async function api(pathname, init = {}) {
  const res = await fetch(`http://127.0.0.1:${PORT}${pathname}`, {
    ...init,
    headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json', ...(init.headers || {}) },
  });
  let body = null;
  try { body = await res.json(); } catch { /* no body */ }
  return { status: res.status, body };
}

const transcriptOf = (name) => path.join(tmp, 'claude', 'projects', 'p', `${name}.jsonl`);
const submittedIn = (name) => readOr(path.join(tmp, `${name}.submitted`)).split('\n').filter(Boolean).map((l) => JSON.parse(l));
const takenIn = (name) => path.join(tmp, `${name}.taken`);   // the rows taken of the question on its screen
const message = () => ({ ...RECORDS[1], message: { role: 'user', content: 'go on' }, timestamp: new Date().toISOString() });
/** What the title hook has written for the session. */
const hookSays = (name, state) => fs.writeFileSync(path.join(tmp, 'state', name), JSON.stringify({
  state, sessionId: crypto.createHash('md5').update(name).digest('hex').replace(/^(.{8})(.{4})(.{4})(.{4})(.{12})$/, '$1-$2-$3-$4-$5'), transcript: transcriptOf(name), cwd: tmp, ts: Date.now(),
}));
const append = (name, ...records) => fs.appendFileSync(transcriptOf(name), records.map((r) => `${JSON.stringify(r)}\n`).join(''));

/** A session with a prompt box, or with [runs] on its screen, whose conversation ends on [transcript], and [word] from the hook. */
async function session(suffix, { word = 'running', transcript = REFUSED, runs = FAKE } = {}) {
  const name = `${PFX}-${suffix}`;
  fs.writeFileSync(transcriptOf(name), transcript);
  sh(['new-session', '-d', '-s', name, '-c', tmp, '-x', '80', '-y', '24',
    `env HG_FAKE_CLAUDE_OUT=${path.join(tmp, `${name}.submitted`)} HG_FAKE_ACCOUNT_OUT=${takenIn(name)} ${process.execPath} ${runs}`]);
  await until('the stand-in\'s box', () => sh(['capture-pane', '-p', '-t', `=${name}:`]).includes('❯'));
  hookSays(name, word);
  return name;
}

/** How the session stands everywhere its state is shown: the list, the digest, its conversation. */
async function shown(name) {
  const row = (await api('/v1/sessions')).body.sessions.find((s) => s.name === name);
  const watch = (await api('/v1/watch')).body;
  const page = (await api(`/v1/sessions/${name}/transcript`)).body;
  return {
    list: [row.state, row.needs], since: row.stateSince,
    digest: [watch.sessions[name], (watch.needs || {})[name]], hash: watch.hash,
    page: [page.state, page.needs],
  };
}

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-stopped-'));
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  for (const d of ['data', 'state', 'home', 'claude/projects/p']) fs.mkdirSync(path.join(tmp, d), { recursive: true });
  const logFile = path.join(tmp, 'daemon.log');
  const logFd = fs.openSync(logFile, 'a');
  PORT = await freePortInBlock(29700, PORT, 20);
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
      HUGINN_APPD_CONSENT_GRACE_MS: '1',   // two minutes otherwise: the question about usage credits, below
    },
    stdio: ['ignore', logFd, logFd],
  });
  daemon.on('error', (e) => { throw e; });
  for (let i = 0; i < 300; i++) {
    try { if ((await api('/v1/ping')).status === 200) break; } catch { /* not up */ }
    await wait(100);
  }
  await ownDaemon(daemon, () => readOr(logFile), PORT);
});

after(async () => {
  try { sh(['kill-server']); } catch { /* no server */ }
  await stopDaemon(daemon);
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('a session stopped over its account needs its person, wherever its state is shown', async () => {
  // The hook's word right after the stop, and the one its idle nudge leaves a minute later.
  for (const word of ['running', 'idle']) {
    const name = await session(`seen-${word}`, { word });
    const at = await shown(name);
    assert.deepEqual(at.list, ['attention', 'account'], word);
    assert.deepEqual(at.digest, [word, 'account'], word);
    assert.deepEqual(at.page, ['attention', 'account'], word);
    assert.equal(at.since, SINCE, `${word}: since the refusal, not since the hook last wrote`);
  }
});

test('any other session is as its hook says, and has no such field', async () => {
  const name = await session('other', { word: 'idle', transcript: `${JSON.stringify(RECORDS[1])}\n${JSON.stringify({ ...RECORDS[2], message: { ...RECORDS[2].message, stop_reason: 'end_turn', content: [{ type: 'text', text: 'Done.' }] } })}\n` });
  const { list, digest, page } = await shown(name);
  assert.deepEqual([list, digest, page], [['idle', undefined], ['idle', undefined], ['idle', undefined]]);
  const row = (await api('/v1/sessions')).body.sessions.find((s) => s.name === name);
  assert.equal('needs' in row, false);
});

test('a message goes to it at once, and it needs nobody once that is answered', async () => {
  const name = await session('answered', { word: 'idle' });
  const stopped = await shown(name);
  assert.deepEqual(stopped.list, ['attention', 'account']);

  const sent = await api(`/v1/sessions/${name}/keys`, { method: 'POST', body: JSON.stringify({ text: 'go on', keys: ['Enter'] }) });
  assert.equal(sent.status, 200, JSON.stringify(sent.body));
  assert.equal(sent.body.delivered, true, JSON.stringify(sent.body));
  assert.deepEqual(submittedIn(name), ['go on']);

  hookSays(name, 'running');
  append(name,
    { ...RECORDS[1], message: { role: 'user', content: 'go on' }, timestamp: new Date().toISOString() },
    { ...RECORDS[2], timestamp: new Date().toISOString() });
  const on = await shown(name);
  assert.deepEqual([on.list, on.digest, on.page], [['running', undefined], ['running', undefined], ['running', undefined]]);
  assert.notEqual(on.hash, stopped.hash);
});

test('one that is to end once it has finished is ended then, and not when it is stopped: it has not', async () => {
  const now = (record) => ({ ...record, timestamp: new Date().toISOString() });
  const alive = (name) => { try { sh(['has-session', '-t', `=${name}`]); return true; } catch { return false; } };
  const ended = async ([suffix, transcript, ...then]) => {
    const name = await session(suffix, { word: 'idle', transcript });
    const sent = await api(`/v1/sessions/${name}/soft-end`, { method: 'POST', body: JSON.stringify({ auto: true }) });
    assert.deepEqual([sent.status, sent.body.auto], [200, true], JSON.stringify(sent.body));
    // The message may wait first, and only once it is in is the end asked for. Then it is certainly seen at work on it,
    // which the hook says before the message is in the transcript.
    await until(`${suffix}: the end asked for`, async () => (await api('/v1/sessions')).body.sessions.find((s) => s.name === name).softEnding, 60_000);
    await holdFor(SOFT_END_FLOOR_MS, 500, () => hookSays(name, 'running'));
    append(name, ...then.map(now));
    for (let i = 0; i < 2; i++) { hookSays(name, 'idle'); await wait(3_400); }   // long enough to be ended by
    await until(`${suffix}: its end, or the end of that`, () => !alive(name) || new RegExp(`soft-end: ${name} .*auto-end cancelled`).test(readOr(path.join(tmp, 'daemon.log'))), 40_000);
    return [suffix, alive(name) ? (await shown(name)).list : 'ended'];
  };
  const working = RECORDS.slice(0, -1).map((r) => `${JSON.stringify(r)}\n`).join('');
  assert.deepEqual(await Promise.all([
    ['stopped-then', working, RECORDS.at(-1)],
    ['stopped-before', REFUSED],
    ['goes-on', REFUSED, message(), RECORDS[2]],
  ].map(ended)), [
    ['stopped-then', ['attention', 'account']],
    ['stopped-before', ['attention', 'account']],
    ['goes-on', 'ended'],
  ]);
});

test('the question it asks after that is a state of its own', async () => {
  const name = await session('asks', { word: 'idle' });
  const before = await shown(name);
  assert.deepEqual([before.list, before.digest], [['attention', 'account'], ['idle', 'account']]);
  hookSays(name, 'attention');
  const asks = await shown(name);
  assert.deepEqual([asks.list, asks.digest, asks.page], [['attention', undefined], ['attention', undefined], ['attention', undefined]]);
  assert.notEqual(asks.hash, before.hash, 'a parked client hears of it');
});

test('and it is one where no hook reports that question either', async () => {
  // What the prompt's own hook has written is `running`, for a message that runs and for one that brought the question up.
  for (const [suffix, runs, is] of [['unsaid', ASKS, 'attention'], ['runs', FAKE, 'running']]) {
    const name = await session(suffix, { word: 'idle', runs });
    assert.deepEqual((await shown(name)).list, ['attention', 'account'], suffix);
    append(name, message());
    hookSays(name, 'running');
    const at = await shown(name);
    assert.deepEqual([at.list, at.digest, at.page], [[is, undefined], [is, undefined], [is, undefined]], suffix);
  }
});

test('and nobody but its person answers that question', async () => {
  // What answers Claude Code's question about usage credits, where nobody does, goes over every session that reads
  // `attention`. So one of those is up beside it: once that is answered, both have been looked at.
  const name = await session('left', { word: 'running', runs: ASKS });
  append(name, message());
  hookSays(name, 'running');
  const credits = `${PFX}-credits`;
  sh(['new-session', '-d', '-s', credits, '-c', tmp, '-x', '120', '-y', '40',
    `sh -c 'cat ${path.join(__dirname, 'fixtures', 'prompts', 'fable-consent-80.txt')}; sleep 600'`]);
  hookSays(credits, 'attention');
  await until('the question about usage credits answered', async () => {
    await api('/v1/headroom/settings', { method: 'PATCH', body: '{}' });
    await wait(250);
    return readOr(path.join(tmp, 'daemon.log')).includes(`answered the Fable consent dialog on ${credits}`);
  }, 40_000);
  assert.deepEqual((await shown(name)).list, ['attention', undefined]);
  assert.equal(readOr(takenIn(name)), '');
  assert.match(sh(['capture-pane', '-p', '-t', `=${name}:`]), /❯ Exit Claude Code[\s\S]*enter to confirm/);
});
