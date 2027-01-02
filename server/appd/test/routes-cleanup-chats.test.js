'use strict';
// "Delete the conversations of ended sessions" takes an ENDED session's, and nobody else's.
//
// A chat's conversation lies in the same folders as a session's, and no live session runs it while the chat rests: it
// was deleted with the ended ones, and the chat then said that its messages were gone. The same for a round's run, a
// project that can be opened again, and an archived session of which only the end was copied. Here all of them are made
// by the daemon itself, with a stand-in for Claude Code, and then made old.
//
// SAFETY: a private tmux socket, HOME and every folder of the daemon and of huginn-cleanup in one scratch folder; the
// stand-in is first on the PATH and runs nothing.

require('./no-owner-contact'); // before any daemon is spawned
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, spawnSync, execFileSync } = require('node:child_process');
const crypto = require('node:crypto');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const zlib = require('node:zlib');
const { freePortInBlock, ownDaemon } = require('./daemon-port');
require('./retry-fetch');
const { stopDaemon } = require('./stop-daemon');

let PORT = 28900 + (process.pid % 20);
const SOCK = `huginn-chatskept-${process.pid}`;
const PFX = `ck${process.pid}`;
const DAY = 24 * 60 * 60 * 1000;
const CLI = path.join(__dirname, '..', '..', 'bin', 'huginn-cleanup');
const CAP = 20_000;   // an archive keeps this much of a conversation here

// What Claude Code leaves: the conversation, a helper's beside it, and for a session in a terminal the file its hook
// writes and its row in ~/.claude/sessions.
const standIn = (claude, state) => `#!${process.execPath}
const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');
const { execFileSync } = require('node:child_process');
const argv = process.argv.slice(2);
if (argv[0] === '--version') { console.log('a wrapper of its own'); process.exit(0); }
const claude = ${JSON.stringify(claude)};
const resumed = argv.includes('--resume') ? argv[argv.indexOf('--resume') + 1] : null;
const id = resumed || crypto.randomUUID();
const dir = path.join(claude, 'projects', process.cwd().replace(/[/.]/g, '-'));
const file = path.join(dir, id + '.jsonl');
const record = (type, text) => fs.appendFileSync(file, JSON.stringify({ type, sessionId: id, timestamp: new Date().toISOString(),
  cwd: process.cwd(), message: { role: type, content: type === 'user' ? text : [{ type: 'text', text }] } }) + '\\n');
const begin = () => {
  fs.mkdirSync(path.join(dir, id, 'subagents'), { recursive: true });
  if (!resumed) fs.writeFileSync(path.join(dir, id, 'subagents', 'agent-a1.jsonl'), '{"type":"user"}\\n');
};
if (argv.includes('-p')) {
  let text = '';
  process.stdin.on('data', (d) => { text += d; });
  process.stdin.on('end', () => {
    const say = (o) => process.stdout.write(JSON.stringify({ ...o, session_id: id }) + '\\n');
    begin();
    say({ type: 'system', subtype: 'init' });
    record('user', text); record('assistant', 'Answered: ' + text);
    say({ type: 'assistant', message: { role: 'assistant', content: [{ type: 'text', text: 'Answered: ' + text }] } });
    say({ type: 'result', subtype: 'success', is_error: false, duration_ms: 5, num_turns: 1, result: 'Answered: ' + text });
  });
} else {
  begin();
  if (!resumed) { record('user', 'hello'); record('assistant', process.cwd().endsWith('long') ? 'x'.repeat(${3 * CAP}) : 'hello'); record('assistant', 'the last word'); }
  const name = execFileSync('tmux', ['display-message', '-p', '-t', process.env.TMUX_PANE, '#S'], { encoding: 'utf8' }).trim();
  fs.mkdirSync(path.join(claude, 'sessions'), { recursive: true });
  fs.writeFileSync(path.join(claude, 'sessions', process.pid + '.json'), JSON.stringify({ pid: process.pid, sessionId: id, cwd: process.cwd(), entrypoint: 'cli', startedAt: Date.now() }));
  fs.writeFileSync(path.join(${JSON.stringify(state)}, name), JSON.stringify({ state: 'idle', sessionId: id, transcript: file, cwd: process.cwd(), ts: Date.now() }));
  process.stdin.resume();
}
`;

let tmp, token, daemon, env;
let resting;   // the chat that has to be there at the end of it all
const at = (...p) => path.join(tmp, ...p);
const wait = (ms) => new Promise((r) => { setTimeout(r, ms); });
const readOr = (f, or = '') => { try { return fs.readFileSync(f, 'utf8'); } catch { return or; } };
const tmux = (...a) => execFileSync('tmux', ['-L', SOCK, ...a], { encoding: 'utf8', env });

async function until(what, fn, ms = 60_000) {
  for (const by = Date.now() + ms; ;) {
    const v = await fn();
    if (v) return v;
    if (Date.now() > by) throw new Error(`timed out waiting for ${what}\n${readOr(at('daemon.log')).slice(-2500)}`);
    await wait(100);
  }
}

async function call(method, p, body) {
  const res = await fetch(`http://127.0.0.1:${PORT}${p}`, {
    method,
    headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json' },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  return { status: res.status, body: await res.json().catch(() => null) };
}
async function ok(method, p, body) {
  const r = await call(method, p, body);
  assert.ok(r.status < 300, `${method} ${p}: ${r.status} ${JSON.stringify(r.body)}`);
  return r.body;
}

/** Every path under ~/.claude/projects that is conversation [id]'s: its file, packed or not, and its helpers' folder. */
function pathsOf(id) {
  const root = at('claude', 'projects');
  return fs.readdirSync(root).flatMap((d) => fs.readdirSync(path.join(root, d)).filter((n) => n.startsWith(id)).map((n) => path.join(root, d, n)));
}
/** What is left of [id], as names: `.jsonl`, `/` for the helpers' folder with a file in it, `.jsonl.gz`. */
const left = (id) => pathsOf(id).map((p) => (fs.statSync(p).isDirectory()
  ? (readOr(path.join(p, 'subagents', 'agent-a1.jsonl')) ? '/' : '(empty)') : path.basename(p).slice(id.length))).sort();
const WHOLE = ['.jsonl', '/'];

/** Nobody has touched conversation [id] for [days]. */
function old(id, days = 40) {
  const t = new Date(Date.now() - days * DAY);
  const walk = (p) => { if (fs.statSync(p).isDirectory()) for (const n of fs.readdirSync(p)) walk(path.join(p, n)); fs.utimesSync(p, t, t); };
  const paths = pathsOf(id);
  assert.ok(paths.length, `there is a conversation ${id}`);
  paths.forEach(walk);
  return id;
}

const meta = (chat) => JSON.parse(readOr(at('data', 'chats', chat, 'meta.json'), '{}'));
/** A chat with one turn, 40 days ago. → `{id, talk}` */
async function chat(title) {
  const { id } = await ok('POST', '/v1/chats', { mode: 'ask', title });
  await ok('POST', `/v1/chats/${id}/messages`, { text: `a word about ${title}` });
  await until('the answer', () => meta(id).finishedRuns >= 1);
  return { id, talk: old(meta(id).claudeSessionId) };
}
/** A session in a terminal, made by the daemon; its last word 40 days ago. → `{name, talk}` */
async function session(name, dir = 'work') {
  fs.mkdirSync(at(dir), { recursive: true });
  const made = await ok('POST', '/v1/sessions', { name: `${PFX}-${name}`, cwd: at(dir) });
  return { name: made.name, talk: await talkOf(made.name) };
}
async function talkOf(name) {
  const st = await until(`${name}'s conversation`, () => { try { return JSON.parse(readOr(at('state', name))); } catch { return null; } });
  await until(`${name} on the list`, () => (JSON.parse(readOr(at('data', 'active-sessions.json'), '{"sessions":{}}')).sessions[name] || {}).claudeSessionId === st.sessionId);
  return old(st.sessionId);
}

async function scan() {
  await until('the cleanup to be free', async () => (await call('POST', '/v1/cleanup/scan')).status === 202);
  return report();
}
const report = () => until('the scan', async () => { const r = await call('GET', '/v1/cleanup'); return !r.body.scanning && r.body; });
/** The page's button, and the scan that follows it. */
async function press(action, days = 30) {
  await report();
  const r = await call('POST', '/v1/cleanup/transcripts', { olderThanDays: days, action });
  if (r.status === 200) await report();
  return r;
}
const bucket = (r, days = 30) => r.transcripts.byAge.find((b) => b.olderThanDays === days);

before(async () => {
  tmp = fs.realpathSync(fs.mkdtempSync(path.join(os.tmpdir(), 'appd-chatskept-')));
  for (const d of ['bin', 'data', 'state', 'home', 'claude/projects', 'projects', 'work', 'long', 'roots/tmp', 'roots/vartmp', 'roots/log', 'roots/core', 'roots/proc']) fs.mkdirSync(at(d), { recursive: true });
  fs.writeFileSync(at('bin', 'claude'), standIn(at('claude'), at('state')), { mode: 0o755 });
  fs.writeFileSync(at('claude.json'), JSON.stringify({ projects: { [at('projects')]: { hasTrustDialogAccepted: true } } }));
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(at('token'), token, { mode: 0o600 });
  PORT = await freePortInBlock(28900, PORT, 20);
  env = {
    ...process.env,
    PATH: `${at('bin')}:${process.env.PATH}`,
    HOME: at('home'),
    HUGINN_APPD_PORT: String(PORT),
    HUGINN_APPD_BIND: '127.0.0.1',
    HUGINN_USAGE_CCUSAGE: '0',
    HUGINN_APPD_DATA: at('data'),
    HUGINN_APPD_TOKEN_FILE: at('token'),
    HUGINN_APPD_STATE_DIR: at('state'),
    HUGINN_APPD_CLAUDE_DIR: at('claude'),
    HUGINN_APPD_WORKDIR: tmp,
    HUGINN_APPD_PROJECTS_DIR: at('projects'),
    HUGINN_APPD_TMUX_SOCKET: SOCK,
    HUGINN_APPD_ARCHIVE_CAP: String(CAP),
    HUGINN_APPD_RECONCILE_MS: '300',
    HUGINN_APPD_ABSENT_CONFIRM_MS: '1000',
    HUGINN_CLEANUP: '',
    HUGINN_CLEANUP_NO_UNIT: '1',
    HUGINN_CLEANUP_HOME: at('home'),
    HUGINN_CLEANUP_TMP_DIRS: `${at('roots', 'tmp')}:${at('roots', 'vartmp')}`,
    HUGINN_CLEANUP_LOG_DIR: at('roots', 'log'),
    HUGINN_CLEANUP_COREDUMP_DIR: at('roots', 'core'),
    HUGINN_CLEANUP_PROC_DIR: at('roots', 'proc'),   // no process of this machine
  };
  // First, so that the server of the private socket has the stand-in on its PATH; nobody ends it, for the server goes with
  // its last session.
  tmux('new-session', '-d', '-s', `${PFX}-keeper`, 'cat >/dev/null');
  const logFd = fs.openSync(at('daemon.log'), 'a');
  daemon = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], { env, stdio: ['ignore', logFd, logFd] });
  daemon.on('error', (e) => { throw e; });
  await ownDaemon(daemon, () => readOr(at('daemon.log')), PORT);
  resting = await chat('the garden');
});

after(async () => {
  if (daemon) await stopDaemon(daemon);
  try { tmux('kill-server'); } catch { /* none */ }
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('a chat in the list keeps its conversation; a deleted chat\'s and an ended session\'s go, as many as the page said', async () => {
  const gone = await chat('a deleted one');
  await ok('DELETE', `/v1/chats/${gone.id}`);
  const ended = await session('ended');
  await ok('DELETE', `/v1/sessions/${ended.name}`);

  const packed = await press('compress', 90);   // nothing is that old
  assert.deepEqual([packed.status, packed.body.count], [200, 0]);
  const said = await scan();
  assert.deepEqual([bucket(said).count, said.transcripts.count, said.transcripts.kept], [2, 2, { chats: 1, rounds: 0, projects: 0, archives: 0 }]);

  const r = await press('delete');
  assert.equal(r.status, 200, JSON.stringify(r.body));
  assert.deepEqual(left(resting.talk), WHOLE, 'the chat\'s conversation, and its helper\'s');
  assert.deepEqual([left(gone.talk), left(ended.talk)], [[], []]);
  assert.deepEqual([r.body.ok, r.body.count, r.body.freedBytes, r.body.kept.chats], [true, 2, bucket(said).bytes, 1], JSON.stringify(r.body));
  assert.deepEqual((await ok('GET', `/v1/chats/${resting.id}/transcript`)).events.map((e) => e.text), ['a word about the garden', 'Answered: a word about the garden']);
  const now = (await report()).transcripts;
  assert.deepEqual([now.count, now.totalBytes, now.kept.chats], [0, 0, 1]);
});

test('packing leaves a chat\'s conversation as it is too', async () => {
  const gone = await chat('another deleted one');
  await ok('DELETE', `/v1/chats/${gone.id}`);
  const r = await press('compress');
  assert.deepEqual([r.status, r.body.count, r.body.kept.chats], [200, 1, 1], JSON.stringify(r.body));
  assert.deepEqual([left(gone.talk).includes('.jsonl.gz'), left(resting.talk)], [true, WHOLE]);
  assert.equal((await call('GET', `/v1/chats/${resting.id}/transcript`)).status, 200);

  // Packed by a daemon before this one: opening the chat unpacks it.
  const file = pathsOf(resting.talk).find((p) => p.endsWith('.jsonl'));
  fs.writeFileSync(`${file}.gz`, zlib.gzipSync(fs.readFileSync(file)));
  fs.rmSync(file);
  old(resting.talk);
  const [one, two] = await Promise.all([1, 2].map(() => ok('GET', `/v1/chats/${resting.id}/transcript`)));
  assert.deepEqual([one.events.length, two.events.length, left(resting.talk)], [2, 2, WHOLE]);
});

let run, round;
test('a round\'s run in its history keeps its conversation', async () => {
  round = await ok('POST', '/v1/rounds', { title: 'Look at the disks', prompt: 'Look.', schedule: { kind: 'daily', at: '03:00', tz: 'UTC' } });
  await ok('POST', `/v1/rounds/${round.id}/run`);
  run = await until('the run', async () => ((await ok('GET', '/v1/rounds')).rounds.find((x) => x.id === round.id).runs || []).find((x) => x.chatId));
  run.talk = old(meta(run.chatId).claudeSessionId);
  const r = await press('delete');
  assert.deepEqual(left(run.talk), WHOLE);
  assert.deepEqual([r.status, r.body.count, r.body.kept], [200, 0, { chats: 1, rounds: 1, projects: 0, archives: 0 }], JSON.stringify(r.body));
  assert.ok((await ok('GET', `/v1/chats/${run.chatId}/transcript`)).events.length > 0);
});

let long;
test('an archived session: with a whole copy the original goes and it comes back; with a part of it the original stays', async () => {
  const small = await session('small');
  long = await session('long', 'long');
  for (const s of [small, long]) {
    await ok('POST', `/v1/sessions/${s.name}/archive`, { mode: 'now' });
    old(s.talk);
  }
  const rows = (await ok('GET', '/v1/archive')).archives;
  assert.deepEqual([small, long].map((s) => rows.find((x) => x.id === s.talk).transcriptTruncated), [false, true]);

  const r = await press('delete');
  assert.deepEqual([left(small.talk), left(long.talk)], [[], WHOLE]);
  assert.deepEqual([r.status, r.body.count, r.body.kept.archives], [200, 1, 1], JSON.stringify(r.body));
  const back = await ok('POST', `/v1/archive/${small.talk}/revive`, {});
  assert.deepEqual([back.resumed, back.restoredTranscript], [true, true]);
  assert.match(readOr(pathsOf(small.talk).find((p) => p.endsWith('.jsonl'))), /the last word/);
  await ok('DELETE', `/v1/sessions/${back.name}`);

});

let project;
test('a project that ended is still in the list, and is opened again on its conversation', async () => {
  const made = await ok('POST', '/v1/projects', { name: `${PFX} docs`, kind: 'docs', brief: 'Write it down.' });
  const talk = await talkOf(made.lead.name);
  const record = () => JSON.parse(readOr(at('data', 'projects', `${made.id}.json`), '{}'));
  await until('the project to know its lead\'s conversation', () => (record().lead || {}).sessionId === talk);
  await ok('DELETE', `/v1/sessions/${made.lead.name}`);
  await until('the project to be archived', () => record().status === 'archived');
  project = { id: made.id, talk: old(talk) };

  const r = await press('delete');
  assert.deepEqual(left(talk), WHOLE);
  assert.deepEqual([r.status, r.body.count, r.body.kept.projects], [200, 0, 1], JSON.stringify(r.body));
  const again = await ok('POST', `/v1/projects/${made.id}/reopen`, {});
  assert.deepEqual([again.restored, again.notResumable], [[made.lead.name], []]);
  await talkOf(made.lead.name);
});

test('a session keeps its conversation under a new name, given in the app or at the terminal', async () => {
  const [a, b] = [await session('one'), await session('two')];
  const { name } = await ok('POST', `/v1/sessions/${a.name}/rename`, { name: `${PFX}-uno` });
  assert.equal(name, `${PFX}-uno`);
  tmux('rename-session', '-t', `=${b.name}`, `${PFX}-due`);
  fs.rmSync(at('state', b.name));   // what a week later is swept
  // Then nobody but Claude Code itself knows which conversation runs there. The cleanup sees no process of this machine
  // here, so this one is shown to it.
  const { pid } = fs.readdirSync(at('claude', 'sessions')).map((n) => JSON.parse(readOr(at('claude', 'sessions', n)))).find((x) => x.sessionId === b.talk);
  fs.mkdirSync(at('roots', 'proc', String(pid)));
  fs.writeFileSync(at('roots', 'proc', String(pid), 'cmdline'), fs.readFileSync(`/proc/${pid}/cmdline`));
  await until('the old name off the list', () => !readOr(at('data', 'active-sessions.json')).includes(b.talk));
  old(a.talk); old(b.talk);
  const r = await press('delete');
  assert.deepEqual([r.status, r.body.count], [200, 0], JSON.stringify(r.body));
  assert.deepEqual([left(a.talk), left(b.talk)], [WHOLE, WHOLE]);
});

test('a chat\'s record that cannot be read: nothing is deleted or packed, and the answer says why', async () => {
  const gone = await chat('one more deleted');
  await ok('DELETE', `/v1/chats/${gone.id}`);
  const file = at('data', 'chats', resting.id, 'meta.json');
  const whole = fs.readFileSync(file);
  const spoil = {
    'cut in half': () => fs.writeFileSync(file, whole.subarray(0, 40)),
    empty: () => fs.writeFileSync(file, ''),
    'a folder in its place': () => { fs.rmSync(file); fs.mkdirSync(file); },
  };
  for (const [how, fn] of Object.entries(spoil)) {
    fn();
    for (const action of ['delete', 'compress']) {
      const r = await press(action);
      assert.equal(r.status, 503, `${how}: ${JSON.stringify(r.body)}`);
      assert.match(r.body.error, /^a chat's record cannot be read/, how);
      assert.ok(r.body.error.includes(file), r.body.error);
      const todo = how === 'a folder in its place' ? 'Look on the server' : 'In the app\'s list of chats it is called "Damaged chat"';
      assert.ok(r.body.error.includes(`cannot be told; nothing was ${action === 'delete' ? 'deleted' : 'changed'}. ${todo}`), r.body.error);
    }
    fs.rmSync(file, { recursive: true });
    fs.writeFileSync(file, whole, { mode: 0o600 });
    assert.deepEqual([left(gone.talk), left(resting.talk)], [WHOLE, WHOLE], how);
  }
  // The folder of the chats itself: the daemon made it, so where it is not there a disk is missing.
  fs.renameSync(at('data', 'chats'), at('data', 'away'));
  const r = await press('delete');
  const seen = await scan();
  fs.renameSync(at('data', 'away'), at('data', 'chats'));
  assert.equal(r.status, 503, JSON.stringify(r.body));
  assert.match(r.body.error, /^the list of chats cannot be read/);
  assert.deepEqual([seen.transcripts.count, bucket(seen).count, seen.items.filter((i) => i.kind === 'transcripts').length], [0, 0, 0], 'nothing is offered either');
  assert.ok(seen.errors.some((e) => /the list of chats cannot be read/.test(e)), JSON.stringify(seen.errors));

  assert.equal((await press('delete')).body.count, 1, 'and with the record back it goes on');
  assert.deepEqual([left(gone.talk), left(resting.talk)], [[], WHOLE]);
});

test('with the daemon stopped and every session gone, the command alone keeps the same ones', async () => {
  const lost = await session('lost');
  const gone = await chat('the last deleted one');
  await ok('DELETE', `/v1/chats/${gone.id}`);
  for (const id of [resting.talk, run.talk, long.talk, project.talk]) old(id);
  await stopDaemon(daemon);
  tmux('kill-server');
  for (const n of fs.readdirSync(at('state'))) fs.rmSync(at('state', n), { recursive: true });   // a restart of the machine

  const cli = (...args) => {
    const r = spawnSync(process.execPath, [CLI, ...args], { env, encoding: 'utf8', timeout: 120_000 });
    assert.equal(r.status, 0, r.stderr);
    return r.stdout;
  };
  const said = JSON.parse(cli('scan', '--json')).transcripts;
  const did = JSON.parse(cli('transcripts', '--older-than', '30', '--delete', '--json'));
  assert.deepEqual(did.kept, { chats: 1, rounds: 1, projects: 0, archives: 1 }, JSON.stringify(did));   // the project's lead is on the list of sessions
  assert.deepEqual([did.count, did.freedBytes], [bucket({ transcripts: said }).count, bucket({ transcripts: said }).bytes]);
  for (const [what, id] of Object.entries({ chat: resting.talk, round: run.talk, project: project.talk, archived: long.talk, lost: lost.talk })) {
    assert.deepEqual(left(id), WHOLE, what);
  }
  assert.deepEqual(left(gone.talk), []);
  assert.match(cli('transcripts', '--older-than', '30', '--delete'), /still in your lists: 1 of chats \([\d.]+ KB\), 1 of rounds \([\d.]+ KB\), 1 of archived sessions \([\d.]+ KB\)\.\n$/);
});
