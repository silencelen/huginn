'use strict';
// Questions as Claude Code 2.1.355 asks them, answered through the daemon: its pane here takes an answer as that does (fixtures/stub-asks.js),
// none in a dialog's first moment, by the caret where there are no numbers, and the next question right behind the one before.
const { test, before, after } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { rig, wait, bashDialog, BOX, RULE } = require('./asks-rig');

let R;
// So long after its word a session's dialog may take to come up: longer here, for a machine that has much to do.
before(async () => { R = rig('asks355', { HUGINN_APPD_DIALOG_LATE_MS: '5000' }); await R.start(); });
after(() => R.end());

const DASH = '╌'.repeat(60);
const over = (command, { count = '', why = [] } = {}) => [RULE, ` Bash command${count ? count.padStart(40) : ''}`, DASH, ` ${command}`, DASH,
  ...(why.length ? [...why.map((w) => ` ${w}`), ''] : []), ' Do you want to proceed?'];
const YES = ['Yes', 'Yes, and always allow access to /srv/x from this project', 'No'];
const NO = ['No', 'Yes'];
const WHY = 'Auto mode can\'t check this action, so it needs your approval';
const prompt = async (s) => (await R.api(`/v1/sessions/${s.name}/screen`)).body.prompt;
const answer = (s, p, option) => R.post(`/v1/sessions/${s.name}/answer`, { option, fingerprint: p.fingerprint });
/** The question that stands there as soon as it does. */
const comes = (s, what = 'its question') => R.until(what, () => prompt(s));
const captured = (dir, name) => fs.readFileSync(path.join(__dirname, 'fixtures', 'prompts', dir, `${name}.txt`), 'utf8').replace(/\n$/, '')
  .replace(/\u001b\[[0-9;]*m/g, '').split('\n').map((l) => l.trimEnd());
/** What stands in a dialog from its border on, for a pane that has less room than the captured one. */
const dialogOf = (lines) => lines.slice(lines.findLastIndex((l) => /^─{20}/.test(l)));

test('an answer given the moment the question is there reaches it, by number and by the caret', async () => {
  for (const [numbers, options, option, via] of [[true, YES, 1, undefined], [true, YES, 3, undefined], [false, NO, 2, 'arrows'], [false, NO, 1, 'arrows']]) {
    const s = await R.session([], { asks: [{ rows: over('touch probe.txt'), options, numbers, after: 700 }] });
    const p = await comes(s);
    const r = await answer(s, p, option);
    assert.deepEqual([r.status, r.body.via], [200, via], r.text);
    await R.until('the answer', () => s.typed().length);
    assert.deepEqual(s.typed(), [[0, options[option - 1]]]);
  }
});

test('a page of the web in auto mode: its session says which one, and it is answered by the caret', async () => {
  const PAGE = ['No, and tell Claude what to do differently', 'Yes'];
  const rows = [RULE, ' Fetch', ' Claude wants to fetch content from example.net', '', DASH, ' url: https://example.net/trees.json', ' prompt: Which trees are there?', DASH, '', ` ${WHY}`, '',
    ' Do you want to allow Claude to fetch this content?'];
  for (const option of [1, 2]) {
    const s = await R.session([], { asks: [{ rows, options: PAGE, numbers: false, foot: ' enter to confirm · esc to cancel' }] });
    const p = await comes(s);
    assert.deepEqual([p.question, p.options.map((o) => o.label), p.unnumbered, p.note], ['Do you want to allow Claude to fetch this content?', PAGE, true, WHY]);
    const row = async () => (await R.api('/v1/sessions?preview=1')).body.sessions.find((x) => x.name === s.name);
    assert.equal((await R.until('its row', async () => { const it = await row(); return it && it.asks && it; })).asks.text, 'Wants to open a web page: https://example.net/trees.json');
    const r = await answer(s, p, option);
    assert.deepEqual([r.status, r.body.via], [200, 'arrows'], r.text);
    await R.until('the answer', () => s.typed().length);
    assert.deepEqual(s.typed(), [[0, PAGE[option - 1]]]);
  }
});

test('the same command asked for twice, one behind the other: the second is another question, and gets an answer of its own at once', async () => {
  const s = await R.session([], { asks: [
    { rows: over('touch probe.txt', { count: '1 of 2' }), options: YES }, { rows: over('touch probe.txt', { count: '2 of 3' }), options: YES }] });
  const first = await comes(s);
  assert.equal(first.place, undefined);
  const r = await answer(s, first, 1);
  assert.equal(r.status, 200, r.text);
  const second = await R.until('the second', async () => { const p = await prompt(s); return p && p.place && p; });
  assert.equal(second.place, 2);
  const late = await answer(s, first, 3);
  assert.deepEqual([late.status, late.body.reason], [409, 'changed'], 'what was meant for the first is no answer to it');
  const again = await answer(s, second, 3);
  assert.equal(again.status, 200, again.text);
  await R.until('both answers', () => s.typed().length > 1);
  assert.deepEqual(s.typed(), [[0, 'Yes'], [1, 'No']]);
});

test('one more that comes to wait does not make another question of the one that stands there', async () => {
  const ends = [' ❯ 1. Yes', '   2. No', '', ' esc to cancel'];
  const s = await R.session([...over('touch probe.txt', { count: '2 of 2' }), ...ends]);
  const two = await comes(s);
  s.shows([...over('touch probe.txt', { count: '2 of 3' }), ...ends]);
  await R.until('the count', async () => (await R.api(`/v1/sessions/${s.name}/screen`)).body.lines.some((l) => l.includes('2 of 3')));
  const p = await prompt(s);
  assert.deepEqual([p.fingerprint, p.place], [two.fingerprint, 2]);
  assert.equal((await answer(s, two, 1)).status, 200, 'what was read before it came is still an answer to it');
});

test('a command that its dialog has broken into rows is answered there, by its number, and not in the name of a request that looks like it', async () => {
  const remark = '# look at the trees at the wall and those behind the ho';
  const rows = [RULE, ' Bash command', DASH, ` │ ${remark}`, ' │  touch probe.txt', DASH, ' Do you want to proceed?'];
  assert.equal(remark.length, DASH.length - 5);
  const s = await R.session([], { asks: [{ rows, options: YES }] });
  R.park(s, { tool: 'Bash', input: { command: `${remark} touch probe.txt` } });
  const p = await comes(s);
  const r = await answer(s, p, 1);
  assert.deepEqual([r.status, r.body.via], [200, undefined], r.text);
  assert.deepEqual(s.typed(), [[0, 'Yes']]);
  // Nor is an answer to that request typed into it.
  const t = await R.session([], { asks: [{ rows, options: YES }] });
  const { id } = R.park(t, { tool: 'Bash', input: { command: `${remark} touch probe.txt` } });
  await comes(t);
  const q = (await R.api(`/v1/sessions/${t.name}/questions`)).body.questions.find((x) => x.id === id);
  const no = await R.post(`/v1/sessions/${t.name}/questions/${id}`, { behavior: 'allow', fingerprint: q.fingerprint });
  assert.deepEqual([no.status, no.body.reason, t.typed()], [409, 'unbound', []], no.text);
});

test('the request of a question without numbers is answered by the caret where its hook does not take it', async () => {
  for (const [behavior, label] of [['allow', 'Yes'], ['deny', 'No']]) {
    const s = await R.session([], { asks: [{ rows: over('touch probe.txt', { why: [WHY] }), options: NO, numbers: false }] });
    const { id } = R.park(s, { tool: 'Bash', input: { command: 'touch probe.txt' } });
    await comes(s);
    const q = (await R.api(`/v1/sessions/${s.name}/questions`)).body.questions.find((x) => x.id === id);
    assert.equal(q.note, WHY, 'and says why it is asked');
    const r = await R.post(`/v1/sessions/${s.name}/questions/${id}`, { behavior, fingerprint: q.fingerprint });
    assert.deepEqual([r.status, r.body.via], [200, 'keys'], r.text);
    assert.deepEqual(s.typed(), [[0, label]]);
  }
});

test('why it asks is said of the request whose dialog it is, and of no other', async () => {
  const removes = captured('', 'bash-two-minutes-80');
  const s = await R.session(dialogOf(removes));
  const notes = async () => (await R.api(`/v1/sessions/${s.name}/questions`)).body.questions.map((q) => [q.toolName, (q.note || '').slice(0, 24)]);
  const its = R.park(s, { tool: 'Bash', input: { command: 'echo start\nrm -f "$NONE"/home/*\necho end' } });
  assert.deepEqual(await R.until('the words', async () => { const n = await notes(); return n[0] && n[0][1] && n; }), [['Bash', 'Dangerous rm operation o']]);
  R.park(s, { tool: 'Bash', input: { command: 'echo end' } });
  assert.deepEqual((await notes()).sort(), [['Bash', ''], ['Bash', 'Dangerous rm operation o']], 'one that is only the end of it is another');
  its.end();
  R.park(s, { tool: 'WebFetch', input: { url: 'https://example.net/trees.json', prompt: 'Which trees?' } });
  assert.deepEqual((await notes()).sort(), [['Bash', ''], ['WebFetch', '']], 'its own is gone, and what is said of a command is said of no page');
});

test('of a dialog that nobody can tie to its request, why it asks is said of all that it can be', async () => {
  const lines = dialogOf(captured('asks-2.1.355', 'edit-80'));
  const at = lines.findIndex((l) => l.includes('Do you want to make this edit'));
  const s = await R.session([...lines.slice(0, at), ` ${WHY}`, '', ...lines.slice(at)]);
  const notes = async () => (await R.api(`/v1/sessions/${s.name}/questions`)).body.questions.map((q) => [q.toolName, q.note || '']);
  R.park(s, { tool: 'Edit', input: { file_path: '/srv/orchard/notes.txt', old_string: 'a', new_string: 'b' } });
  R.park(s, { tool: 'Bash', input: { command: 'touch other' } });
  assert.deepEqual((await R.until('the words', async () => { const n = await notes(); return n.length === 2 && n; })).sort(), [['Bash', ''], ['Edit', WHY]]);
});

test('its own question in the new form has one identity at every width, with its hook\'s words', async () => {
  const s = await R.session(dialogOf(captured('asks-2.1.355', 'ask-one-80')));
  const option = (label, description) => ({ label, description });
  R.note('ask', s, { questions: [{ question: 'Which trees shall be watered first today, the old ones at the wall or the young ones behind the house?', header: 'Trees', multiSelect: false,
    options: [option('Plum', 'The old ones at the wall'), option('Apple', 'The young ones')] }] });
  const wide = await R.until('the hook\'s words', async () => { const p = await prompt(s); return p && p.source === 'hook' && p; });
  s.shows(dialogOf(captured('asks-2.1.355', 'ask-one-46')));
  const low = await prompt(s);
  assert.deepEqual([low.source, low.fingerprint, low.options.map((o) => o.label)], ['hook', wide.fingerprint, wide.options.map((o) => o.label)]);
});

test('one of several parts says so while its session needs somebody', async () => {
  const s = await R.session(dialogOf(captured('asks-2.1.355', 'ask-two-80')));
  const part = (question, header, ...labels) => ({ question, header, multiSelect: false, options: labels.map((label) => ({ label, description: label })) });
  R.note('ask', s, { questions: [part('Which trees shall be watered first today, the old ones at the wall or the young ones behind the house?', 'Trees', 'Plum', 'Apple'), part('When shall it be done?', 'Time', 'Now', 'Later')] });
  const { ask, prompt: p } = await R.until('its card', async () => { const { body } = await R.api(`/v1/sessions/${s.name}/screen`); return body.ask && body; });
  assert.deepEqual([ask.multiPart, p], [true, null]);
});

test('a session says that somebody is needed before its question is drawn: the notice waits for that', async () => {
  const s = await R.session(BOX, { state: 'running' });
  await R.until('it is seen at work', async () => ((await R.api('/v1/sessions')).body.sessions || []).some((x) => x.name === s.name && x.state === 'running'));
  s.word('attention');
  await R.until('the look that finds nothing', () => R.log.includes(`alerts: ${s.name} draws no question yet, looking again`));
  s.shows(bashDialog('touch probe.txt'));
  const line = await R.until('its notice', () => R.log.split('\n').find((l) => l.includes(`alerts: enriched ${s.name} q=`)));
  assert.match(line, /q="Wants to run a command\\n\$ touch probe\.txt" opts=3$/);
  await wait(100);
});

test('what is over before its question is drawn is not announced, and the one after it is', async () => {
  const s = await R.session(BOX, { state: 'running' });
  const sees = (what) => R.until(what, () => R.log.includes(`alerts: ${s.name} ${what}`));
  await R.until('it is seen at work', async () => ((await R.api('/v1/sessions')).body.sessions || []).some((x) => x.name === s.name && x.state === 'running'));
  // A hook of the user's own allows it, for one.
  const first = R.park(s, { tool: 'Bash', input: { command: 'touch probe.txt' } });
  s.word('running');
  await sees('draws no question yet, looking again');
  first.end();
  s.word('running');
  await sees('needs nobody any more, nothing is sent');
  assert.equal(R.log.includes(`alerts: enriched ${s.name} `), false);
  s.shows(bashDialog('touch other.txt'));
  R.park(s, { tool: 'Bash', input: { command: 'touch other.txt' } });
  s.word('running');
  await R.until('the notice of the next', () => R.log.includes(`alerts: enriched ${s.name} from the registry (permission Bash) opts=2`));
});
