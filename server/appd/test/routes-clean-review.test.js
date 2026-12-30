'use strict';
// What the storage cleanup still takes from an archived session, and what a damaged file leaves a person with: made by
// the daemon itself, with a stand-in for Claude Code. Every test says what should be, so it is red until it is mended.
//
// SAFETY: a private tmux socket, HOME and every folder of the daemon and of huginn-cleanup in one scratch folder.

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

let PORT = 29000 + (process.pid % 20);
const SOCK = `huginn-cleanrev-${process.pid}`;
const PFX = `cr${process.pid}`;
const DAY = 24 * 60 * 60 * 1000;
const CAP = 20_000_000;   // an archive keeps this much of a conversation: none here is longer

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
  process.stdin.on('end', async () => {
    while (/slowly/.test(text) && !fs.existsSync(path.join(claude, 'go'))) await new Promise((r) => setTimeout(r, 50));
    const say = (o) => process.stdout.write(JSON.stringify({ ...o, session_id: id }) + '\\n');
    begin();
    say({ type: 'system', subtype: 'init' });
    record('user', text); record('assistant', 'Answered: ' + text);
    say({ type: 'assistant', message: { role: 'assistant', content: [{ type: 'text', text: 'Answered: ' + text }] } });
    say({ type: 'result', subtype: 'success', is_error: false, duration_ms: 5, num_turns: 1, result: 'Answered: ' + text });
  });
} else {
  begin();
  if (!resumed) { record('user', 'hello'); record('assistant', 'hello'); record('assistant', 'the last word'); }
  const name = execFileSync('tmux', ['display-message', '-p', '-t', process.env.TMUX_PANE, '#S'], { encoding: 'utf8' }).trim();
  fs.mkdirSync(path.join(claude, 'sessions'), { recursive: true });
  fs.writeFileSync(path.join(claude, 'sessions', process.pid + '.json'), JSON.stringify({ pid: process.pid, sessionId: id, cwd: process.cwd(), entrypoint: 'cli', startedAt: Date.now() }));
  fs.writeFileSync(path.join(${JSON.stringify(state)}, name), JSON.stringify({ state: 'idle', sessionId: id, transcript: file, cwd: process.cwd(), ts: Date.now() }));
  if (process.cwd().endsWith('busy') && !resumed) { let n = 0; setInterval(() => record('assistant', 'step ' + (++n)), 5); }
  if (process.cwd().endsWith('flush') && !resumed) {
    let done = false; const last = () => { if (!done) { done = true; record('assistant', 'the summary of it all'); } process.exit(0); };
    process.on('SIGHUP', last); process.stdin.on('end', last); process.stdin.on('error', last);
  }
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

const report = () => until('the scan', async () => { const r = await call('GET', '/v1/cleanup'); return !r.body.scanning && r.body; });
/** The page's button, and the scan that follows it. */
async function press(action, days = 30) {
  await report();
  const r = await call('POST', '/v1/cleanup/transcripts', { olderThanDays: days, action });
  if (r.status === 200) await report();
  return r;
}

before(async () => {
  tmp = fs.realpathSync(fs.mkdtempSync(path.join(os.tmpdir(), 'appd-cleanrev-')));
  for (const d of ['bin', 'data', 'state', 'home', 'claude/projects', 'projects', 'work', 'long', 'busy', 'flush', 'roots/tmp', 'roots/vartmp', 'roots/log', 'roots/core', 'roots/proc']) fs.mkdirSync(at(d), { recursive: true });
  fs.writeFileSync(at('bin', 'claude'), standIn(at('claude'), at('state')), { mode: 0o755 });
  fs.writeFileSync(at('claude.json'), JSON.stringify({ projects: { [at('projects')]: { hasTrustDialogAccepted: true } } }));
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(at('token'), token, { mode: 0o600 });
  PORT = await freePortInBlock(29000, PORT, 20);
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

const copyOf = (id) => readOr(at('data', 'archive', id, 'transcript.jsonl'));
const original = (id) => readOr(pathsOf(id).find((p) => p.endsWith('.jsonl')) || at('none'));
const recordOf = (id) => JSON.parse(readOr(at('data', 'archive', id, 'record.json'), '{}'));

for (const [dir, what] of [['busy', 'in the middle of a turn'], ['flush', 'that writes its last words when it is ended']]) {
  test(`a session ${what} is archived now: all it wrote is there after the original was deleted`, async () => {
    const s = await session(dir, dir);
    await ok('POST', `/v1/sessions/${s.name}/archive`, { mode: 'now' });
    await until('its end', () => recordOf(s.talk).endedAt > 0);
    await wait(500);
    const whole = original(s.talk).trimEnd().split('\n').length;
    old(s.talk);
    const r = await press('delete');
    const left_ = Math.max(original(s.talk).trimEnd().split('\n').length, copyOf(s.talk).trimEnd().split('\n').length);
    assert.equal(left_, whole, `the last ${whole - left_} of ${whole} records are gone for good (${JSON.stringify(r.body.kept)}, ${r.body.count} deleted)`);
  });
}

test('a session archived twice, the second time on a full disk: what was said in between is not deleted', async () => {
  const s = await session('twice');
  await ok('POST', `/v1/sessions/${s.name}/archive`, { mode: 'now' });
  const back = await ok('POST', `/v1/archive/${s.talk}/revive`, {});
  await until('it is back', () => readOr(at('state', back.name)).includes(s.talk));
  fs.appendFileSync(pathsOf(s.talk).find((p) => p.endsWith('.jsonl')),
    `${JSON.stringify({ type: 'assistant', sessionId: s.talk, message: { role: 'assistant', content: [{ type: 'text', text: 'said after it came back' }] } })}\n`);
  fs.mkdirSync(at('data', 'archive', s.talk, 'transcript.jsonl.tmp'));   // the copy cannot be written, as where no room is left
  await ok('POST', `/v1/sessions/${back.name}/archive`, { mode: 'now' });
  assert.match(readOr(at('daemon.log')), /archive: could not copy the transcript/);
  const rec = recordOf(s.talk);
  assert.deepEqual([rec.transcriptBytes, rec.transcriptTruncated, rec.endedAt > 0], [0, false, true], 'the record says that nothing was copied');
  fs.rmdirSync(at('data', 'archive', s.talk, 'transcript.jsonl.tmp'));
  old(s.talk);
  const r = await press('delete');
  assert.match(original(s.talk) + copyOf(s.talk), /said after it came back/, `gone for good: ${JSON.stringify(r.body)}`);
});

test('an archived session without a copy, packed by a daemon before this one: it can be read, and is not "gone"', async () => {
  const s = await session('packed');
  await ok('POST', `/v1/sessions/${s.name}/archive`, { mode: 'now' });
  fs.rmSync(at('data', 'archive', s.talk, 'transcript.jsonl'));
  const f = pathsOf(s.talk).find((p) => p.endsWith('.jsonl'));
  fs.writeFileSync(`${f}.gz`, zlib.gzipSync(fs.readFileSync(f))); fs.rmSync(f);
  const row = (await ok('GET', '/v1/archive')).archives.find((x) => x.id === s.talk);
  const read = await call('GET', `/v1/archive/${s.talk}/transcript`);
  const back = await ok('POST', `/v1/archive/${s.talk}/revive`, {});   // which finds it
  assert.deepEqual([back.resumed, back.restoredCompressed], [true, true]);
  assert.deepEqual([row.transcriptPresent, read.status], [true, 200], JSON.stringify(read.body));
});

test('a chat whose record is damaged: the app shows it, or can delete it, for it holds up every cleaning', async () => {
  const broken = await chat('a broken one');
  const gone = await chat('a deleted one');
  await ok('DELETE', `/v1/chats/${gone.id}`);
  const f = at('data', 'chats', broken.id, 'meta.json');
  const whole = fs.readFileSync(f);
  fs.writeFileSync(f, '');
  try {
    const r = await press('delete');
    assert.equal(r.status, 503);
    const listed = (await ok('GET', '/v1/chats')).chats.some((c) => c.id === broken.id);
    const del = await call('DELETE', `/v1/chats/${broken.id}`);
    assert.ok(listed || del.status === 200, `not in the list, and deleting it answers ${del.status}: only a terminal helps. The words: ${r.body.error}`);
  } finally { fs.mkdirSync(path.dirname(f), { recursive: true }); fs.writeFileSync(f, whole); }
});

test('a chat\'s packed conversation that is damaged: opening it says so, and does not unpack it at every look', async () => {
  const c = await chat('a damaged one');
  const f = pathsOf(c.talk).find((p) => p.endsWith('.jsonl'));
  const gz = zlib.gzipSync(fs.readFileSync(f));
  fs.writeFileSync(`${f}.gz`, gz.subarray(0, gz.length - 6)); fs.rmSync(f);
  const seen = [];
  for (let i = 0; i < 4; i++) seen.push(await call('GET', `/v1/chats/${c.id}/transcript`));
  const tries = readOr(at('daemon.log')).split('\n').filter((l) => l.includes(`could not restore the compressed transcript of ${c.talk}`)).length;
  fs.rmSync(`${f}.gz`);
  assert.ok(tries <= 1 && /packed|compressed|damaged/i.test(seen[0].body.error), `${tries} tries for 4 looks; the words: ${seen[0].status} ${seen[0].body.error}`);
});

test('the daemon cannot hand over which sessions live (no room for the file): nothing is deleted', async () => {
  const gone = await chat('one more');
  await ok('DELETE', `/v1/chats/${gone.id}`);
  await report();
  fs.rmSync(at('data', 'cleanup', 'live.json'), { force: true });
  fs.mkdirSync(at('data', 'cleanup', 'live.json.tmp'));
  try {
    const r = await call('POST', '/v1/cleanup/transcripts', { olderThanDays: 30, action: 'delete' });
    assert.match(readOr(at('daemon.log')), /cleanup: could not write the live list/);
    assert.equal(r.status, 503, `it goes on without the list: ${JSON.stringify({ ...r.body, report: undefined })}`);
  } finally { fs.rmdirSync(at('data', 'cleanup', 'live.json.tmp')); }
});

// ---------------------------------------------------------------- the ways out

test('a damaged chat: in the list, not to be opened, not taken for an empty one, and gone when it is deleted there', async () => {
  const c = await chat('one with a word in it');
  const f = at('data', 'chats', c.id, 'meta.json');
  for (const text of ['', '{"id":', '[]', 'null']) {
    fs.writeFileSync(f, text);
    const row = (await ok('GET', '/v1/chats')).chats.find((x) => x.id === c.id);
    assert.deepEqual([row.title, row.damaged, row.sealed, row.running, row.pending], ['Damaged chat', true, true, false, 0], JSON.stringify(text));
  }
  for (const p of ['', '/transcript']) assert.match((await call('GET', `/v1/chats/${c.id}${p}`)).body.error, /record on the server is damaged.*only be deleted/);
  assert.equal((await call('POST', `/v1/chats/${c.id}/messages`, { text: 'x' })).status, 500);
  assert.equal((await call('DELETE', `/v1/chats/${c.id}?ifEmpty=1`)).status, 409);
  assert.equal(fs.existsSync(f), true);
  await ok('DELETE', `/v1/chats/${c.id}`);
  assert.equal((await ok('GET', '/v1/chats')).chats.some((x) => x.id === c.id), false);
  assert.equal((await press('delete')).status, 200, 'and the cleanup works again');
});

test('a chat whose record breaks while it answers is not deleted under the answer, but right after it', async () => {
  const c = await chat('a word');
  await ok('POST', `/v1/chats/${c.id}/messages`, { text: 'slowly' });
  fs.writeFileSync(at('data', 'chats', c.id, 'meta.json'), '{"id":');
  const no = await call('DELETE', `/v1/chats/${c.id}`);
  assert.deepEqual([no.status, no.body.error], [409, 'this chat is still working. Wait until it has finished, then delete it']);
  const row = (await ok('GET', '/v1/chats')).chats.find((x) => x.id === c.id);
  assert.deepEqual([row.title, row.running], ['Damaged chat', true]);
  fs.writeFileSync(at('claude', 'go'), '');
  await until('the end of the answer', async () => (await call('DELETE', `/v1/chats/${c.id}`)).status === 200);
  assert.equal(fs.existsSync(at('data', 'chats', c.id)), false);
  assert.equal((await ok('GET', '/v1/chats')).chats.some((x) => x.id === c.id), false);
});

test('a packed conversation: four who open it get it, one message goes on in it, and a damaged one is not gone on with', async () => {
  const pack = (c, cut = 0) => {
    const f = pathsOf(c.talk).find((p) => p.endsWith('.jsonl')); const gz = zlib.gzipSync(fs.readFileSync(f));
    fs.writeFileSync(`${f}.gz`, gz.subarray(0, gz.length - cut)); fs.rmSync(f);
  };
  const c = await chat('a packed one');
  pack(c);
  const got = await Promise.all([1, 2, 3, 4].map(() => call('GET', `/v1/chats/${c.id}/transcript`)));
  assert.deepEqual(got.map((r) => [r.status, r.body.events.length > 0]), Array(4).fill([200, true]));
  assert.deepEqual(left(c.talk), WHOLE);
  assert.equal(readOr(at('daemon.log')).split(`restored the compressed transcript of ${c.talk}`).length - 1 >= 1, true);
  assert.ok(!readOr(at('daemon.log')).includes(`could not restore the compressed transcript of ${c.talk}`), 'nobody unpacked it for nothing');
  pack(c);
  const before = original(c.talk).length;
  await ok('POST', `/v1/chats/${c.id}/messages`, { text: 'and more' });
  await until('the second answer', () => meta(c.id).finishedRuns >= 2);
  assert.match(original(c.talk), /a packed one[\s\S]*and more/, `it had ${before}`);
  pack(c, 6);
  const no = await call('POST', `/v1/chats/${c.id}/messages`, { text: 'lost?' });
  assert.equal(no.status, 500);
  assert.match(no.body.error, /^Nothing was sent: this conversation is packed, and the packed file is damaged \(/);
  assert.ok(!readOr(at('data', 'chats', c.id, 'messages.jsonl')).includes('lost?'));
  await ok('DELETE', `/v1/chats/${c.id}`);
});

test('a session archived on a full disk gets its copy as soon as there is room; a damaged original is brought back from the copy', async () => {
  const s = await session('later');
  const tmpFile = at('data', 'archive', s.talk, 'transcript.jsonl.tmp');
  fs.mkdirSync(tmpFile, { recursive: true });
  await ok('POST', `/v1/sessions/${s.name}/archive`, { mode: 'now' });
  assert.equal(copyOf(s.talk), '');
  fs.rmdirSync(tmpFile);
  await until('the copy', () => recordOf(s.talk).transcriptBytes > 0);
  assert.equal(copyOf(s.talk), original(s.talk));
  assert.equal(recordOf(s.talk).transcriptBytes, original(s.talk).length);

  const f = pathsOf(s.talk).find((p) => p.endsWith('.jsonl'));
  fs.writeFileSync(`${f}.gz`, zlib.gzipSync(fs.readFileSync(f)).subarray(0, 60)); fs.rmSync(f);
  const back = await ok('POST', `/v1/archive/${s.talk}/revive`, {});
  assert.deepEqual([back.resumed, back.restoredTranscript, back.restoredCompressed], [true, true, false]);
  assert.match(original(s.talk), /the last word/);
});
