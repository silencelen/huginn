'use strict';
// What a chat's run has reported is on the chat's page at once, before Claude Code has written it into the conversation's file (lib/reported): against a real daemon with a
// stand-in for Claude Code that reports and writes when the test says so. The lines are shaped as those of 2.1.355, where the stream's and the file's have the same uuid,
// words and time, and a message goes into the file as a whole.
//
// SAFETY: no real `claude`, no login, no real session: the stand-in is first on the PATH, HOME and every folder are the test's own, on a port of its own.

require('./no-owner-contact'); // before any daemon is spawned
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn } = require('node:child_process');
const crypto = require('node:crypto');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');

const { freePortInBlock, ownDaemon } = require('./daemon-port');
const { Reported, WRITTEN_MS } = require('../lib/reported');
const { readTranscript, pageOfLines } = require('../lib/transcript');
require('./retry-fetch');
const { stopDaemon } = require('./stop-daemon');

let PORT = 29040 + (process.pid % 20);

/** Does what the lines of its orders say, one after another: {out} on its stream, {file} into the conversation. */
const CLAUDE = `#!/usr/bin/env node
const fs = require('node:fs'); const path = require('node:path'); const crypto = require('node:crypto');
const tmp = process.env.HG_REPORTED_TMP; const argv = process.argv.slice(2);
if (argv[0] === '--version') { console.log('2.1.355 (Claude Code)'); process.exit(0); }
let text = ''; process.stdin.on('data', (d) => { text += d; });
process.stdin.on('end', async () => {
  const session_id = argv.includes('--resume') ? argv[argv.indexOf('--resume') + 1] : crypto.randomUUID();
  const say = (o) => process.stdout.write(JSON.stringify({ ...o, session_id }) + '\\n');
  const write = (o) => { const { parent_tool_use_id, ...rest } = o; fs.appendFileSync(path.join(tmp, 'claude', 'projects', 'p', session_id + '.jsonl'), JSON.stringify({ parentUuid: null, isSidechain: false, ...rest, sessionId: session_id }) + '\\n'); };
  while (fs.existsSync(path.join(tmp, 'begins-late'))) await new Promise((r) => setTimeout(r, 15));
  write({ type: 'user', message: { role: 'user', content: text }, uuid: crypto.randomUUID(), timestamp: new Date().toISOString() });
  say({ type: 'system', subtype: 'init' });
  for (let done = 0; ; await new Promise((r) => setTimeout(r, 15))) {
    let orders = []; try { orders = fs.readFileSync(path.join(tmp, 'orders'), 'utf8').split('\\n').slice(0, -1); } catch {}
    for (; done < orders.length; done++) {
      const o = JSON.parse(orders[done]);
      if (o.out) say(o.out); if (o.file) write(o.file);
      if (o.end) { say({ type: 'result', subtype: 'success', is_error: false, duration_ms: 5, num_turns: 1, result: 'Done.' }); return; }
    }
  }
});
`;

let tmp, token, daemon;
const at = (...p) => path.join(tmp, ...p);
const readOr = (f, or = '') => { try { return fs.readFileSync(f, 'utf8'); } catch { return or; } };
const wait = (ms) => new Promise((r) => { setTimeout(r, ms); });
async function until(what, fn, ms = 45_000) {
  for (const by = Date.now() + ms; ;) {
    const v = await fn();
    if (v) return v;
    if (Date.now() > by) throw new Error(`timed out waiting for ${what}\n${readOr(at('daemon.log')).slice(-2500)}`);
    await wait(20);
  }
}
async function api(method, pathname, body, headers = {}) {
  const res = await fetch(`http://127.0.0.1:${PORT}${pathname}`, {
    method, headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json', ...headers }, body: body === undefined ? undefined : JSON.stringify(body),
  });
  const text = await res.text();
  let parsed = text;
  try { parsed = JSON.parse(text); } catch { /* an event stream */ }
  return { code: res.status, body: parsed };
}

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-reported-'));
  for (const d of ['bin', 'data', 'state', 'home', 'claude/projects/p']) fs.mkdirSync(at(d), { recursive: true });
  fs.writeFileSync(at('bin', 'claude'), CLAUDE, { mode: 0o755 });
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(at('token'), token, { mode: 0o600 });
  const logFd = fs.openSync(at('daemon.log'), 'a');
  PORT = await freePortInBlock(29040, PORT, 20);
  daemon = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
    env: {
      ...process.env, PATH: `${at('bin')}:${process.env.PATH}`, HOME: at('home'), HG_REPORTED_TMP: tmp,
      HUGINN_APPD_PORT: String(PORT), HUGINN_APPD_BIND: '127.0.0.1', HUGINN_USAGE_CCUSAGE: '0', HUGINN_APPD_DATA: at('data'), HUGINN_APPD_TOKEN_FILE: at('token'),
      HUGINN_APPD_STATE_DIR: at('state'), HUGINN_APPD_CLAUDE_DIR: at('claude'), HUGINN_APPD_WORKDIR: tmp,
      HUGINN_APPD_TMUX_SOCKET: `huginn-reported-${process.pid}`, HUGINN_APPD_TELEGRAM_SCRIPT: '',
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

// ------------------------------------------------------------------ the lines

let n = 0;
/** One block of the message [id], as the stream has it. */
const line = (id, block, more = {}) => ({
  type: 'assistant', message: { id, type: 'message', role: 'assistant', model: 'claude-opus-5-6', content: [block], stop_reason: null, usage: { input_tokens: 10, output_tokens: 5 } },
  parent_tool_use_id: null, uuid: crypto.randomUUID(), timestamp: new Date().toISOString(), ...more,
});
const says = (id, text, more) => line(id, { type: 'text', text }, more);
const calls = (id, name, input, more) => line(id, { type: 'tool_use', id: `toolu_${++n}`, name, input }, more);
const over = { type: 'stream_event', event: { type: 'message_stop' }, parent_tool_use_id: null };

/** A chat at work, and what its page has. */
async function working(first) {
  fs.writeFileSync(at('orders'), '');
  const id = (await api('POST', '/v1/chats', { mode: 'act' })).body.id;
  assert.equal((await api('POST', `/v1/chats/${id}/messages`, { text: first })).code, 202);
  const order = (o) => fs.appendFileSync(at('orders'), `${JSON.stringify(o)}\n`);
  const page = async (query = '', headers) => { const r = await api('GET', `/v1/chats/${id}/transcript${query}`, undefined, headers); assert.equal(r.code, 200, JSON.stringify(r.body).slice(0, 300)); return r.body; };
  const rows = async () => {
    const p = await page();
    assert.deepEqual(p.events.map((e) => e.seq), p.events.map((_, i) => i + 1), 'the rows are numbered as on any page');
    return p.events.map((e) => (e.kind === 'tool' ? `[${e.name}: ${e.input}]` : `${e.queued ? 'waits: ' : ''}${e.text}`));
  };
  await until('the page', async () => (await api('GET', `/v1/chats/${id}/transcript`)).code === 200);
  /** Reports it, and is sure that the server has read that: its own record has it then. */
  const reports = async (l) => {
    const record = async () => (await api('GET', `/v1/chats/${id}`)).body.messages.length; const before = await record();
    order({ out: l }); await until('the report', async () => (await record()) > before);
  };
  const has = (words) => until('the file', async () => readOr(at('claude', 'projects', 'p', `${(await api('GET', `/v1/chats/${id}`)).body.claudeSessionId}.jsonl`)).includes(words));
  const writes = async (...lines) => { for (const l of lines) order({ file: l }); await has(lines.at(-1).uuid); };
  return { id, order, page, rows, reports, writes, has, ends: async () => { order({ end: true }); await until('the end', async () => !(await api('GET', '/v1/chats')).body.chats.find((c) => c.id === id).running); } };
}

// ------------------------------------------------------------------ the page

test('a part is on the page as soon as it is reported, and once, before and after it is written down', async () => {
  const c = await working('When are the plums ripe?');
  const look = says('msg_1', 'I look at the trees.'); const ls = calls('msg_1', 'Bash', { command: 'ls plums' });
  await c.reports(look);
  assert.deepEqual(await c.rows(), ['When are the plums ripe?', 'I look at the trees.']);
  await c.reports(ls);
  assert.deepEqual(await c.rows(), ['When are the plums ripe?', 'I look at the trees.', '[Bash: ls plums]']);
  c.order({ out: over });
  await c.writes(look);
  assert.deepEqual(await c.rows(), ['When are the plums ripe?', 'I look at the trees.', '[Bash: ls plums]'], 'one is written down, and the other is not');
  await c.writes(ls);
  assert.deepEqual(await c.rows(), ['When are the plums ripe?', 'I look at the trees.', '[Bash: ls plums]']);

  // The next one, and a message that waits stands after all of it.
  await c.reports(says('msg_2', 'In the second half of August.'));
  assert.equal((await api('POST', `/v1/chats/${c.id}/messages`, { text: 'And the pears?' })).body.queued, true);
  assert.deepEqual(await c.rows(), ['When are the plums ripe?', 'I look at the trees.', '[Bash: ls plums]', 'In the second half of August.', 'waits: And the pears?']);
  // Over by now, and never written down: as of any chat the page is what the file has.
  const pid = (await c.page()).events.at(-1).pendingId;
  assert.equal((await api('POST', `/v1/chats/${c.id}/pending/${pid}/delete`, {})).code, 200);
  await c.ends();
  assert.deepEqual(await c.rows(), ['When are the plums ripe?', 'I look at the trees.', '[Bash: ls plums]']);
});

test('a message whose turn has come stands there before Claude Code has written it down, and once', async (t) => {
  t.after(() => fs.rmSync(at('begins-late'), { force: true })); // or whoever comes after it waits for that as well
  const c = await working('When are the plums ripe?');
  // One line, as Claude Code has it: with a time of its own each, a second could begin between the two.
  const august = says('msg_7', 'In August.'); await c.reports(august); await c.writes(august);
  for (const text of ['And the pears?', 'And the figs?']) assert.equal((await api('POST', `/v1/chats/${c.id}/messages`, { text })).body.queued, true);
  const first = (await c.rows()).slice(0, -2);
  assert.deepEqual((await c.rows()).slice(-2), ['waits: And the pears?', 'waits: And the figs?']);
  fs.writeFileSync(at('begins-late'), ''); c.order({ end: true });
  await until('the next turn', async () => (await c.page()).pending < 2);
  fs.writeFileSync(at('orders'), '');
  const now = await c.rows();
  assert.deepEqual(now.slice(0, first.length), first);
  // One at a time, or both as one message: nothing of either is gone.
  for (const text of ['And the pears?', 'And the figs?']) assert.equal(now.slice(first.length).filter((r) => r.includes(text)).length, 1, JSON.stringify(now));
  assert.ok(!now[first.length].startsWith('waits: '), JSON.stringify(now));
  fs.renameSync(at('begins-late'), at('has-begun'));
  await c.has('pears');
  assert.deepEqual(await c.rows(), now, 'the same, now that the file has it');
  await c.reports(says('msg_8', 'In September.'));
  assert.deepEqual((await c.rows()).filter((r) => r.includes('pears')).length, 1);
  c.order({ end: true });
});

test('two calls of one message that are the same are two, and an answer that says the same again says it twice', async () => {
  const c = await working('Count them twice.');
  const two = [calls('msg_3', 'Bash', { command: 'wc -l plums' }), calls('msg_3', 'Bash', { command: 'wc -l plums' })]; two[1].timestamp = two[0].timestamp;
  for (const l of two) await c.reports(l);
  assert.deepEqual(await c.rows(), ['Count them twice.', '[Bash: wc -l plums]', '[Bash: wc -l plums]']);
  await c.writes(...two);
  assert.deepEqual(await c.rows(), ['Count them twice.', '[Bash: wc -l plums]', '[Bash: wc -l plums]']);
  await c.reports(says('msg_4', 'Eight.')); const first = (await c.page()).events.at(-1);
  await c.writes(says('msg_4', 'Eight.', { timestamp: new Date(first.ts * 1000).toISOString() }));
  await c.reports(says('msg_5', 'Eight.', { timestamp: new Date((first.ts + 2) * 1000).toISOString() }));
  assert.deepEqual((await c.rows()).slice(3), ['Eight.', 'Eight.']);
  await c.ends();
});

test('only the newest page has them, with the ids of the calls for who asks for those, and nothing of a helper', async () => {
  const c = await working('Ask somebody.');
  const had = (await c.page()).nextOffset;
  await c.reports(says('msg_6', 'I ask a helper.')); const ask = calls('msg_6', 'Agent', { description: 'Look at the pears', prompt: 'Look.' });
  await c.reports(ask);
  await c.reports(says('msg_h', 'I am the helper.', { parent_tool_use_id: ask.message.content[0].id }));
  const page = await c.page('', { 'x-huginn-tool-ids': '1' });
  assert.deepEqual(page.events.map((e) => e.detail || e.text), ['Ask somebody.', 'I ask a helper.', 'Look at the pears']);
  assert.deepEqual(page.toolIds, { 3: ask.message.content[0].id });
  assert.equal('toolIds' in (await c.page()), false);
  assert.equal(page.nextOffset, had, 'who goes on from here reads them in the file');
  assert.deepEqual((await c.page(`?offset=${had}`)).events, []);
  assert.deepEqual((await c.page(`?until=${had}`)).events.map((e) => e.text), ['Ask somebody.']);
  await c.ends();
});

// ------------------------------------------------------------------ by itself

test('the rows are those that a file has for the same lines', () => {
  const ts = '2027-01-02T08:30:00.500Z'; const lines = [
    line('m', { type: 'thinking', thinking: 'Plums are ripe when they come off by themselves.', signature: 'x' }, { timestamp: ts }), says('m', 'Two things:\n\n- plums\n- pears', { timestamp: ts }),
    calls('m', 'Bash', { command: 'ls plums', description: 'Look' }, { timestamp: ts }), calls('m', 'Agent', { description: 'Look at the pears', prompt: 'Look.' }, { timestamp: ts }),
    calls('m', 'Skill', { skill: 'fruit', args: 'plums' }, { timestamp: ts }), calls('m', 'Workflow', { script: "export const meta = { name: 'harvest', description: 'd' }" }, { timestamp: ts }),
    calls('m', 'AskUserQuestion', { questions: [{ question: 'Which tree?', header: 'Tree', multiSelect: false, options: [{ label: 'The old one', description: '' }, { label: 'The young one', description: '' }] }] }, { timestamp: ts }),
  ].map((l) => JSON.stringify(l));
  const file = at('lines.jsonl'); fs.writeFileSync(file, `${lines.join('\n')}\n`);
  const own = pageOfLines(lines).events;
  assert.deepEqual(own, readTranscript(file).events);
  assert.deepEqual(own.map((e) => e.kind), ['thinking', 'assistant', 'tool', 'tool', 'tool', 'tool', 'tool']);
  assert.deepEqual(pageOfLines([]).events, []);
});

test('what is never written down goes some seconds after its message is over, and a long one stays until then', () => {
  let now = 1_000_000; const r = new Reported({ now: () => now }); const texts = (rows = []) => r.after(rows).rows.map((e) => e.text ?? e.name);
  assert.deepEqual(r.after([]), { rows: [], ids: {} });
  r.note(says('m1', 'One.')); now += 20 * 60_000; r.note(calls('m1', 'Write', { file_path: '/srv/plums.md', content: 'plums\n'.repeat(50_000) }));
  assert.deepEqual(texts(), ['One.', 'Write'], 'a call that took twenty minutes to write');
  r.note(over); now += WRITTEN_MS - 1;
  assert.deepEqual(texts(), ['One.', 'Write']);
  now += 1;
  assert.deepEqual(texts(), []);

  // The one before is over as the next begins, also where nothing said so.
  r.note(says('m2', 'Two.')); now += 100; r.note(says('m3', 'Three.'));
  assert.deepEqual(texts(), ['Two.', 'Three.']);
  now += WRITTEN_MS;
  assert.deepEqual(texts(), ['Three.']);
  r.note(says('m4', 'Four.')); r.note(says('m5', 'Five.'));
  assert.equal(r.messages.length, 3, 'and nothing of it is kept');
});

test('what a run was asked goes as the answer begins, also from a page that begins below it', () => {
  let now = Date.UTC(2026, 11, 30, 9); const r = new Reported({ now: () => now }); const texts = (rows) => r.after(rows).rows.map((e) => `${e.seq} ${e.kind}: ${e.text}`);
  const old = [{ seq: 1, kind: 'user', ts: now / 1000 - 60, text: 'And the figs?' }, { seq: 2, kind: 'assistant', ts: now / 1000 - 50, text: 'In September.' }];
  assert.deepEqual(texts(old), []);
  r.ask('And the figs?');
  assert.deepEqual(texts(old), ['3 user: And the figs?'], 'the one before it with the same words is another');
  now += 600_000;
  assert.deepEqual(texts(old), ['3 user: And the figs?'], 'however long it takes to begin');
  const there = (kind, text) => [...old, { seq: 3, kind, ts: now / 1000, text }];
  assert.deepEqual(texts(there('user', 'And the figs?')), []);
  assert.deepEqual(texts(there('command', '/figs')), [], 'a command is written down in other words');
  r.ask('And the figs?');
  assert.deepEqual(texts(there('user', 'And the pears?')), ['4 user: And the figs?'], 'the one before it, asked in the same second');
  assert.deepEqual(texts([...old, { seq: 3, kind: 'user', ts: now / 1000 + 1, text: 'in other words' }]), [], 'written down in the next one');
  assert.deepEqual(texts(there('system', 'a note')), ['4 user: And the figs?']);
  r.note({ type: 'stream_event', event: { type: 'message_start' }, parent_tool_use_id: null });
  r.note(says('msg_9', 'In September.', { timestamp: new Date(now).toISOString() }));
  assert.deepEqual(texts(old), ['3 user: And the figs?', '4 assistant: In September.'], 'in their order');
  now += WRITTEN_MS;
  assert.deepEqual(texts(old), ['3 assistant: In September.'], 'a page that begins below the question does not get it at its end');
});

test('what Claude Code answers itself is none: it stood there twice, for that is written down as the result of a command', () => {
  const r = new Reported(); const cost = says('m', 'Estimated cost: $0.00'); cost.message = { ...cost.message, model: '<synthetic>' }; r.note(cost);
  assert.deepEqual(r.after([{ seq: 1, kind: 'command', ts: 5, text: '/cost' }, { seq: 2, kind: 'command_result', ts: 5, text: 'Estimated cost: $0.00' }]).rows, []);
});

test('a page whose first row is below a call has that by its result', () => {
  const r = new Reported(); const call = calls('m', 'Read', { file_path: '/srv/plums.png' }); r.note(says('m', 'I look at the picture.')); r.note(call);
  const result = { seq: 1, kind: 'tool', ts: 5, name: null, input: null, result: 'a picture' };
  assert.deepEqual(r.after([result], { 1: call.message.content[0].id }).rows, []);
  assert.deepEqual(r.after([result], { 1: 'toolu_other' }).rows.map((e) => e.seq), [2, 3]);
});

test('it keeps only what it can be sure to find again', () => {
  const r = new Reported();
  for (const no of [null, {}, { type: 'user', message: { id: 'm', content: [] }, timestamp: '2027-01-02T08:30:00.000Z' }, says('m', 'No time.', { timestamp: undefined }), says(undefined, 'No name.'),
    says('m', 'You have hit your limit.', { is_api_error_message: true }), says('m', 'A helper.', { parent_tool_use_id: 'toolu_1' }), { type: 'assistant', timestamp: '2027-01-02T08:30:00.000Z' }]) r.note(no);
  assert.deepEqual(r.messages, []);
});
