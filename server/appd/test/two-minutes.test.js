'use strict';
// Claude Code takes some permission questions back by itself after two minutes: a row over the question counts down. The countdown
// is a clock, not a part of what is asked, and it is the one place that says how long the question waits.

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { detectPrompt, promptFingerprint } = require('../lib/pane');

const pane = (name) => fs.readFileSync(path.join(__dirname, 'fixtures', 'prompts', `${name}.txt`), 'utf8').split('\n');
const at = (name, clock) => pane(name).map((r) => r.replace('in 1:56,', `in ${clock},`));
const without = (name) => {
  const rows = pane(name);
  const from = rows.findIndex((r) => /^ ⚠ Claude Code/.test(r));
  let to = from;
  while (rows[to].trim()) to++;
  return [...rows.slice(0, from), ...rows.slice(to)];
};
const SHOTS = ['bash-two-minutes-80', 'bash-two-minutes-46', 'bash-two-minutes-tall-80'];

test('the countdown does not make another question of it every second', () => {
  for (const shot of SHOTS) {
    const seen = ['1:56', '1:55', '1:00', '0:09', '0:00'].map((c) => promptFingerprint(detectPrompt(at(shot, c))));
    assert.equal(new Set(seen).size, 1, shot);
    // A key in the terminal ends the countdown and leaves the question.
    assert.equal(promptFingerprint(detectPrompt(without(shot))), seen[0], `${shot}, countdown gone`);
  }
});

test('how long it still waits is read off that row, and only there', () => {
  for (const shot of SHOTS) {
    assert.equal(detectPrompt(at(shot, '1:56')).waitsMs, 116_000, shot);
    assert.equal(detectPrompt(at(shot, '0:03')).waitsMs, 3_000, shot);
    assert.equal('waitsMs' in detectPrompt(without(shot)), false, shot);
  }
  assert.equal('waitsMs' in detectPrompt(pane('bash-permission-80')), false);
});

test('a command that prints the countdown is not believed, and stays in the identity', () => {
  const line = '⚠ Claude Code will automatically block this request in 9:59, to avoid holding';
  const rows = without('bash-two-minutes-80');
  const k = rows.findLastIndex((r) => /echo start/.test(r));
  const said = [...rows.slice(0, k), ` │ ${line}`, ' │ up an unattended session', ...rows.slice(k)];
  const bare = [...rows.slice(0, k), ` ${line}`, ' up an unattended session', ...rows.slice(k)];
  for (const r of [said, bare]) {
    assert.equal('waitsMs' in detectPrompt(r), false);
    assert.notEqual(promptFingerprint(detectPrompt(r)), promptFingerprint(detectPrompt(rows)));
  }
});

test('what the dialog says over its question is not in the words with the clock, and the clock is not either', () => {
  for (const shot of SHOTS) {
    const p = detectPrompt(at(shot, '1:56'), { body: true });
    assert.doesNotMatch(p.body, /automatically block|unattended/, shot);
    assert.match(p.body, /Dangerous rm operation/, shot);
    assert.equal(p.removes, true, shot);
  }
  assert.equal('removes' in detectPrompt(pane('bash-permission-80')), false);
});

test('a command that says it is dangerous is not taken for Claude Code saying it', () => {
  const rows = pane('bash-permission-80');
  const k = rows.findLastIndex((r) => /^╌{10}/.test(r));
  const said = [...rows.slice(0, k), ' Dangerous rm operation on /srv', ...rows.slice(k)];
  assert.equal('removes' in detectPrompt(said), false);
});

test('rows hidden over the pane are not a part of the last answer', () => {
  const p = detectPrompt(pane('bash-two-minutes-tall-80'), { body: true });
  assert.deepEqual(p.options.map((o) => o.label), ['Yes', 'No']);
  assert.doesNotMatch(p.body, /57 more|2\. No/);
  assert.equal(p.bodyCut, true);
});

test('the rest of a long "Yes, and" is a part of the question', () => {
  const rows = pane('agents/bash-from-agent-90');
  const other = rows.map((r) => r.replace(/^ {6}project$/, '      machine'));
  assert.notDeepEqual(other, rows);
  assert.notEqual(promptFingerprint(detectPrompt(other)), promptFingerprint(detectPrompt(rows)));
  // The caret is still no part of it.
  const moved = rows.map((r) => r.replace(' ❯ 1. Yes', '   1. Yes').replace('   4. No', ' ❯ 4. No'));
  assert.equal(promptFingerprint(detectPrompt(moved)), promptFingerprint(detectPrompt(rows)));
});

// ---- #83: an answer is for the very question that was shown ------------------------------------------------------------------

test('#83, a guard for what held before: the options change between the showing and the answer, and both identities say so', () => {
  const { buildQuestions, buttonAnswer, notificationButtons } = require('../lib/questions');
  const dialog = (...options) => detectPrompt([
    '─'.repeat(60), ' Bash command', '╌'.repeat(60), ' npm test', '╌'.repeat(60), ' Do you want to proceed?',
    ...options.map((o, k) => ` ${k ? ' ' : '❯'} ${k + 1}. ${o}`), '', ' Esc to cancel',
  ]);
  const shown = dialog('Yes', 'No');
  const now = dialog('Yes', "Yes, and don't ask again", 'No');
  assert.notEqual(promptFingerprint(now), promptFingerprint(shown), '2 was No and is a lasting yes now: that answer is refused');
  // By the request: its 1 and 2 are its own Yes and No, whatever rows the terminal has, and never the lasting one.
  const req = (command) => buildQuestions({ requests: [{ v: 1, id: '1760000000000000001-7', pid: 7, sessionId: 's', tool: 'Bash', input: { command }, ts: Date.now(), agentId: null, suggestions: [{ type: 'addRules' }] }] })[0];
  const q = req('npm test');
  assert.deepEqual(notificationButtons(q), [{ number: 1, label: 'Yes' }, { number: 2, label: 'No' }]);
  assert.equal(buttonAnswer(q, 1).behavior, 'allow');
  assert.equal('updatedPermissions' in buttonAnswer(q, 1), false);
  assert.equal(buttonAnswer(q, 2).behavior, 'deny');
  assert.ok(!buttonAnswer(q, 3), 'there is no third');
  assert.notEqual(req('npm test --all').fingerprint, q.fingerprint);
});

test('what the dialog on the screen says is not said of another request, though it is the only one that waits', () => {
  const { lift } = require('./appd-lift');
  const permhook = require('../lib/permhook');
  const { fns } = lift(['saidOnPane'], { permhook, detectPrompt, askWords: require('../lib/askwords'), agentReqAttached: () => false, waitsUntilOf: (_, p) => (p.waitsMs ? 7 : null) });
  const q = (command) => [{ id: 'a', kind: 'permission', toolName: 'Bash', input: { command }, agentId: null }];
  const said = (shot, command) => { const [x] = fns.saidOnPane('s', pane(shot), q(command)); return [x.waitsUntil, x.removes]; };
  const small = 'echo start\nrm -f "$NONE"/home/*\necho end';
  const tall = `cat > "$NONE/job.sh" <<'EOF'\n${Array.from({ length: 60 }, (_, k) => `echo line ${k}`).join('\n')}\nEOF\nrm -f "$NONE"/home/*\necho end`;
  assert.deepEqual(said('bash-two-minutes-80', small), [7, true]);
  assert.deepEqual(said('bash-two-minutes-46', small), [7, true]);
  assert.deepEqual(said('bash-two-minutes-tall-80', tall), [7, true]);
  // The first one ended, and its dialog is on the screen still.
  for (const shot of SHOTS) assert.deepEqual(said(shot, 'npm test -- --all'), [undefined, undefined], shot);
});
