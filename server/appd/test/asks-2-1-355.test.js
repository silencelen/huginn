'use strict';
// The questions of Claude Code 2.1.355 as it draws them at several widths (fixtures/prompts/asks-2.1.355, captured with their colours): what
// a notice, the row in the list and an answer make of them. In a narrow window it breaks the rows of a command, of a question and of an
// answer, puts a margin beside some of them, counts in the title how many wait, and says under a command why it asks.
const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { detectPrompt, promptFingerprint } = require('../lib/pane');
const permhook = require('../lib/permhook');
const { paneNotice, paneLine, noticeOf, publicQuestion } = require('../lib/questions');
const { TOO_LONG, SECRET, NOTE_SECRET, UNSAID } = require('../lib/askwords');
const { rowsOf } = require('../lib/drawn');
const { hideInNotice } = require('../lib/secrets');

const DIR = path.join(__dirname, 'fixtures', 'prompts', 'asks-2.1.355');
const FILES = fs.readdirSync(DIR).map((f) => f.replace(/\.txt$/, ''));
const coloured = (name) => fs.readFileSync(path.join(DIR, `${name}.txt`), 'utf8').replace(/\n$/, '').split('\n');
const drawn = (name) => coloured(name).map((l) => l.replace(/\u001b\[[0-9;]*m/g, '').trimEnd());
const read = (lines) => detectPrompt(lines, { body: true });
const noticed = (name, requests = []) => { const lines = drawn(name); return paneNotice(read(lines), lines, requests); };
const row = (name) => { const lines = drawn(name); return paneLine(detectPrompt(lines), lines); };
const labels = (list) => list.map((o) => o.label);
/** What tells it from the next question, whatever the width. */
const shown = (name) => detectPrompt(drawn(name), { shown: true }).shown;
/** Is the dialog of [name] that of the request for [command]? */
const isFor = (name, command) => { const lines = drawn(name); return permhook.matchesPrompt({ tool: 'Bash', input: { command } }, read(lines), permhook.dialogRegion(lines)); };

const COMMANDS = {
  'bash-over-80': 'echo the plum trees at the wall and the apple trees behind it are watered > /srv/none/a',
  'bash-long-word': 'echo tar -czf /srv/orchard/clients/web/packages/design-system/src/components/navigation/all-that-is-in-the-orchard-today.tar.gz --exclude=node_modules src test docs > /srv/none/a',
  'bash-thai': 'echo git commit -m "แก้ไขหน้าเข้าสู่ระบบให้ทำงานได้ถูกต้องเมื่อผู้ใช้ลืมรหัสผ่านและต้องการตั้งใหม่"\necho git log > /srv/none/a',
  'bash-password': 'echo curl --silent --show-error --fail --location --retry 3 --max-time 30 --output /srv/orchard/trees.json -u alex:plumtree99 https://example.net/trees.json > /srv/none/a',
  'bash-helper': 'mkdir plums',
  'bash-helper-1-of-2': 'mkdir plums',
  'bash-auto-mode': 'python3 -c "print(6 * 7)"',
};
const kind = (name) => name.replace(/-\d+$/, '');
const of = (k) => FILES.filter((f) => kind(f) === k);
/** A dialog about a command, `wide` columns wide: `rows` of it, what is said over its question, and its answers. */
const box = (wide, title, rows, asks, answers, over = []) => ['─'.repeat(wide), ` ${title}`, ...over, '╌'.repeat(wide), ...rows, '╌'.repeat(wide), ...asks,
  ...answers.map((a, k) => ` ${k ? ' ' : '❯'} ${k + 1}. ${a}`), '', ' esc to cancel'];
const bash = (command, rows = [` ${command}`], { wide = 80, answers = ['Yes', 'No'] } = {}) => {
  const lines = box(wide, 'Bash command', rows, [' Do you want to proceed?'], answers);
  return { ...read(lines), lines };
};
const FLAG = "Auto mode can't check actions in this session, so this one needs your approval";

test('each is the same question with its colours and without', () => {
  assert.ok(FILES.length >= 29, `${FILES.length} are there`);
  for (const name of FILES) {
    const [with_, without] = [detectPrompt(coloured(name), { body: true }), read(drawn(name))];
    if (name.startsWith('auto-mode-explains')) { assert.deepEqual([with_, without], [null, null], 'it asks nothing'); continue; }
    assert.ok(without, name);
    assert.deepEqual([promptFingerprint(with_), labels(with_.options), with_.note, with_.place], [promptFingerprint(without), labels(without.options), without.note, without.place], name);
  }
});

test('a command is that of its request, wherever its rows were broken, and no other\'s', () => {
  for (const [k, command] of Object.entries(COMMANDS)) {
    for (const name of of(k)) {
      assert.ok(isFor(name, command), `${name}: its own`);
      for (const [other, words] of Object.entries(COMMANDS)) if (words !== command) assert.ok(!isFor(name, words), `${name}: not that of ${other}`);
      assert.ok(!isFor(name, `${command} `.replace(' ', '  ')), `${name}: nor with a blank more in it`);
      if (k === 'bash-password') continue;
      // In the rows in which it is drawn, whether they are one line or two; with its request beside it, where that is the only one it can be, in that one's.
      const [head, said] = noticed(name).text.split(/\n\$ /);
      const rows = said.split('\n').slice(0, permhook.dialogCommandBlock(permhook.dialogRegion(drawn(name))).split('\n').length);
      assert.equal(rows.join('').replace(/\s/g, ''), command.replace(/\s/g, ''), `${name}: ${said}`);
      for (const r of rows) assert.ok(drawn(name).some((l) => l.endsWith(r.trim())), `${name}: ${r}`);
      assert.equal(head, k.startsWith('bash-helper') ? 'A helper wants to run a command' : 'Wants to run a command');
      assert.equal(row(name), `${head}: ${command.replace(/\n/g, ' ⏎ ')}`);
    }
  }
});

test('a password that goes over the end of a row is hidden, and nobody answers that from a notice', () => {
  for (const name of of('bash-password')) {
    const said = noticed(name);
    assert.ok(said.text.includes('-u alex:••• https://example.net/trees.json > /srv/none/a') && said.text.endsWith(SECRET), said.text);
    assert.deepEqual([said.whole, said.options], [false, []]);
    for (const words of [said.text, row(name)]) assert.ok(!/plumtree|tree99/.test(words), `${name}: ${words}`);
  }
});

test('the beginning of an answer is no answer, and the others keep their numbers', () => {
  assert.deepEqual(noticed('bash-helper-46').options, [{ number: 1, label: 'Yes' }, { number: 4, label: 'No' }]);
  assert.deepEqual(noticed('bash-helper-80').options.map((o) => o.number), [1, 2, 3, 4]);
  for (const name of [...of('write-outside'), 'edit-80']) assert.deepEqual(noticed(name).options, [{ number: 1, label: 'Yes' }, { number: 3, label: 'No' }], name);
});

/** The dialog of [name] with [count] in the corner of its title, or with none. */
const counted = (name, count) => drawn(name).map((l) => l.replace(/^( Bash command · from the general-purpose agent)(.*)$/, (_, t, rest) => (count ? `${t}${' '.repeat(Math.max(2, t.length + rest.length - t.length - count.length))}${count}` : t)));
test('how many wait is no part of a question, and its place in the line is', () => {
  const name = 'bash-helper-1-of-2-80';
  const [alone, first, more, second] = [null, '1 of 2', '1 of 12', '2 of 12'].map((c) => detectPrompt(counted(name, c), { shown: true }));
  assert.deepEqual([alone, first, more, second].map((p) => [p.place, p.line.place, p.line.counted]), [[undefined, 1, false], [undefined, 1, true], [undefined, 1, true], [2, 2, true]]);
  assert.deepEqual([first, more].map(promptFingerprint), [promptFingerprint(alone), promptFingerprint(alone)], 'one more has come to wait');
  assert.notEqual(promptFingerprint(second), promptFingerprint(first), 'the next one, however like it');
  assert.deepEqual(new Set([alone, first, more, second].map((p) => p.shown)).size, 1, 'they look the same');
  assert.equal(promptFingerprint(second), promptFingerprint(detectPrompt(counted(name, '2 of 3'))));
  // A window too narrow for the count does not say it, and that is not the first place.
  assert.deepEqual(detectPrompt(drawn('bash-helper-1-of-2-46'), { shown: true }).line, { place: null, counted: false });
  assert.ok(shown('bash-helper-1-of-2-46') && shown('bash-helper-1-of-2-46') === shown(name), 'and is the same question');
  // Words of the command are none of it.
  const said = bash('echo 7 of 9', [' echo a        2 of 3']);
  assert.deepEqual([said.place, detectPrompt(said.lines, { shown: true }).line], [undefined, { place: 1, counted: false }]);
});

test('a question whose first answer is the No, in auto mode: the answers by their names, and why it is asked', () => {
  for (const name of of('bash-auto-mode')) {
    const p = read(drawn(name));
    assert.deepEqual([p.unnumbered, p.options.map((o) => [o.number, o.label, o.selected])], [true, [[1, 'No', true], [2, 'Yes', false]]], name);
    assert.equal(p.note, FLAG);
    assert.deepEqual(noticed(name), { text: `Wants to run a command\n$ ${COMMANDS['bash-auto-mode']}\n${FLAG}`, whole: true, options: [{ number: 1, label: 'No' }, { number: 2, label: 'Yes' }] });
    assert.ok(permhook.permits(p));
    // The request it is, where its hook is known: the same words.
    const request = { kind: 'permission', toolName: 'Bash', input: { command: COMMANDS['bash-auto-mode'] } };
    assert.deepEqual([noticeOf({ ...request, note: p.note }).text, noticed(name, [{ ...request, tool: 'Bash' }]).text], [noticed(name).text, noticed(name).text]);
  }
  assert.deepEqual([...new Set(of('bash-auto-mode').map(shown))].map((d) => typeof d), ['string'], 'at every width it is the same question');
});

test('what it says of why it asks has room, or nobody answers it there', () => {
  const lines = drawn('bash-auto-mode-80');
  const at = lines.findLastIndex((l) => l.includes(FLAG.slice(0, 30)));
  const end = lines.findIndex((l, i) => i > at && !l.trim());
  const with_ = (...rows) => { const all = [...lines.slice(0, at), ...rows, ...lines.slice(end)]; return paneNotice(read(all), all); };
  const flagged = with_(" │ Claude's automatic safety check flagged this action, so it hasn't run. Allow", ' │  it only if you asked Claude to do this.');
  assert.ok(flagged.text.endsWith("\nClaude's automatic safety check flagged this action, so it hasn't run. Allow it only if you asked Claude to do this.") && flagged.whole, flagged.text);
  const long = with_(...Array.from({ length: 8 }, (_, i) => ` │ ${i} and this is one more thing of which somebody has to know before they do it`));
  assert.deepEqual([long.whole, long.options], [false, []]);
  assert.ok(long.text.endsWith(TOO_LONG), long.text);
});

test('a file: the question names it, and its folder is said where that is another', () => {
  for (const name of of('write-outside')) assert.deepEqual([noticed(name).text, noticed(name).whole, row(name)], ['Do you want to create other.txt?\n> ../elsewhere/other.txt', true, 'Do you want to create other.txt?'], name);
  assert.deepEqual([noticed('edit-80').text, noticed('edit-80').whole], ['Do you want to make this edit to notes.txt?', true]);
  // Forty rows in a low window: where it is written to is out of sight.
  assert.deepEqual(noticed('write-tall-80'), { text: `Do you want to create long.txt?\n${UNSAID}`, whole: false, options: [] });
});

test('what only the dialog knows how to say has no answers in a notice', () => {
  assert.deepEqual(noticed('read-outside-80'), { text: `Do you want to proceed?\n${UNSAID}`, whole: false, options: [] });
});

test('a page of the web: the notice and the row say which one', () => {
  assert.deepEqual(noticed('fetch-80'), { text: 'Wants to open a web page\n> https://example.net/trees.json', whole: false, options: [] });
  assert.equal(row('fetch-80'), 'Wants to open a web page: https://example.net/trees.json');
});

test('a page of the web in auto mode, whose No comes first and has more words: it is a question with two answers', () => {
  const why = "Auto mode can't check actions in this session, so this one needs your approval";
  for (const name of [...of('fetch-auto-mode'), ...of('fetch-auto-mode-helper')]) {
    const lines = drawn(name); const p = read(lines); const who = /helper/.test(name) ? 'A helper wants to' : 'Wants to';
    assert.deepEqual([p.question, p.unnumbered, p.note, labels(p.options), p.options.map((o) => o.selected)],
      ['Do you want to allow Claude to fetch this content?', true, why, ['No, and tell Claude what to do differently', 'Yes'], [true, false]], name);
    assert.ok(permhook.wantsLeave(p) && !permhook.permits(p), name);
    assert.deepEqual(noticed(name), { text: `${who} open a web page\n> https://example.com/trees\n${why}`, whole: false, options: [] }, name);
    assert.equal(row(name), `${who} open a web page: https://example.com/trees`, name);
    // The caret on the other answer, as when somebody chooses: the same question.
    const other = lines.map((l) => l.replace('❯ No, and', '  No, and').replace(/^ {3}Yes$/, ' ❯ Yes'));
    assert.deepEqual([detectPrompt(other, { shown: true }).shown, read(other).options[1].selected], [shown(name), true], name);
  }
  assert.equal(new Set(of('fetch-auto-mode').map(shown)).size, 1, 'at every width it is the same question');
});

test('a page whose address fits a row, but not behind its label, and stands in the next one', () => {
  const why = "Auto mode can't check actions in this session, so this one needs your approval";
  for (const [name, url] of [['fetch-address-alone-46', 'https://example.net/orchard/trees/all.json'], ['fetch-address-alone-80', `https://example.net/orchard/${'a'.repeat(40)}/all.json`]]) {
    assert.ok(drawn(name).includes(' url:'), name);
    assert.deepEqual([noticed(name).text, row(name)], [`Wants to open a web page\n> ${url}\n${why}`, `Wants to open a web page: ${url}`], name);
  }
});

test('of a page of the web whose address is not to be made out nothing is said but that', () => {
  const at = (...block) => { const wide = 60; const lines = ['─'.repeat(wide), ' Fetch', ' Claude wants to fetch content from example.net', '', '╌'.repeat(wide), ...block, '╌'.repeat(wide), '', ' Do you want to allow Claude to fetch this content?',
    ' ❯ No, and tell Claude what to do differently', '   Yes', '', ' enter to confirm · esc to cancel']; return paneNotice(read(lines), lines).text; };
  const long = `https://example.net/${'trees/'.repeat(14)}all.json`;
  assert.equal(at(` url: ${long.slice(0, 53)}`, ` ${long.slice(53)}`, ' prompt: Which trees are there?'), `Wants to open a web page\n> ${long}`, 'an address in two rows is one');
  assert.equal(at(' url: https://example.net/trees', ' prompt:', ` ${long.slice(0, 50)}`, ' is the old one'), 'Wants to open a web page\n> https://example.net/trees', 'and what is looked for may begin in the next row');
  assert.match(at(' url: https://alex:plumtree99@example.net/trees', ' prompt: Which trees are there?'), /^Wants to open a web page\n> https:\/\/[^\n]*\n/);
  assert.doesNotMatch(at(' url: https://alex:plumtree99@example.net/trees', ' prompt: Which trees are there?'), /plumtree99/);
  for (const block of [[' url: https://example.net/a b', ' prompt: Which?'], [' url: https://example.net/trees'], [' prompt: Which?'], [' url: ', ' prompt: Which?'], [' see: https://example.net', ' prompt: Which?']]) {
    assert.equal(at(...block), `Do you want to allow Claude to fetch this content?\n${UNSAID}`, block.join('|'));
  }
});

const TREES = 'Which trees shall be watered first today, the old ones at the wall or the young ones behind the house?';
test('its own question in its new form: every word of it, its answers, and none of its own rows', () => {
  for (const name of of('ask-one')) assert.deepEqual(noticed(name), { text: TREES, whole: true, options: [{ number: 1, label: 'Plum' }, { number: 2, label: 'Apple' }] }, name);
  for (const name of [...of('ask-two'), ...of('ask-many')]) assert.deepEqual(noticed(name), { text: TREES, whole: true, options: [] }, `${name}: one tap is no answer to it`);
  for (const name of ['ask-one', 'ask-two', 'ask-many'].flatMap(of)) assert.equal(row(name), TREES);
  assert.deepEqual([...new Set(of('ask-one').map(shown))].map((d) => typeof d), ['string'], 'at every width it is the same question');
});

test('a question that has a Yes and a No is no permission, whatever waits beside it', () => {
  const waits = [{ tool: 'Bash', input: { command: 'mkdir plums' } }];
  const said = { text: 'Shall the plum trees be watered tonight?', whole: true, options: [{ number: 1, label: 'Yes' }, { number: 2, label: 'No' }] };
  assert.deepEqual([noticed('ask-yes-no-80'), noticed('ask-yes-no-80', waits)], [said, said]);
  assert.ok(!isFor('ask-yes-no-80', 'mkdir plums'));
  // The other way round: the dialog that stands there is named, not the request that waits behind it.
  assert.equal(noticed('bash-over-80-100', waits).text, `Wants to run a command\n$ ${COMMANDS['bash-over-80']}`);
});

test('a plan has its two answers, and none that only opens a box', () => {
  for (const name of of('plan-approval')) {
    assert.deepEqual(noticed(name), { text: 'The plan is ready. Approve it to go on.', whole: true, options: [{ number: 1, label: 'Yes, and use auto mode' }, { number: 2, label: 'Yes, manually approve edits' }] }, name);
  }
});

test('a folder and a file may be called like the words of a plan, and a question may ask with them', () => {
  const plan = { text: 'The plan is ready. Approve it to go on.', line: 'The plan is ready. Approve it to go on.' };
  const told = (lines) => { const p = read(lines); return { text: paneNotice(p, lines).text, line: paneLine(p, lines) }; };
  for (const lines of [
    bash('ls', [' ls'], { answers: ['Yes', 'Yes, and always allow access to keep planning/ from this project', 'No'] }).lines,
    bash('ls', [' ls'], { answers: ['Yes', "Yes, and don't ask again for: tell claude what to change", 'No'] }).lines,
    box(80, 'Create file', ['  1 echo plums'], [' Do you want to create ready to code.sh?'], ['Yes', 'No'], [' ready to code.sh']),
    ['─'.repeat(80), ' Ask · Code', '', '   Ready to code?', '', ' ❯ 1. Yes', '   2. No', '   3. Type something else', '', ' esc to cancel'],
    ['─'.repeat(80), ' Ask · Code', '', '   What now?', '', ' ❯ 1. Yes', '   2. Keep planning', '   3. Type something else', '', ' esc to cancel'],
  ]) for (const words of Object.values(told(lines))) assert.ok(!words.includes('plan is ready'), `${lines[1]}: ${words}`);
  for (const [asks, ...answers] of [['Exit plan mode?', 'Yes, and switch to default (ask each time) for this session', 'No'], ['Ready to code?', 'Yes', 'No, keep planning']]) {
    assert.deepEqual(told(['─'.repeat(80), ` ${asks}`, '', ...answers.map((a, k) => ` ${k ? ' ' : '❯'} ${k + 1}. ${a}`), '', ' esc to cancel']), plan, asks);
  }
});

test('a remark and a command under it are two rows of a notice, however full the first one is', () => {
  const wide = 60;
  const remark = '# look at the trees at the wall and those behind the ho';
  assert.equal(remark.length, wide - 5);
  const p = bash('', [` │ ${remark}`, ' │  python3 -c "print(6 * 7)"'], { wide });
  assert.deepEqual(paneNotice(p, p.lines), { text: `Wants to run a command\n$ ${remark}\n   python3 -c "print(6 * 7)"`, whole: true, options: [{ number: 1, label: 'Yes' }, { number: 2, label: 'No' }] });
  // A request that is the one remark is drawn just so: nothing is said in its words, and nobody's answer goes to it.
  const [one, two] = [`${remark} python3 -c "print(6 * 7)"`, `${remark}\n python3 -c "print(6 * 7)"`].map((command, k) => ({ id: String(k), tool: 'Bash', input: { command } }));
  const region = permhook.dialogRegion(p.lines);
  for (const r of [one, two]) {
    assert.deepEqual([permhook.matchesPrompt(r, p, region), permhook.matchesPrompt(r, p, region, { sure: true }), permhook.pickRequest([r], p, region, { sure: true })], [true, false, null]);
    assert.equal(paneNotice(p, p.lines, [r]).text, paneNotice(p, p.lines).text);
  }
  // One whose rows can be nothing else is.
  const plain = bash('', [' │ # look at the trees', ' │ python3 -c "print(6 * 7)"'], { wide });
  const its = { id: '3', tool: 'Bash', input: { command: '# look at the trees\npython3 -c "print(6 * 7)"' } };
  assert.equal(permhook.pickRequest([its], plain, permhook.dialogRegion(plain.lines), { sure: true }), its);
  assert.equal(permhook.matchesPrompt({ ...its, input: { command: its.input.command.replace('\n', '') } }, plain, permhook.dialogRegion(plain.lines)), false);
});

test('a question in a narrow window is asked to its end, and its answers are all there or none', () => {
  const at = (wide, asks, answers) => { const lines = ['─'.repeat(wide), ' Fetch', '', '   https://example.net/trees.json', '   Claude wants to fetch content from example.net', '', ...asks, ...answers, '', ' esc to cancel']; return [read(lines), lines]; };
  const [p, lines] = at(46, [' Do you want to allow Claude to fetch this', ' content?'], [' ❯ 1. Yes', "   2. Yes, and don't ask again for", '      example.net', '   3. No, and tell Claude what to do', '      differently (esc)']);
  assert.equal(p.question, 'Do you want to allow Claude to fetch this content?');
  assert.ok(p.body.split('\n').includes(p.question), p.body);
  assert.deepEqual(paneNotice(p, lines), { text: `Do you want to allow Claude to fetch this content?\n${UNSAID}`, whole: false, options: [] });
  // A row that had room for the next word is another sentence.
  assert.equal(at(46, [' Claude wants to look at a page.', ' Is that all right?'], [' ❯ 1. Yes', '   2. No'])[0].question, 'Is that all right?');
  // A menu of which one answer goes on under itself.
  const menu = ['─'.repeat(60), ' Exiting worktree session', '', ' You have 2 uncommitted files. These will be lost if you', ' remove the worktree.', '',
    ' ❯ 1. Keep worktree  Stays at /srv/orchard/.claude/worktrees', '      /plums', '   2. Remove worktree  All changes will be lost.', '', ' enter to select · esc to cancel'];
  const told = paneNotice(read(menu), menu);
  assert.deepEqual([told.whole, told.options, told.text.endsWith(TOO_LONG)], [false, [], true], told.text);
});

test('a permission without numbers that is taller than its window is one, and nobody answers it unseen', () => {
  const lines = drawn('bash-auto-mode-80');
  const rule = lines.findIndex((l, k) => k > lines.findIndex((r) => /^╌/.test(r)) && /^╌/.test(l));
  for (const low of [drawn('bash-auto-mode-tall-80x24'), lines.slice(rule - 1)]) {
    const p = read(low);
    assert.deepEqual([p.question, p.options.map((o) => o.label), p.unnumbered, p.bodyCut, p.note], ['Do you want to proceed?', ['No', 'Yes'], true, true, undefined]);
    const told = paneNotice(p, low);
    assert.deepEqual([told.whole, told.options], [false, []], told.text);
  }
  assert.equal(detectPrompt(lines.slice(rule + 1)), null, 'without a rule in sight nobody knows what it is');
});

test('somebody\'s list of things to do is no part of a dialog under it', () => {
  const p = bash('mkdir plums');
  const lines = ['● This is left:', '  ☐ Walk along the wall', '  ☐ Water the plum trees', '  ☒ Count them', '', ...p.lines];
  const with_ = read(lines);
  assert.deepEqual([with_.headers, promptFingerprint(with_), paneNotice(with_, lines).options], [undefined, promptFingerprint(p), [{ number: 1, label: 'Yes' }, { number: 2, label: 'No' }]]);
  const asked = ['─'.repeat(80), ' ☐ Trees', '', 'Which trees?', '', '❯ 1. Plum', '  2. Apple', '  3. Type something.', '─'.repeat(80), '  4. Chat about this', '', 'Enter to select · Esc to cancel'];
  assert.deepEqual([...lines.slice(0, 5), ...asked].length && read([...lines.slice(0, 5), ...asked]).headers, [{ label: 'Trees', checked: false }]);
});

test('a question that has "Submit answers" for its first answer is not the page that ends several parts', () => {
  const asks = (title, ...answers) => detectPrompt(['─'.repeat(80), ` ${title}`, '', '   What shall be done with the form?', '', ...answers.map((a, k) => ` ${k ? ' ' : '❯'} ${k + 1}. ${a}`), '', ' esc to cancel']).question;
  const REVIEW = 'Ready to submit your answers?';
  assert.deepEqual([asks('Ask · Form', 'Submit answers', 'Cancel'), asks('Ask  Form   Time   Submit', 'Submit answers', 'Wait', 'Type something else'), asks('Ask  Form ✔   Time ✔   Submit', 'Submit answers', 'Cancel')],
    ['What shall be done with the form?', 'What shall be done with the form?', REVIEW]);
});

test('a password that a remark of Claude Code\'s, or a question of the model\'s own, has broken into two rows is hidden in the notice and in the row of its session', () => {
  const password = 'plumtree99-orchard';
  const says = `The trees at the wall want curl -u alex:${password} https://example.net/trees/at/the/wall/plum/all-of-them.json?day=first`;
  let broken = 0;
  for (let wide = 40; wide <= 110; wide++) {
    const line = '─'.repeat(wide);
    const dash = '╌'.repeat(wide);
    const remark = [line, ' Bash command', dash, ' python3 sync.py', dash, ...rowsOf(says, wide - 4).map((r) => ` │ ${r.trimStart()}`), '', ' Do you want to proceed?', ' ❯ 1. Yes', '   2. No', '', ' esc to cancel'];
    const own = [line, ' ☐ Trees', '', ...rowsOf(`${says} ?`, wide - 2).map((r) => ` ${r.trimStart()}`), '', '❯ 1. Yes', '     Run it', '  2. No', '     Leave it', '  3. Type something else', '', ' enter to select'];
    for (const [what, lines] of [['a remark', remark], ['a question', own]]) {
      const p = detectPrompt(lines, { body: true });
      const said = [hideInNotice({ text: paneNotice(p, lines).text }).text, paneLine(detectPrompt(lines), lines)].map((t) => t.replace(/\s+/g, ''));
      for (const t of said) assert.ok(![...Array(password.length - 5).keys()].some((k) => t.includes(password.slice(k, k + 6))), `${what} at ${wide}: ${t}`);
      broken += said[0].includes(SECRET.replace(/\s+/g, ''));
      // On the card in an app: in words that something is hidden, or all of it.
      if (what === 'a remark') assert.ok([NOTE_SECRET, says].includes(publicQuestion({ note: p.note }).note), `${wide}: ${p.note}`);
    }
  }
  assert.ok(broken > 20, `${broken} of them were left out for that`);
});

test('what a tall dialog says of its command is read however many rows that has', () => {
  for (const n of [20, 58, 70, 300]) {
    const command = ['rm -rf "$(cat where.txt)"/*', ...Array.from({ length: n }, (_, k) => `echo plum ${k}`)].join('\n');
    const lines = ['● Done.', '', '─'.repeat(80), ' Bash command', '╌'.repeat(80), ...command.split('\n').map((l) => ` │ ${l}`), '╌'.repeat(80), ' Dangerous rm operation detected: the target is the output of a command', '',
      ' Do you want to proceed?', ' ❯ 1. Yes', '   2. No', '', ' esc to cancel'];
    const p = detectPrompt(lines, { body: true });
    assert.ok(permhook.matchesPrompt({ tool: 'Bash', input: { command } }, p, permhook.dialogRegion(lines), { sure: true }), `${n} rows`);
    assert.match(paneNotice(p, lines).text, /^Wants to run a command that deletes files\n\$ rm -rf/, `${n} rows`);
  }
});

test('a warning is said of a command though its signs are drawn in another way than we know, and never of another', () => {
  const region = ['─'.repeat(46), ' Bash command', '╌'.repeat(46), ' │ rm -rf "$HOME"/trees/* # ◐ all of those at the', ' │  wall ◐ and be<U+200B>hind it', '╌'.repeat(46), ' Do you want to proceed?', ' ❯ 1. Yes', '   2. No'].join('\n');
  assert.equal(permhook.mayShow(region, 'rm -rf "$HOME"/trees/* # ◐ all of those at the wall ◐ and be\u200bhind it'), true);
  assert.equal(permhook.mayShow(region, 'rm -rf "$HOME"/trees/* # ◐◐ all of those at the wall and behind it'), true, 'for a warning that will do');
  for (const other of ['rm -rf "$HOME"/trees/*', 'echo wall', '', null, '# ◐']) assert.equal(permhook.mayShow(region, other), false, String(other));
  assert.equal(permhook.mayShow('no dialog', 'no dialog'), false);
});

test('a request is not answered by the dialog of a helper that asked for the very same and was handed back', () => {
  const lines = drawn('bash-helper-80');
  const [region, p] = [permhook.dialogRegion(lines), detectPrompt(lines)];
  const command = permhook.dialogCommandBlock(region).trim();
  const [own, same, other] = [command, command, 'mkdir figs'].map((c, k) => ({ id: `r${k}`, tool: 'Bash', input: { command: c } }));
  const pick = (back) => permhook.pickRequest([own], p, region, { sure: true, back });
  assert.deepEqual([pick([]), pick(undefined), pick([other]), pick([same]), pick([other, same])], [own, own, own, null, null]);
});

test('a password in a question of the model\'s own is hidden though its dialog has broken it, and nobody answers that from a notice', () => {
  const token = 'eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJwbHVtLXRyZWUifQ.c2lnbmF0dXJlLW9mLXRoZS1wbHVtLXRyZWU';
  const ask = (rows) => ['─'.repeat(60), ' Ask · Key', '', ...rows.map((r) => `   ${r}`), '', ' ❯ 1. Yes', '   2. No', '   3. Type something else', '', ' esc to cancel'];
  const words = `Shall I use ${token} for it?`;
  // Broken at the edge, as it is drawn; and where a remark of ours would not look for the rest.
  for (const cut of [40, 44, 50]) {
    const lines = ask(['Shall I use', token.slice(0, cut), `${token.slice(cut)} for it?`]);
    const said = paneNotice(read(lines), lines);
    assert.deepEqual([said.whole, said.options], [false, []], said.text);
    assert.ok(!token.match(/.{12}/g).some((part) => said.text.includes(part)), said.text);
  }
  const plain = ask(['Shall I water the plum trees at the wall, and', 'those behind the house?']);
  assert.equal(paneNotice(read(plain), plain).whole, true);
  assert.ok(words.length > 60);
});
