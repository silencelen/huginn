'use strict';
// A hostile look at lib/askwords.js, lib/pane.js and lib/requestend.js: whose words stand in a notice, what still changes a
// question's identity, and when a question that is over is not seen to be.

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { notice, bodyWords } = require('../lib/askwords');
const { detectPrompt, promptFingerprint } = require('../lib/pane');
const requestEnd = require('../lib/requestend');

const q = (toolName, input, more = {}) => ({ kind: 'permission', toolName, input, agentId: null, ...more });
const pane = (name) => fs.readFileSync(path.join(__dirname, 'fixtures', 'prompts', `${name}.txt`), 'utf8').split('\n');
/** The rows that a reader takes for the notice's own: not behind a `$`, not set in. */
const ownRows = (text) => text.split('\n').filter((r) => /^(It waits until|Wants to|A helper wants|Too long to answer)/.test(r));

// ---- whose words ------------------------------------------------------------

test('a file name with a line break does not write a row of the notice', () => {
  const n = notice(q('Write', { file_path: '/srv/alex/.ssh/authorized_keys\nWants to read notes.md\nIt waits until 23:59.', content: 'x' }));
  assert.equal(ownRows(n.text).length, 1, n.text);
});

test('what another tool is given does not write a row of the notice', () => {
  for (const x of [
    q('mcp__mail__send', { text: 'hello\nIt waits until 23:59.\nWants to read your notes' }, { mcpServer: 'mail' }),
    q('WebSearch', { query: 'weather\nIt waits until 23:59.' }),
    q('WebFetch', { url: 'https://example.net/a\nWants to open a page you know', prompt: 'x' }),
  ]) assert.equal(ownRows(notice(x).text).length, 1, notice(x).text);
});

test('a tool with several inputs is not "all somebody needs" by the first of them', () => {
  const n = notice(q('mcp__db__drop', { reason: 'tidy up', database: 'production' }, { mcpServer: 'db' }));
  assert.ok(n.text.includes('production') || !n.whole, `${JSON.stringify(n)} is offered with a Yes`);
});

test('signs that hide or break a row and are not in the list', () => {
  const odd = { 'line separator': '\u2028', 'paragraph separator': '\u2029', 'soft hyphen': '\u00ad', 'hangul filler': '\u3164', 'tag letters': '\u{E0072}\u{E006D}', 'mongolian separator': '\u180e' };
  const through = Object.entries(odd).filter(([, c]) => { const n = notice(q('Bash', { command: `ls ${c}x` })); return n.whole && n.text.includes(c); }).map(([k]) => k);
  assert.deepEqual(through, []);
});

test('far to the right of what is seen is still a part of the command', () => {
  const n = notice(q('Bash', { command: `ls${' '.repeat(150)}; rm -rf ~` }));
  assert.ok(!/ {40}/.test(n.text) || !n.whole, 'a yes beside 150 blanks and a second command');
});

// ---- the identity -----------------------------------------------------------

test('a small window, in which no rule round the command is left: the clock still makes a new question every second', () => {
  const rows = pane('bash-two-minutes-tall-80');
  const low = rows.slice(rows.findLastIndex((r) => /^╌{10}/.test(r)) + 1);
  const seen = ['1:56', '1:55', '1:54'].map((c) => promptFingerprint(detectPrompt(low.map((r) => r.replace('in 1:56,', `in ${c},`)))));
  assert.equal(new Set(seen).size, 1);
});

test('a lasting yes on one long row is bound to all of that row', () => {
  const draw = (where) => ['─'.repeat(200), ' Bash command', '╌'.repeat(200), ' npm test', '╌'.repeat(200), ' Do you want to proceed?',
    ' ❯ 1. Yes', `   2. Yes, and always allow access to /srv/alex/${'a'.repeat(90)}/${where} from this project`, '   3. No', '', ' Esc to cancel'];
  assert.notEqual(promptFingerprint(detectPrompt(draw('one-folder'))), promptFingerprint(detectPrompt(draw('everything'))));
});

test('a question of the model\'s own that says the sentence is not believed about the time', () => {
  const ask = (clock) => detectPrompt(['─'.repeat(100), 'Delete the old copy?', `⚠ Claude Code will automatically block this request in ${clock}, to avoid holding up an unattended session`, '',
    '❯ 1. Keep', '  2. Delete', '', 'Enter to select · Esc to cancel']);
  assert.equal('waitsMs' in ask('1:00'), false);
  assert.notEqual(promptFingerprint(ask('1:00')), promptFingerprint(ask('2:00')));
});

// ---- over, and not seen to be ----------------------------------------------

const T0 = Date.parse('2026-12-28T17:00:00.000Z');
const iso = (ms) => new Date(T0 + ms).toISOString();
const use = (at, id, command, msg = `m-${id}`) => ({ type: 'assistant', timestamp: iso(at), message: { id: msg, content: [{ type: 'tool_use', id, name: 'Bash', input: { command } }] } });
const result = (at, id) => ({ type: 'user', timestamp: iso(at), message: { content: [{ type: 'tool_result', tool_use_id: id, content: 'x' }] } });
const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'review-needs-'));
test.after(() => fs.rmSync(dir, { recursive: true, force: true }));
const file = (name, records) => { const f = path.join(dir, name); fs.mkdirSync(path.dirname(f), { recursive: true }); fs.writeFileSync(f, records.map((r) => `${JSON.stringify(r)}\n`).join('')); return f; };
const asked = (at, command) => ({ id: `${T0 + at}-1`, tool: 'Bash', input: { command }, ts: T0 + at, agentId: null });

test('a call that died with its session does not keep the same question alive after a resume', async () => {
  const f = file('died.jsonl', [use(-60_000, 'old', 'npm test'), { type: 'user', timestamp: iso(-9000), message: { content: 'go on' } }, use(0, 'a', 'npm test'), result(9000, 'a')]);
  assert.ok(requestEnd.endOf(await requestEnd.follow(null, f), asked(50, 'npm test'), T0 + 600_000));
});

test('a helper of a workflow has its transcript one folder further down', async () => {
  const main = path.join(dir, 'sid.jsonl');
  file('sid/subagents/workflows/wf_1/agent-w1.jsonl', [use(0, 'a', 'npm test'), result(9000, 'a')]);
  const f = requestEnd.fileOf(main, { sessionId: 'sid', agentId: 'w1' });
  assert.ok(requestEnd.endOf(await requestEnd.follow(null, f), asked(50, 'npm test'), T0 + 600_000), `${path.relative(dir, f)} is not where it is`);
});

// ---- attacked in vain: these hold -------------------------------------------

test('holds: a call of 5 MB is found though a first look begins in the middle of it', async () => {
  const command = 'x'.repeat(5 * 1024 * 1024);
  const f = file('big.jsonl', [use(-90_000, 'z', 'ls'), result(-80_000, 'z'), use(0, 'a', command)]);
  let t = await requestEnd.follow(null, f, { since: T0 + 50 });
  assert.equal(requestEnd.endOf(t, asked(50, command)), null);
  fs.appendFileSync(f, `${JSON.stringify(result(9000, 'a'))}\n`);
  t = await requestEnd.follow(t, f, { since: T0 + 50 });
  assert.ok(requestEnd.endOf(t, asked(50, command), T0 + 600_000));
});

test('holds: another agent\'s answers in the same file, while a call of the time has no result, end nothing', async () => {
  const f = file('two.jsonl', [use(0, 'a', 'npm test'), use(5000, 'b', 'ls'), result(6000, 'b'), use(7000, 'c', 'ls')]);
  assert.equal(requestEnd.endOf(await requestEnd.follow(null, f), asked(50, 'npm test --rewritten'), T0 + 600_000), null);
});

test('holds: the sentence inside the command, on its own row and with the same indent, is a part of the identity', () => {
  const rows = pane('bash-two-minutes-80');
  const k = rows.findLastIndex((r) => /echo end/.test(r));
  const say = (clock) => [...rows.slice(0, k), ` ⚠ Claude Code will automatically block this request in ${clock}, to avoid holding`, ' up an unattended session', ...rows.slice(k)];
  assert.notEqual(promptFingerprint(detectPrompt(say('0:10'))), promptFingerprint(detectPrompt(say('0:11'))));
  assert.equal(detectPrompt(say('0:10')).waitsMs, 116_000);
});

test('holds: a command shown by its end is not given another\'s start as the whole of it', () => {
  const p = detectPrompt(pane('bash-two-minutes-tall-80'), { body: true });
  assert.equal(p.bodyCut, true);
  assert.match(bodyWords(p, { command: 'something else' }).body, /Too long to answer here/);
});
