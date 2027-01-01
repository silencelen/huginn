'use strict';
// Rows that Claude Code broke to fit its window (lib/drawn.js): which command they are, what can be read back of a path or a question, and
// the passwords in them (lib/secrets.js). As the real one draws them: fixtures/drawn-commands-2.1.355.json has its rows for 15 commands at
// several widths, `{command, wide, rows}`, captured on 2.1.355.
const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { columnsOf, rowsOf, sentenceOf, textOf, isDrawnAs, titleOf, answersFrom, bareAnswer } = require('../lib/drawn');
const { hideSecrets, HIDDEN } = require('../lib/secrets');

const DRAWN = JSON.parse(fs.readFileSync(path.join(__dirname, 'fixtures', 'drawn-commands-2.1.355.json'), 'utf8'));
/** The rows of `command` as they would stand in a dialog `wide` columns wide, behind their margin where they have one. */
const drawn = (command, wide) => {
  const lines = command.split('\n');
  const margin = lines.length > 1 || columnsOf(command) > Math.min(80, wide - 2);
  return lines.flatMap((l) => rowsOf(l, wide - (margin ? 4 : 2))).map((r) => (margin ? ` │ ${r}` : ` ${r}`).trimEnd());
};
const WIDTHS = Array.from({ length: 90 }, (_, k) => k + 30);

test('a command is known by its rows as Claude Code draws them, and is no other\'s', () => {
  assert.ok(DRAWN.length >= 70 && new Set(DRAWN.map((d) => d.command)).size >= 15, `${DRAWN.length} are there`);
  for (const { command, wide, rows } of DRAWN) {
    const says = `${JSON.stringify(command).slice(0, 60)} at ${wide}`;
    assert.equal(isDrawnAs(command, rows, wide).it, true, says);
    // One blank more or less between two words, two words in one, a line more, and other signs.
    const at = command.search(/\S \S/) + 1;
    for (const other of [`${command.slice(0, at)} ${command.slice(at)}`, command.slice(0, at) + command.slice(at + 1), `${command.trimEnd()}\necho more`, command.toUpperCase(), command.slice(0, -4)]) {
      assert.equal(isDrawnAs(other, rows, wide).it, false, `${says}, not ${JSON.stringify(other).slice(0, 60)}`);
    }
  }
});

test('a line break that is dropped, or put in, is another command wherever a window shows it', () => {
  const [remark, line] = ['# water the plum trees at the wall, and those behind the house', 'python3 -c "print(6 * 7)"'];
  for (const [two, one] of [[`${remark}\n${line}`, `${remark}${line}`], [`${remark}\n ${line}`, `${remark} ${line}`]]) {
    for (const wide of WIDTHS) {
      const [a, b] = [drawn(two, wide), drawn(one, wide)];
      assert.deepEqual([isDrawnAs(two, a, wide).it, isDrawnAs(one, b, wide).it], [true, true], `${wide} columns`);
      const alike = a.join('\n') === b.join('\n');
      assert.deepEqual([isDrawnAs(one, a, wide).it, isDrawnAs(two, b, wide).it], [alike, alike], `${wide} columns`);
      if (alike) for (const c of [one, two]) assert.equal(isDrawnAs(c, a, wide).sure, false, `${wide} columns: nobody can say which of them it is`);
    }
  }
  // It happens: this is why there is a `sure`.
  assert.ok(WIDTHS.some((w) => drawn(`${remark}\n ${line}`, w).join('\n') === drawn(`${remark} ${line}`, w).join('\n')));
});

test('it is sure where every line has a row of its own with room left', () => {
  const sure = (command, wide = 80) => isDrawnAs(command, drawn(command, wide), wide).sure;
  assert.deepEqual([sure('mkdir plums'), sure('echo one\necho two\necho three'), sure('git push --force origin main\nrm -rf dist')], [true, true, true]);
  assert.deepEqual([sure(`echo ${'plum '.repeat(20)}`.trim()), sure('mkdir plums', 12)], [false, false], 'one that goes on in a second row');
  // Blanks at the end of a row are not seen, and a dialog of an older version may have dropped them.
  assert.equal(drawn(`echo one${' '.repeat(68)} echo two`, 80).join('\n'), drawn('echo one\n echo two', 80).join('\n'));
  assert.deepEqual([sure('echo one\n echo two'), sure('echo one\n\necho two'), isDrawnAs('mkdir a\nmkdir b', [' mkdir a', ' mkdir b'], 80).sure], [false, false, false]);
});

test('it is sure of no command that is drawn like another one: all short ones, in a small window', () => {
  for (const room of [4, 5, 6]) {
    const by = new Map();
    let sures = 0;
    const all = (command) => {
      const rows = command.split('\n').flatMap((l) => rowsOf(l, room)).map((r) => ` │ ${r}`.trimEnd());
      if (rows.length > 1) {
        const { it, sure } = isDrawnAs(command, rows, room + 4);
        assert.equal(it, true, JSON.stringify(command));
        const g = by.get(rows.join('\n')) || by.set(rows.join('\n'), { sure: [], all: new Set() }).get(rows.join('\n'));
        // But for blanks at the ends of its lines.
        g.all.add(command.replace(/ +(?=\n|$)/g, ''));
        if (sure) { g.sure.push(command); sures++; }
      }
      if (command.length < 9) for (const sign of ['a', ' ', '\n']) all(command + sign);
    };
    all('a');
    const wrong = [...by.values()].filter((g) => g.sure.length && g.all.size > 1).map((g) => [...g.all]);
    assert.deepEqual([wrong.slice(0, 3), sures > 100], [[], true], `${room} columns: ${sures}`);
  }
});

test('a sign takes the columns that it is drawn with, and letters written in parts are one each', () => {
  for (const [sign, wide] of [['a', 1], ['é', 1], ['e\u0301', 1], ['漢', 2], ['한', 2], ['\u1112\u1161\u11ab', 2], ['✅', 2], ['✔', 1], ['✔\ufe0f', 2], ['🗑', 1], ['🗑\ufe0f', 2], ['1\ufe0f\u20e3', 2], ['👍🏽', 2],
    ['👨\u200d👩\u200d👧', 2], ['🇩🇪', 2], ['🇩🇪🇫🇷', 4], ['─', 1], ['→', 1], ['…', 1], ['ก็', 1], ['\u200b', 0]]) {
    assert.deepEqual([columnsOf(sign), columnsOf(`${sign}${sign} plum`)], [wide, 2 * wide + 5], [...sign].map((c) => c.codePointAt(0).toString(16)).join(' '));
  }
  // Drawn as one, and nobody knows then in how many it was written: it may be this command, and that is all.
  assert.deepEqual(isDrawnAs('echo \u1112\u1161\u11ab', [' echo 한'], 80), { it: true, sure: false });
  assert.deepEqual(isDrawnAs('echo 한', [' echo 한'], 80), { it: true, sure: true });
  assert.equal(isDrawnAs('echo \u1112\u1161\u11ab', [' echo 국'], 80).it, false);
});

test('where a sign may be wider in another window, nobody is sure that its row had room left', () => {
  const [room, two] = ['▲'.repeat(20), 'echo one'];     // counted as one column each; a font may give them two
  const wide = columnsOf(room) + two.length + 5;
  const as = (columns) => isDrawnAs(`${room}\n${two}`, [` │ ${room}`, ` │ ${two}`], columns);
  assert.deepEqual([as(wide), as(wide + 20)], [{ it: true, sure: false }, { it: true, sure: true }]);
});

test('a question of many rows takes no longer than its rows do', () => {
  const rows = (n) => Array.from({ length: n }, () => 'x'.repeat(198));
  for (const [what, f] of [['a sentence', (r) => sentenceOf(r, 198)], ['lines', (r) => textOf(r.map((l) => ` ${l}`), 200)]]) {
    assert.equal([f(rows(480))].flat().join('\n'), 'x'.repeat(480 * 198), `${what}: a word that goes over all of them`);
    const took = Math.min(...[1, 2, 3].map(() => { const t = process.hrtime.bigint(); f(rows(480)); return Number(process.hrtime.bigint() - t) / 1e6; }));
    assert.ok(took < 500, `${what}: ${took.toFixed(0)} ms (it was 1800, and is 3)`);
  }
});

test('a dialog without the margin of today: a row ends where it ends, and a blank more is another command', () => {
  const rows = [' rsync -a --delete /mnt/data/proj', ' ects/alpha/ /mnt/backup/projects/alpha/'];
  const one = 'rsync -a --delete /mnt/data/projects/alpha/ /mnt/backup/projects/alpha/';
  assert.deepEqual([isDrawnAs(one, rows, 40).it, isDrawnAs(one.replace('projects', 'proj ects'), rows, 40).it, isDrawnAs(one.replace(' --', '  --'), rows, 40).it], [true, false, false]);
  // Two short lines are no remark that goes on.
  assert.deepEqual([isDrawnAs('# look\n python3 x', [' # look', '  python3 x'], 60).it, isDrawnAs('# look python3 x', [' # look', '  python3 x'], 60).it], [true, false]);
});

test('two rows of a path are one where the second had no room, and else they are two', () => {
  const long = '/srv/orchard/clients/web/packages/design-system/src/components/navigation/all-that-is-there.txt';
  assert.deepEqual(textOf([` │ ${long.slice(0, 56)}`, ` │ ${long.slice(56)}`], 60), [long]);
  const first = 'git push --force origin main';
  assert.deepEqual(textOf([` ${first}`, ' rm -rf dist'], first.length + 2), [first, 'rm -rf dist'], 'a word that would have had room in a row of its own was not broken');
});

test('a question has a blank wherever it was broken, but for a word too wide for a row', () => {
  assert.equal(sentenceOf(['  Which trees shall be watered', '  first today?'], 29), 'Which trees shall be watered first today?');
  const wide = 'a-file-with-a-name-that-has-no-end-at-all.txt';
  assert.equal(sentenceOf(['Do you want to create', wide.slice(0, 24), `${wide.slice(24)}?`], 24), `Do you want to create ${wide}?`);
  // The blank before the first word of a row is not seen there, and takes its column all the same: the word is broken one sign earlier.
  assert.equal(sentenceOf(['Do you want to create', wide.slice(0, 23), `${wide.slice(23)}?`], 24), `Do you want to create ${wide}?`);
  assert.equal(sentenceOf(['Do you want to create', wide.slice(0, 22), `${wide.slice(22)}?`], 24), `Do you want to create ${wide.slice(0, 22)} ${wide.slice(22)}?`, 'with room left it is another word');
});

test('a title and who asks, one beside the other or each under itself', () => {
  const by = 'from the general-purpose agent';
  for (const [rows, high] of [
    [[` Bash command · ${by}`, ' Make a folder'], 1],
    [[' Bash command · from the general-purpose', '              agent', ' Make a folder'], 2],
    [[' Bash        · from the general-purpose', ' command     agent', ' Make a folder'], 2],
    [[' Bash      · from the', ' command   general-purpose agent', ' Make a folder'], 2],
    [[' Bash     · from the', ' command  general-purpose', '          agent', ' Make a folder'], 3],
  ]) assert.deepEqual(titleOf(rows), { title: 'Bash command', by, rows: high }, rows[0]);
  assert.deepEqual(titleOf([' Bash command', ' Make a folder']), { title: 'Bash command', by: null, rows: 1 });
});

test('the margin is none of the command, and a sign like it in a command stays', () => {
  assert.deepEqual(textOf([' │ echo one', ' │ echo two'], 80), ['echo one', 'echo two']);
  assert.deepEqual(textOf([' │ echo one'], 80), ['│ echo one'], 'one short row has no margin');
  assert.deepEqual(textOf([' │ echo one', ' echo two'], 80), ['│ echo one', 'echo two']);
});

test('where the answers begin', () => {
  assert.equal(answersFrom([' Do you want to proceed?', ' ❯ 1. Yes', '   2. No']), 1);
  assert.equal(answersFrom([' Do you want to proceed?', ' ❯ No', '   Yes', '', ' tab to amend']), 1);
  assert.equal(answersFrom([' 1. one', ' ❯ No', ' ❯ Yes']), 0, 'two carets are no pair of answers');
  assert.equal(answersFrom(['nothing', 'here']), -1);
  const high = (...rows) => (bareAnswer(rows, 0) || {}).high || 0;
  assert.deepEqual([' ❯ No', '   Yes', '❯ No', '   Yes, and more'].map((r) => high(r)), [1, 1, 0, 0]);
  // The longer No, as a window of 34 to 45 columns breaks it: with a blank at the end of its first row.
  const no = [' ❯ No, and tell Claude what to do ', '   differently'];
  assert.deepEqual(bareAnswer(no, 0), { row: ' ❯ No, and tell Claude what to do differently', high: 2 });
  assert.equal(answersFrom([' Do you want to allow Claude to fetch this', ' content?', ...no, '   Yes', '', ' enter to confirm']), 2);
  assert.equal(answersFrom([' content?', '   No, and tell Claude what to do', '   differently', ' ❯ Yes']), 1);
  for (const rows of [[no[0], ' differently'], [no[0], '   otherwise'], [no[0]], [' ❯ No,', '   Yes'], ['   differently', '   Yes']]) assert.equal(high(...rows), 0, rows.join('|'));
});

test('a password in the row after a backslash is one', () => {
  assert.equal(hideSecrets('curl \\\n  -u alex:plumtree99 \\\n  https://example.net'), `curl \\\n  -u alex:${HIDDEN} \\\n  https://example.net`);
  assert.equal(hideSecrets('mysql --password \\\n  plumtree99 orchard'), `mysql --password \\\n  ${HIDDEN} orchard`);
  for (const plain of ['git add \\\n  one.txt \\\n  two.txt', 'echo a\\\nb', 'echo \u205f \\\n x']) assert.equal(hideSecrets(plain), plain, 'without one it is the very same text');
});
