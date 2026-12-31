'use strict';
// The list of sessions says of each that waits what it asks, in one line and in the words of the notice, since when, and until when
// where the dialog counts down: no client has to ask every session for it.
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const { line, dialogLine } = require('../lib/askwords');
const permhook = require('../lib/permhook');
const sessionreq = require('../lib/sessionreq');
const { rig, wait, bashDialog, BOX, RULE } = require('./asks-rig');

const perm = (toolName, input, more = {}) => ({ kind: 'permission', toolName, input, agentId: null, mcpServer: null, ...more });

// Beside no curl: a line that has both is what scripts/test-no-token-argv.sh looks for in all that is here.
const LOGIN = 'Authorization: Bearer abcdefghijklmnop123456';

test('one line, in the notice\'s words', () => {
  assert.equal(line(perm('Bash', { command: 'npm run build', description: 'Build it' })), 'Wants to run a command: npm run build');
  assert.equal(line(perm('Bash', { command: 'npm test' }, { agentId: 'a' })), 'A helper wants to run a command: npm test');
  assert.equal(line(perm('Bash', { command: 'rm -r old' }, { removes: true })), 'Wants to run a command that deletes files: rm -r old');
  assert.equal(line(perm('Bash', { command: 'cat > a <<E\n\tone\n\n\n     two\nE' })), 'Wants to run a command: cat > a <<E ⏎ one ⏎ two ⏎ E');
  assert.equal(line(perm('Edit', { file_path: '/srv/x/a b.txt', old_string: 'a', new_string: 'b' })), 'Wants to edit "a b.txt"');
  assert.equal(line(perm('WebFetch', { url: 'https://example.net/a', prompt: 'read it' })), 'Wants to open a web page: https://example.net/a');
  assert.equal(line(perm('mcp__notes__add', { title: 'x', text: 'y' }, { mcpServer: 'notes' })), 'Wants to use add from notes: title: x ⏎ text: y');
  assert.equal(line(perm('Monitor', {})), 'Wants to use Monitor');
});

test('no password leaves in it, nothing hides or turns the row, and a megabyte is one line', () => {
  const l = line(perm('Bash', { command: `curl -H "${LOGIN}" https://example.net` }));
  assert.ok(!l.includes('abcdefghijklmnop') && l.includes('curl'), l);
  assert.equal(line(perm('Bash', { command: 'echo \u202Egnp\u200b.exe \u001b[31mred\u0007' })), 'Wants to run a command: echo gnp .exe red');
  const big = line(perm('Bash', { command: `export TOKEN=${'s3cr3t'.repeat(20)}; ${'x y '.repeat(250_000)}` }));
  assert.ok(big.length <= 240 && big.endsWith('…') && !big.includes('s3cr3t'), big);
  assert.ok(!/[\uD800-\uDBFF](?![\uDC00-\uDFFF])/.test(line(perm('Bash', { command: 'a' + '😀'.repeat(300) }))));
});

let R;
before(async () => { R = rig('rows'); await R.start(); });
after(() => R.end());
const LISTS = ['?preview=1&queue=count', '?queue=count'];
const row = async (s, q = LISTS[0]) => (await R.api(`/v1/sessions${q}`)).body.sessions.find((r) => r.name === s.name);
const both = async (s) => { const [a, b] = [await row(s), await row(s, LISTS[1])]; assert.deepEqual(a.asks, b.asks, 'the two lists say the same'); return a; };

test('a permission, a question, a plan, a new session; and one that works or rests says nothing', async () => {
  const s = await R.session(bashDialog('npm run build'));
  const at = Date.now() - 65_000;
  const p = R.park(s, { tool: 'Bash', input: { command: 'npm run build' }, ts: at });
  assert.deepEqual((await both(s)).asks, { text: 'Wants to run a command: npm run build', since: at });

  // It is over in the moment of the look: the word of the session may still say so.
  p.end();
  s.draw(['working', '', ...BOX]);
  await R.until('nothing asked', async () => !('asks' in await both(s)));
  s.word('running');
  assert.ok(!('asks' in await both(s)));

  const a = await R.session([RULE, 'Which colour?', '❯ 1. Red', '     Select Red', '  2. Blue', '     Select Blue', RULE, '  Chat about this', 'Enter to select · ↑/↓ to navigate · Esc to cancel']);
  const input = { questions: [{ question: 'Which\n colour, with key sk-ant-api03-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa?', header: 'Colour', multiSelect: false, options: [{ label: 'Red' }, { label: 'Blue' }] }] };
  R.note('ask', a, input);
  R.park(a, { tool: 'AskUserQuestion', input });
  const said = (await both(a)).asks.text;
  assert.match(said, /^Which ⏎ colour, with key .*\?$/);
  assert.ok(!said.includes('aaaaaaaa'), said);

  const b = await R.session([RULE, ' Ready to code?', '', ' ❯ 1. Yes, and use auto mode', '   2. Yes, manually approve edits', '   3. Tell Claude what to change', '']);
  const ts = Math.floor(Date.now() / 1000) - 30;
  R.note('plan', b, { plan: '# secret plan' }, ts);
  assert.deepEqual((await both(b)).asks, { text: 'The plan is ready. Approve it to go on.', since: ts * 1000 });

  const c = await R.session(BOX, { state: 'running' });
  sessionreq.park(R.state, { kind: 'session', id: c.name }, { directory: '/srv/work', prompt: 'very-private-prompt' });
  const r = await both(c);
  assert.deepEqual([r.state, r.asks.text], ['attention', `session ${c.name} asks to start a session in /srv/work`]);
  assert.ok(!JSON.stringify(r).includes('very-private-prompt'));

  const idle = await R.session(BOX, { state: 'idle' });
  assert.ok(!('asks' in await both(idle)));
});

test('what only the screen shows is said from there, by the list that looks at it', async () => {
  const s = await R.session(['Do you want to create probe.txt?', '', '❯ 1. Yes', '  2. Yes, and do not ask again', '  3. No', '', 'Enter to select · Esc to cancel']);
  const r = await row(s);
  assert.equal(r.asks.text, 'Do you want to create probe.txt?');
  assert.equal(r.asks.since, r.stateSince * 1000);
  assert.equal((await row(s, LISTS[1])).asks.text, 'Do you want to create probe.txt?', 'and remembered for the one that does not');
  s.draw(['Do you want to delete probe.txt?', '', '❯ 1. Yes', '  2. No', '', 'Enter to select · Esc to cancel']);
  await R.until('the next one', async () => ((await row(s)).asks || {}).text === 'Do you want to delete probe.txt?');
});

test('until when, where the dialog counts down', async () => {
  const s = await R.session(fs.readFileSync(path.join(__dirname, 'fixtures', 'prompts', 'bash-two-minutes-80.txt'), 'utf8').trimEnd().split('\n'));
  R.park(s, { tool: 'Bash', input: { command: 'echo start\nrm -f "$NONE"/home/*\necho end' } });
  const until = await R.until('the time', async () => ((await row(s)).asks || {}).waitsUntil);
  assert.ok(until > Date.now() + 60_000 && until < Date.now() + 117_000, String(until - Date.now()));
  const q = (await R.api(`/v1/sessions/${s.name}/questions`)).body.questions[0];
  assert.ok(Math.abs(q.waitsUntil - until) < 5_000);
  for (const l of LISTS) {
    const { asks } = await row(s, l);
    assert.deepEqual([asks.text, asks.waitsUntil], ['Wants to run a command that deletes files: echo start ⏎ rm -f "$NONE"/home/* ⏎ echo end', until], `${l}: the time stands still`);
  }
});

test('two that wait: the one on the screen; a helper\'s in the background is not what the session asks', async () => {
  const s = await R.session(bashDialog('second'));
  R.park(s, { tool: 'Bash', input: { command: 'first one' }, ts: Date.now() - 9_000 });
  R.park(s, { tool: 'Bash', input: { command: 'second' }, ts: Date.now() - 5_000 });
  assert.equal((await row(s)).asks.text, 'Wants to run a command: second');
  const t = await R.session(BOX, { state: 'running' });
  R.park(t, { tool: 'Bash', input: { command: 'a helper\'s' }, agentId: 'a1', agentType: 'Explore', ts: Date.now() - 60_000 });
  assert.ok(!('asks' in await row(t)));
});

test('a new name says it, an ended session and the next of its name say nothing of it', async () => {
  const s = await R.session(['Do you want to create old.txt?', '', '❯ 1. Yes', '  2. No', '', 'Enter to select · Esc to cancel']);
  assert.equal((await row(s)).asks.text, 'Do you want to create old.txt?');
  const to = `${s.name}-new`;
  assert.equal((await R.post(`/v1/sessions/${s.name}/rename`, { name: to })).status, 200);
  assert.equal((await row({ name: to })).asks.text, 'Do you want to create old.txt?');
  R.tmux('kill-session', '-t', `=${to}`);
  const again = await R.session(['nothing to see here'], { name: to });
  for (const q of LISTS) assert.ok(!('asks' in await row(again, q)), q);
});

test('it goes where the question goes, and nowhere else', async () => {
  const s = await R.session(bashDialog('echo very-private-words'));
  R.park(s, { tool: 'Bash', input: { command: 'echo very-private-words' } });
  assert.match((await row(s)).asks.text, /very-private-words/);
  await wait(500);
  assert.ok(!R.log.split('\n').filter((l) => !/alerts: enriched/.test(l)).join('\n').includes('very-private-words'), 'not in the journal');
  const watch = await R.api('/v1/watch?wait=0');
  assert.ok(!watch.text.includes('very-private-words'), 'not in what a phone is woken with');
});

// A hook waits for an hour and then hands its question back to the terminal, where the very same dialog goes on standing. Nobody has
// answered, and "Do you want to proceed?" says nothing of what: the row keeps its words for as long as the dialog is there.
test('a question that stands for more than an hour keeps its words', async () => {
  const said = 'Wants to run a command: npm run build';
  const s = await R.session(bashDialog('npm run build'));
  const p = R.park(s, { tool: 'Bash', input: { command: 'npm run build' }, ts: Date.now() - 3_590_000 });
  assert.equal((await both(s)).asks.text, said);
  p.end();   // as the hook does at its own deadline
  await wait(3_000);
  assert.equal((await both(s)).asks.text, said, 'the hour of the hook is over, the question is not');
});

test('nor does one lose them whose hook is still there after 65 minutes', async () => {
  const s = await R.session(bashDialog('npm run build'));
  const p = R.park(s, { tool: 'Bash', input: { command: 'npm run build' }, ts: Date.now() - 66 * 60_000 });
  assert.equal((await both(s)).asks.text, 'Wants to run a command: npm run build');
  p.end();
});

test('from the dialog alone: rows that go on, a helper, a removal; and nothing where it is no command\'s', () => {
  const said = (rows, more) => { const region = permhook.dialogRegion(rows); return dialogLine(region, permhook.dialogCommandBlock(region), more); };
  const long = `npm run build -- ${'a'.repeat(80)} b`;
  const [first, rest] = [long.slice(0, 58), long.slice(58, 116)];
  assert.equal(said(bashDialog(`${first}\n${rest}`)), `Wants to run a command: ${long}`, 'one row of the command, broken by the width');
  assert.equal(said(bashDialog('one\n  two')), 'Wants to run a command: one ⏎ two');
  assert.equal(said(bashDialog(`curl -H "${LOGIN}" https://example.net`)).includes('abcdefghijkl'), false);
  const two = fs.readFileSync(path.join(__dirname, 'fixtures', 'prompts', 'bash-two-minutes-80.txt'), 'utf8').trimEnd().split('\n');
  assert.equal(said(two, { removes: true }), 'Wants to run a command that deletes files: echo start ⏎ rm -f "$NONE"/home/* ⏎ echo end');
  assert.equal(said(fs.readFileSync(path.join(__dirname, 'fixtures', 'prompts', 'bash-two-minutes-tall-80.txt'), 'utf8').trimEnd().split('\n')), null, 'only its end is there');
  assert.equal(said(fs.readFileSync(path.join(__dirname, 'fixtures', 'prompts', 'agents', 'bash-from-agent-90.txt'), 'utf8').trimEnd().split('\n')).startsWith('A helper wants to run a command: '), true);
  assert.equal(said([RULE, 'Which colour?', '❯ 1. Red', '  2. Blue', RULE]), null);
});

test('after a restart the row has the words of the dialog that stands there, and another tool\'s keeps its own while it does', async () => {
  const s = await R.session(bashDialog('npm run build'));
  const fetchDialog = [RULE, ' Fetch', '', '   https://example.net/a', '', ' Do you want to allow Claude to fetch this content?', ' ❯ 1. Yes', '   2. No', '', ' Esc to cancel'];
  const t = await R.session(fetchDialog);
  const p = R.park(t, { tool: 'WebFetch', input: { url: 'https://example.net/a', prompt: 'read it' }, ts: Date.now() - 3_590_000 });
  const said = 'Wants to open a web page: https://example.net/a';
  assert.equal((await both(t)).asks.text, said);
  const { since } = (await both(t)).asks;
  p.end();
  await wait(5_500);
  assert.deepEqual((await both(t)).asks, { text: said, since }, 'the same dialog, since when it asked');
  t.draw([...fetchDialog.slice(0, 3), '   https://example.net/other', ...fetchDialog.slice(4)]);
  await R.until('another one in its place', async () => ((await row(t)).asks || {}).text === 'Do you want to allow Claude to fetch this content?');
  await R.stop();
  await R.start();
  assert.equal((await both(s)).asks.text, 'Wants to run a command: npm run build');
  assert.equal((await both(t)).asks.text, 'Do you want to allow Claude to fetch this content?', 'of what it would do only the dialog is there');
});
