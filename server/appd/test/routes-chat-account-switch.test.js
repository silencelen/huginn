'use strict';
// The apps' chats after an account switch, against a real daemon with a stand-in for Claude Code.
//
// A chat's turn is a `claude -p`, with `--resume` from the second on. Claude Code 2.1.341 and later does not go on with
// a conversation that was started with another account, unless `--allow-account-switch` is on its command line; an older
// one ends at once on that option. (What decides, and what a chat says of a refusal: chat-account-switch.test.js.)
//
// The stand-in notes a conversation's account in its transcript as Claude Code does (`session-owner`) and refuses in
// three ways: as a resume that cannot begin was seen to on 2.1.355 (one result event with `errors`, the same on stderr,
// exit 1), on stderr alone, and in the middle of its work (the record of fixtures/transcripts/account-refused.jsonl, as
// an event). The sentence of the first two is put together from the program's own words; the whole one was not seen.
//
// SAFETY: no real `claude`, no login, no real session: the stand-in is first on the PATH, HOME and every folder are the
// test's own, on a port of its own.

require('./no-owner-contact'); // before any daemon is spawned
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');

let PORT = 29760 + (process.pid % 20);
const { freePortInBlock, ownDaemon } = require('./daemon-port');
require('./retry-fetch');
const { stopDaemon } = require('./stop-daemon');

const FLAG = '--allow-account-switch';
const ONE = '00000000-0000-4000-8000-0000000000a1';
const TWO = '00000000-0000-4000-8000-0000000000b2';
const REFUSAL = 'This session was started with sam.placeho@example.org, and this run would send its history using '
  + `kim.placeho@example.net. To continue on the current sign-in, add ${FLAG} (same session) or --fork-session (a copy).`;
const NOT_SENT = 'Not sent: this conversation was started with another account.';

const CLAUDE = `#!/usr/bin/env node
const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');
const tmp = process.env.HG_CHAT_TMP;
const own = (f) => { try { return fs.readFileSync(path.join(tmp, f), 'utf8').trim(); } catch { return ''; } };
const argv = process.argv.slice(2);
if (argv[0] === '--version') { console.log('a wrapper of its own'); process.exit(0); }
const until = async (fn) => { for (const by = Date.now() + 30_000; !fn() && Date.now() < by;) await new Promise((r) => setTimeout(r, 50)); };
let text = '';
process.stdin.on('data', (d) => { text += d; });
process.stdin.on('end', async () => {
  const say = (o) => process.stdout.write(JSON.stringify(o) + '\\n');
  const fail = (why) => { process.stderr.write(why + '\\n'); process.exitCode = 1; };
  fs.appendFileSync(path.join(tmp, 'runs'), JSON.stringify({ argv, text }) + '\\n');
  const flag = argv.includes('${FLAG}');
  const binds = Number(own('version').split('.')[2]) >= 341;
  if (flag && !binds) return fail("error: unknown option '${FLAG}'");
  const resumed = argv.includes('--resume') ? argv[argv.indexOf('--resume') + 1] : null;
  const session_id = resumed || crypto.randomUUID();
  const file = path.join(tmp, 'claude', 'projects', 'p', session_id + '.jsonl');
  const record = (o) => fs.appendFileSync(file, JSON.stringify({ ...o, sessionId: session_id, timestamp: new Date().toISOString() }) + '\\n');
  if (!resumed) record({ type: 'session-owner', accountUuid: own('account'), via: 'login' });
  const owner = JSON.parse(fs.readFileSync(file, 'utf8').split('\\n')[0]).accountUuid;
  await until(() => !own('hold'));
  if (binds && !flag && owner !== own('account')) {
    const why = own('refusal');
    if (own('how') !== 'stderr') say({ type: 'result', subtype: 'error_during_execution', is_error: true, duration_ms: 0, num_turns: 0, session_id: crypto.randomUUID(), errors: [why] });
    return fail(why);
  }
  say({ type: 'system', subtype: 'init', session_id });
  record({ type: 'user', message: { role: 'user', content: text } });
  const answer = (t) => {
    const message = { model: 'claude-opus-5-6', role: 'assistant', content: [{ type: 'text', text: t }] };
    record({ type: 'assistant', message });
    say({ type: 'assistant', message, session_id });
  };
  if (text.includes('until the account changes')) {
    answer('I have begun.');
    await until(() => own('account') !== owner);
    const { message, error, apiError } = JSON.parse(own('refused-record'));
    record({ type: 'assistant', message, error, apiError, isApiErrorMessage: true });
    say({ type: 'assistant', message, session_id, error, is_api_error_message: true, api_error: apiError });
    say({ type: 'result', subtype: 'success', is_error: true, api_error: apiError, duration_ms: 5, num_turns: 2, session_id, result: message.content[0].text });
    process.exitCode = 1;
    return;
  }
  answer('Answered: ' + text);
  say({ type: 'result', subtype: 'success', is_error: false, duration_ms: 5, num_turns: 1, session_id, result: 'Answered: ' + text });
});
`;

let tmp, token, daemon;
let builds = 0;
const at = (...p) => path.join(tmp, ...p);
const readOr = (f, or = '') => { try { return fs.readFileSync(f, 'utf8'); } catch { return or; } };
const put = (f, text) => fs.writeFileSync(at(f), text);
const wait = (ms) => new Promise((r) => { setTimeout(r, ms); });

async function until(what, fn, ms = 45_000) {
  for (const by = Date.now() + ms; ;) {
    const v = await fn();
    if (v) return v;
    if (Date.now() > by) throw new Error(`timed out waiting for ${what}\n${readOr(at('daemon.log')).slice(-2500)}`);
    await wait(100);
  }
}

async function api(method, pathname, body) {
  const res = await fetch(`http://127.0.0.1:${PORT}${pathname}`, {
    method,
    headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json' },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  const text = await res.text();
  let parsed = text;
  try { parsed = JSON.parse(text); } catch { /* an event stream */ }
  assert.ok(res.status < 300, `${method} ${pathname}: ${res.status} ${text.slice(0, 300)}`);
  return parsed;
}

/** What the stand-in was started with, for the turns whose text has [words] in it. */
const runs = (words) => readOr(at('runs')).split('\n').filter(Boolean).map((l) => JSON.parse(l)).filter((r) => r.text.includes(words));
const resumes = ({ argv }) => (argv.includes('--resume') ? argv[argv.indexOf('--resume') + 1] : null);
const newChat = async (title) => (await api('POST', '/v1/chats', { mode: 'ask', title })).id;
const send = (id, text) => api('POST', `/v1/chats/${id}/messages`, { text });
const rowOf = async (id) => (await api('GET', '/v1/chats')).chats.find((c) => c.id === id);
const pageOf = async (id) => (await api('GET', `/v1/chats/${id}/transcript`)).events;
const notesOf = async (id) => (await pageOf(id)).filter((e) => e.noteId != null).map((e) => e.text);
const idle = (id, turns) => until(`${turns} turns`, async () => { const c = await rowOf(id); return !c.running && !c.pending && c.finishedRuns >= turns; });

/** `claude` is a Claude Code [version] from now on; the daemon knows that only where [known]. */
async function install(version, { known = true } = {}) {
  // Counted before it is there: the daemon looks five times a second.
  const generations = () => [...readOr(at('daemon.log')).matchAll(/runtime: generation .*claude ([^,]+), appd/g)];
  const had = generations().length;
  put('version', version);
  if (known) put('bin/package.json', JSON.stringify({ name: '@anthropic-ai/claude-code', version }));
  else fs.rmSync(at('bin', 'package.json'), { force: true });
  fs.writeFileSync(at('bin', 'claude.new'), `${CLAUDE}// build ${++builds}${' '.repeat(builds)}\n`, { mode: 0o755 });
  fs.renameSync(at('bin', 'claude.new'), at('bin', 'claude'));
  if (!daemon) return;
  await until('the daemon to see it', () => generations().slice(had).some((m) => m[1] === (known ? version : 'version pending')));
}

/** A chat that has had its turns with account one, as it lies on the disk. */
function chatOnDisk(title, said, meta = {}) {
  const id = crypto.randomUUID();
  const claudeSessionId = crypto.randomUUID();
  const ts = Math.floor(Date.now() / 1000) - 3600;
  fs.mkdirSync(at('data', 'chats', id), { recursive: true });
  put(`data/chats/${id}/meta.json`, JSON.stringify({ id, title, mode: 'ask', createdAt: ts, updatedAt: ts, claudeSessionId, turns: 1, finishedRuns: 1, pending: [], ...meta }));
  put(`data/chats/${id}/messages.jsonl`, said.map((m) => `${JSON.stringify({ ...m, ts })}\n`).join(''));
  put(`claude/projects/p/${claudeSessionId}.jsonl`, `${JSON.stringify({ type: 'session-owner', accountUuid: ONE, via: 'login', sessionId: claudeSessionId })}\n`);
  return { id, claudeSessionId };
}

let limited, refused;

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-chatswitch-'));
  for (const d of ['bin', 'data', 'state', 'home', 'claude/projects/p']) fs.mkdirSync(at(d), { recursive: true });
  put('refusal', REFUSAL);
  put('refused-record', readOr(path.join(__dirname, 'fixtures', 'transcripts', 'account-refused.jsonl')).trim().split('\n').pop());
  put('account', TWO);
  await install('2.1.355');
  const ended = Date.now() - 60_000;
  limited = chatOnDisk('stopped by the limit', [{ type: 'user', text: 'the turn the limit cut off' }], {
    stall: { at: ended, window: 'session', why: 'the window has not reset yet', resetsAt: ended + 1000, userText: 'the turn the limit cut off', attempts: 0 },
  });
  put('data/headroom.json', JSON.stringify({ resets: [{ window: 'session', at: Date.now() }] }));
  // What 3.30.14 leaves of a refused turn: a result that says nothing, and the person's own words as the chat's last.
  refused = chatOnDisk('refused before the update', [
    { type: 'user', text: 'one' }, { type: 'assistant', text: 'Answered: one' }, { type: 'result', ok: true },
    { type: 'user', text: 'and the disks?' }, { type: 'result', ok: false },
  ], { turns: 2, finishedRuns: 2, lastSnippet: 'and the disks?' });

  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(at('token'), token, { mode: 0o600 });
  const logFd = fs.openSync(at('daemon.log'), 'a');
  PORT = await freePortInBlock(29760, PORT, 20);
  daemon = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
    env: {
      ...process.env,
      PATH: `${at('bin')}:${process.env.PATH}`,
      HOME: at('home'),
      HG_CHAT_TMP: tmp,
      HUGINN_APPD_PORT: String(PORT),
      HUGINN_APPD_BIND: '127.0.0.1',
      HUGINN_USAGE_CCUSAGE: '0',
      HUGINN_APPD_DATA: at('data'),
      HUGINN_APPD_TOKEN_FILE: at('token'),
      HUGINN_APPD_STATE_DIR: at('state'),
      HUGINN_APPD_CLAUDE_DIR: at('claude'),
      HUGINN_APPD_WORKDIR: tmp,
      HUGINN_APPD_TMUX_SOCKET: `huginn-chatswitch-${process.pid}`,
      HUGINN_APPD_RUNTIME_RECHECK_MS: '200',
      HUGINN_APPD_TELEGRAM_SCRIPT: '',
    },
    stdio: ['ignore', logFd, logFd],
  });
  daemon.on('error', (e) => { throw e; });
  await ownDaemon(daemon, () => readOr(at('daemon.log')), PORT);
});

after(async () => {
  if (daemon) await stopDaemon(daemon);
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('a chat goes on under the account in use now, and its first turn has no such option', async () => {
  put('account', ONE);
  const id = await newChat('a new one');
  await send(id, 'first of the new');
  await idle(id, 1);
  put('account', TWO);
  await send(id, 'second of the new');
  await idle(id, 2);
  const [first] = runs('first of the new');
  const [second] = runs('second of the new');
  assert.deepEqual([resumes(first), first.argv.includes(FLAG)], [null, false]);
  assert.deepEqual([resumes(second), second.argv.includes(FLAG)], [(await rowOf(id)).claudeSessionId, true]);
  assert.deepEqual((await pageOf(id)).map((e) => e.text),
    ['first of the new', 'Answered: first of the new', 'second of the new', 'Answered: second of the new']);
});

test('so do one that was refused before the update, and the turn that a limit cut off', async () => {
  await send(refused.id, 'and the disks now?');
  await idle(refused.id, 3);
  await until('the turn after the reset', async () => { await api('PATCH', '/v1/headroom/settings', {}); return runs('the limit cut off').length; });
  await idle(limited.id, 2);
  for (const [chat, words] of [[refused, 'and the disks now?'], [limited, 'the turn the limit cut off']]) {
    const [run, ...more] = runs(words);
    assert.deepEqual([resumes(run), run.argv.includes(FLAG), more], [chat.claudeSessionId, true, []], words);
    assert.equal((await rowOf(chat.id)).lastSnippet, `Answered: ${words}`);
  }
});

test('a Claude Code without the option, or of no known version, is not given it', async () => {
  for (const [version, known] of [['2.1.340', true], ['2.1.355', false]]) {
    await install(version, { known });
    put('account', TWO);
    const words = `once more with ${version}`;
    const id = await newChat(version);
    await send(id, `${words}, first`);
    await idle(id, 1);
    await send(id, `${words}, second`);
    await idle(id, 2);
    assert.deepEqual(runs(words).map((r) => [!!resumes(r), r.argv.includes(FLAG)]), [[false, false], [true, false]], version);
    assert.equal((await rowOf(id)).lastSnippet, `Answered: ${words}, second`);
  }
});

test('a chat that is refused says so, keeps every word of the message, and goes on with the next', async () => {
  for (const how of ['result', 'stderr']) {
    await install('2.1.355', { known: false });
    put('how', how);
    put('account', ONE);
    const id = await newChat(how);
    await send(id, `begin (${how})`);
    await idle(id, 1);
    put('account', TWO);
    const message = `Look at these (${how}):\n\n${'a line of a longer list\n'.repeat(30)}\nand tell me the LAST one.`;
    const stream = await api('POST', `/v1/chats/${id}/messages?stream=1`, { text: message });
    await idle(id, 2);
    const [note, ...more] = await notesOf(id);
    assert.deepEqual(more, []);
    assert.match(note, /^A message you sent was not delivered, because this conversation was started with another account\.\n/);
    assert.ok(note.includes(`“${message}”`), note);
    assert.match(note, /\n\nNothing was sent to Claude\. To go on under the account in use now, start a new chat\. To go on in this one, switch back to the account it was started with\.$/);
    assert.equal((await rowOf(id)).lastSnippet, NOT_SENT);
    assert.ok(stream.includes(NOT_SENT), stream);
    assert.equal((await pageOf(id)).at(-1).text, note, 'after what the chat had said before');
    for (const [where, text] of Object.entries({
      stream, chat: JSON.stringify(await api('GET', `/v1/chats/${id}`)), journal: readOr(at('daemon.log')), store: readOr(at('data', 'chats', id, 'messages.jsonl')),
    })) assert.doesNotMatch(text, /placeho/, `${how}: ${where}`);

    await install('2.1.355');
    await wait(1_100);                                   // a page puts its notes in place by the second
    await send(id, `go on (${how})`);
    await idle(id, 3);
    const [run] = runs(`go on (${how})`);
    assert.deepEqual([resumes(run), run.argv.includes(FLAG)], [(await rowOf(id)).claudeSessionId, true]);
    assert.equal((await pageOf(id)).at(-1).text, `Answered: go on (${how})`);
    assert.equal((await notesOf(id)).length, 1);
  }
});

test('what waits behind a refused message is not sent into the next refusal', async () => {
  await install('2.1.355', { known: false });
  put('how', 'result');
  put('account', ONE);
  const id = await newChat('queued');
  await send(id, 'begin (queued)');
  await idle(id, 1);
  put('account', TWO);
  put('hold', '1');
  await send(id, 'refused (queued)');
  assert.equal((await send(id, 'behind it (queued)')).queued, true);
  put('hold', '');
  await idle(id, 2);
  const [note, ...more] = await notesOf(id);
  assert.deepEqual(more, []);
  assert.match(note, /^2 messages you sent were not delivered, because this conversation was started with another account\.\n/);
  assert.ok(note.indexOf('“refused (queued)”') > 0 && note.indexOf('“behind it (queued)”') > note.indexOf('“refused (queued)”'), note);
  await wait(500);
  assert.equal(runs('behind it (queued)').length, 0);
});

test('an account that changes while Claude answers ends that turn, and the next one goes on', async () => {
  await install('2.1.355');
  put('account', ONE);
  const id = await newChat('in the middle');
  await send(id, 'Work until the account changes.');
  await until('its first words', () => readOr(at('data', 'chats', id, 'messages.jsonl')).includes('I have begun.'));
  assert.equal((await send(id, 'and after that')).queued, true);
  put('account', TWO);
  await idle(id, 2);
  assert.deepEqual(await notesOf(id), ['Claude\'s answer stops here, because the account changed while it was working. '
    + 'The next message goes on under the account in use now, and the conversation so far is sent with it.']);
  const [run] = runs('and after that');
  assert.deepEqual([resumes(run), run.argv.includes(FLAG)], [(await rowOf(id)).claudeSessionId, true]);
  assert.equal((await rowOf(id)).lastSnippet, 'Answered: and after that');
  assert.doesNotMatch(readOr(at('data', 'chats', id, 'messages.jsonl')), /choose which account/, 'advice that holds only in a terminal');
});
