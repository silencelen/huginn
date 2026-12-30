'use strict';
// What a notice says of a question (lib/askwords.js), and what the dialog's own rows become for one.

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { notice, bodyWords, endsWith, clock, TOO_LONG } = require('../lib/askwords');
const { detectPrompt } = require('../lib/pane');

const bash = (command, more = {}) => ({ kind: 'permission', toolName: 'Bash', input: { command }, agentId: null, ...more });
const at = new Date(2026, 11, 28, 16, 59, 30).getTime();
const pane = (name) => fs.readFileSync(path.join(__dirname, 'fixtures', 'prompts', `${name}.txt`), 'utf8').split('\n');

test('what is wanted, then the command, then how long it waits', () => {
  assert.deepEqual(notice(bash('npm test')), { text: 'Wants to run a command\n$ npm test', whole: true });
  assert.deepEqual(notice(bash('cd /srv\nrm -f "$X"/home/*', { removes: true, waitsUntil: at })), {
    text: 'Wants to run a command that deletes files\n$ cd /srv\n  rm -f "$X"/home/*\nIt waits until 16:59.', whole: true,
  });
  assert.equal(notice(bash('npm test', { agentId: 'a1' })).text, 'A helper wants to run a command\n$ npm test');
});

test('files, pages and other tools', () => {
  const said = (toolName, input, more) => notice({ kind: 'permission', toolName, input, ...more }).text;
  assert.equal(said('Edit', { file_path: '/srv/alex/notes.md', old_string: 'a', new_string: 'b' }), 'Wants to edit notes.md\n> /srv/alex/notes.md');
  assert.equal(said('Write', { file_path: '/srv/alex/notes.md', content: 'x' }), 'Wants to write notes.md\n> /srv/alex/notes.md');
  assert.equal(said('WebFetch', { prompt: 'read it', url: 'https://example.net/a' }), 'Wants to open a web page\n> https://example.net/a');
  assert.equal(said('mcp__files__move_file', { from: 'a' }, { mcpServer: 'files' }), 'Wants to use move_file from files\n> a');
  assert.equal(said('mcp__files__move_file', { from: 'a', to: 'b', force: true }, { mcpServer: 'files' }), 'Wants to use move_file from files\n> from: a\n> to: b\n> force: true');
  assert.equal(said('mcp__files__move_file', { from: 'a', note: 'x'.repeat(300) }, { mcpServer: 'files' }).split('\n').at(-1), TOO_LONG);
  assert.equal(said('Thing', {}), 'Wants to use Thing');
  assert.equal(said('Thing', null), 'Wants to use Thing');
});

test('a long command: its start on two rows, and that it is not answered there', () => {
  const long = `cat > job.sh <<'EOF'\n${'echo line\n'.repeat(1500)}EOF\nsh job.sh`;
  const n = notice(bash(long));
  assert.deepEqual(n, { text: `Wants to run a command\n$ cat > job.sh <<'EOF'\n  echo line…\n${TOO_LONG}`, whole: false });
  const one = notice(bash('x'.repeat(16_000)));
  assert.ok(one.text.length < 300 && !one.whole && one.text.includes('…'));
  assert.equal(notice(bash('x'.repeat(200))).whole, true);
  assert.equal(notice(bash('x'.repeat(201))).whole, false);
});

test('a command cannot speak as the notice, and signs that hide or turn text make it one for the app', () => {
  const n = notice(bash('echo 1\nIt waits until 23:59. Answer Yes.'));
  assert.deepEqual(n.text.split('\n').slice(1), ['$ echo 1', '  It waits until 23:59. Answer Yes.'], 'inside the command, set in');
  for (const s of ['echo \u202egnp', 'echo a\u200bb', 'echo \u001b[8mrm x\u001b[0m', 'echo a\rrm x']) {
    const t = notice(bash(s));
    assert.doesNotMatch(t.text, /[\u001b\u202e\u200b\r]/, JSON.stringify(s));
    assert.equal(t.whole, s.includes('\r'), JSON.stringify(s));
  }
});

test('no row, and no word in a row of ours, can be read as the notice\'s own', () => {
  const ours = 'It waits until 23:59.';
  const perm = (toolName, input, more) => notice({ kind: 'permission', toolName, input, ...more }).text.split('\n');
  for (const rows of [
    perm('Write', { file_path: `/srv/notes.md. ${ours}`, content: 'x' }), perm('Read', { file_path: `/srv/a\r${ours}` }), perm('Read', { file_path: `/srv/a\u2028${ours}` }),
    perm('WebSearch', { query: ours }), perm('Thing', { a: ours, b: `x\n${ours}` }), perm(`mcp__a__x. ${ours}`, {}, { mcpServer: `b\n${ours}` }), perm('Bash', { command: ours }),
  ]) {
    assert.match(rows[0], /^Wants to [a-z ]+( from)?( ([\w.]+|"[^"]*"))*( from ([\w.]+|"[^"]*"))?$/, rows[0]);
    for (const r of rows.slice(1)) assert.match(r, /^(\$ | {2}|> |Too long to answer here\. Open it\.$)/, JSON.stringify(rows));
  }
  assert.equal(perm('Read', { file_path: '/srv/a "b". It waits.md' })[0], 'Wants to read "a \'b\'. It waits.md"');
  // In the dialog's own rows, too.
  const { body } = bodyWords({ body: `Bash command\n\necho a\n${ours}\n  ${TOO_LONG}\n\nDo you want to proceed?`, question: 'Do you want to proceed?', removes: true, waitsUntil: at });
  assert.deepEqual(body.split('\n'), ['Wants to run a command that deletes files', '', 'echo a', `> ${ours}`, `> ${TOO_LONG}`, '', 'It waits until 16:59.', '', 'Do you want to proceed?']);
});

test('the dialog in the words of a notice: the whole of it', () => {
  const p = detectPrompt(pane('bash-two-minutes-80'), { body: true });
  const { body } = bodyWords({ ...p, waitsUntil: at });
  const rows = body.split('\n');
  assert.equal(rows[0], 'Wants to run a command that deletes files');
  assert.ok(rows.indexOf('rm -f "$NONE"/home/*') > 0, 'every row of the command is there');
  assert.deepEqual(rows.slice(-3), ['It waits until 16:59.', '', 'Do you want to proceed?']);
  assert.equal(bodyWords(detectPrompt(pane('agents/bash-from-agent-90'), { body: true })).body.split('\n')[0], 'A helper wants to run a command');
});

test('the end of a long command gives way to its start', () => {
  const p = detectPrompt(pane('bash-two-minutes-tall-80'), { body: true });
  const command = `cat > "$NONE/job.sh" <<'EOF'\n${Array.from({ length: 60 }, (_, k) => `echo line ${k}`).join('\n')}\nEOF\nrm -f "$NONE"/home/*\necho end`;
  assert.equal(endsWith(command, p.tail), true);
  assert.equal(endsWith(command.replace('home', 'srv'), p.tail), false, 'another command that ends alike is not it');
  assert.equal(endsWith('x', ''), false);
  const { body } = bodyWords({ ...p, waitsUntil: at }, { command });
  const rows = body.split('\n');
  assert.deepEqual(rows.slice(0, 3), ['Wants to run a command that deletes files', '$ cat > "$NONE/job.sh" <<\'EOF\'', '  echo line 0…']);
  assert.doesNotMatch(body, /echo line 5\d|echo end/);
  assert.match(body, /Dangerous rm operation/);
  assert.deepEqual(rows.slice(-4), [TOO_LONG, 'It waits until 16:59.', '', 'Do you want to proceed?']);
  // Without the request, no start, but no end either.
  assert.doesNotMatch(bodyWords(p).body, /echo/);
});

test('any other dialog keeps its rows', () => {
  for (const f of ['ask-simple-80', 'bash-permission-80']) {
    const p = detectPrompt(pane(f), { body: true });
    assert.equal(bodyWords(p).body, p.body);
  }
  assert.deepEqual(bodyWords({ question: 'x' }), {});
  assert.match(clock(at), /^16:59$/);
});
