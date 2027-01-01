'use strict';
// What else of Claude Code's has the keyboard while it is open, also while Claude works under it: its transcript view (ctrl+o), a panel such as /config, a helper's own view, whose box writes to
// that helper, and the agents view, whose box starts a new session. What was typed there came into no conversation or into another one, and the sender was told that it had arrived. And an EMPTY message box proves that nothing asks there any more only where it is the one that is there now: the one of an earlier frame stays over a question that nobody here can read.
const { test, before, after } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { rig, wait, RULE } = require('./asks-rig');
const typing = require('../lib/typing');

let R;
before(async () => { R = rig('inview', { HUGINN_APPD_SCREEN_LOOK_MS: '700' }); await R.start(); });
after(() => R.end());

const HINT = '  ⏵⏵ auto mode on';
const EMPTY = [RULE, '❯ ', RULE, HINT];
const GHOST = [RULE, '❯ \u001b[2mwater the figs, too\u001b[22m', RULE, HINT];
const AT_WORK = ['● Bash(sleep 900)', '  ⎿  Running…', '', ' ✻ Working… (12s)', '', ...EMPTY];
const view = (status, text = []) => ['● It drew this', ...text, '', RULE, `  ${status}Showing detailed transcript · ctrl+o to toggle · ? for shortcuts`];
const row = (s) => `\u001b[2m${s}\u001b[22m`;
const HELPER = ['● It drew this', '', RULE, `❯ ${row('Message @general-purpose…')}`, RULE, '  ⏸ manual mode on · ? for shortcuts · ↓ to manage', '  ◯ main', '  ● general-purpose  Look at the trees     5s'];
const AGENTS = ['Claude Code', 'New sessions: Opus', '', '  Working', '❯ ✻ Water the plums  Done.    5s', '', RULE, '❯ describe a task for a new session', RULE, '  enter to return · space to reply · ctrl+x to remove · ? for shortcuts'];
const CONFIG = ['  Settings  Status   Config   Usage', '', '  ⌕ Search settings…', '', '  ❯ Auto-compact      on', '    ↓ 11 more', '', '  ↓ to navigate · ↑ to switch tabs · esc to go back'];
let n = 0;
const session = async (lines, state) => {
  const dir = path.join(R.tmp, 'claude', 'projects', '-srv-orchard'); fs.mkdirSync(dir, { recursive: true });
  const transcript = path.join(dir, `${n++}.jsonl`);
  fs.writeFileSync(transcript, `${JSON.stringify({ type: 'user', message: { role: 'user', content: [{ type: 'text', text: 'Water the plums' }] }, timestamp: new Date().toISOString() })}\n`);
  return R.session(lines, { state, transcript });
};
const keys = async (s, body) => { const a = await R.post(`/v1/sessions/${s.name}/keys`, body); assert.equal(a.status, 200, a.text); return a.body; };
const send = (s, text) => keys(s, { text, keys: ['Enter'] });
const held = async (s) => { const { queued, blockedBy, view: of, lastError } = (await R.api(`/v1/sessions/${s.name}/typing`)).body; return [queued, blockedBy, of, lastError]; };
const goesIn = (s, text) => R.until(`"${text}" goes in`, () => s.typed().includes(text), 30_000);

/** [it] is in the terminal: a message waits, and says for what; and when it is closed it goes in. */
const waitsFor = (it, all) => Promise.all(all.map(async ([state, shown]) => {
  const s = await session(shown, state); const a = await send(s, 'figs'); const what = `${state}: ${shown.join('|')}`;
  assert.deepEqual([a.delivered, a.queued, a.blockedBy, a.view], [false, 1, 'modal', it], what);
  await wait(1_500);
  assert.deepEqual([await held(s), s.typed(), s.other()], [[1, 'modal', it, null], [], []], what);
  s.shows(AT_WORK); await goesIn(s, 'figs');
  assert.deepEqual(await held(s), [0, null, undefined, null], what);
}));

test('a message waits until the transcript view is closed, at work, at rest and while a question waits, whatever is drawn in its text', () => waitsFor('transcript', [
  ['running', view('working · ')], ['running', view('', EMPTY)], ['idle', view('')], ['attention', view('working · ', EMPTY)], ['attention', view('', GHOST)],
  ['idle', ['● It drew this', '', RULE, '  q/ctrl+o to exit      / to search', '  ? to close            v to open in vi']],
]));

test('the row of the transcript view is known however little of it fits, with a search in it too, and a status line that begins like it is not taken for it', () => {
  const at = (...rows) => typing.transcriptView(['● It drew this', '', RULE, ...rows.map((r) => `  ${r}`)]);
  const [rest, works, waits] = [[false, false], [true, false], [false, true]].map(([w, a]) => ({ works: w, waits: a }));
  for (const [is, ...rows] of [
    [rest, 'Showing detailed transcri…verbos', 'e'], [rest, 'Showing detailed transcript · ct…1 of 12'], [rest, 'Showing det…1 of', '12'],
    [works, 'working · Showing detailed tran…'], [works, 'working · Showing detailed transcrip…4 of 12'], [works, 'working · Sho…4 of', '12'],
    [waits, 'dialog waiting · Showing detailed tr…4 of 13'], [waits, 'dialog waiting · …4 of', '13'],
    [null, 'Show… · main'], [null, 'main · Show…'], [null, 'Show…'], [null, 'working…'], [null, 'Showing the figs… · main'], [null, 'Showing detailed transcri…verbos', 'main'],
  ]) assert.deepEqual(at(...rows), is, rows.join('|'));
  const drawn = (f) => typing.transcriptView(fs.readFileSync(path.join(__dirname, 'fixtures/views', `transcript-${f}.txt`), 'utf8').split('\n'));
  assert.deepEqual(['found-90', 'found-34', 'works-found-46', 'works-found-34'].map(drawn), [rest, rest, works, works]);
});

test('a status line that reads like a row of the list of helpers, or like the transcript view, holds nothing', async () => {
  const helpers = ['  ● main', '  ◯ general-purpose  Look at the trees                  3s · ↓ 15 tokens'];
  for (const under of [['  ◯ main', HINT], ['  ◯ main', '  ● 3 changed 5m ago', HINT], ['  ◯ main', HINT, ...helpers], ['  Opus 5 · Showing off the figs', HINT], ['  Opus 5 · Showing off the figs'], ['  Show…the-figs · main']]) {
    const s = await session(['● It drew this', '', ...EMPTY.slice(0, 3), ...under], 'idle');
    assert.equal((await send(s, 'figs')).delivered, true, under.join('|')); await goesIn(s, 'figs');
  }
});

test('and until a helper\'s view, the agents view or a panel is', async () => {
  for (const [it, shown] of [['helper', HELPER], ['agents', AGENTS], [undefined, CONFIG]]) await waitsFor(it, ['running', 'idle', 'attention'].map((state) => [state, shown]));
});

test('so does a command that the apps have typed there', async () => {
  const s = await session(AGENTS, 'idle');
  const a = await R.post(`/v1/sessions/${s.name}/compact`); assert.deepEqual([a.status, a.body.delivered, a.body.blockedBy], [200, false, 'modal'], a.text);
  await wait(1_500); assert.deepEqual([s.typed(), s.other()], [[], []]);
  s.shows(['● It drew this', '', ...EMPTY]); await goesIn(s, '/compact');
});

test('a terminal that Claude Code has never reported from is typed into as ever, whatever another program says there', async () => {
  for (const shown of [CONFIG, ['  Pick a branch', '  > main', '', '  enter to pick · esc to cancel']]) {
    const s = await session(shown, 'idle'); fs.rmSync(path.join(R.state, s.name));
    await send(s, 'figs'); await R.until('it is typed', () => s.other().join('').includes('figs'), 30_000);
  }
});

test('the keys of the Screen tab go into the view, past a message that waits for it', async () => {
  const s = await session(view('working · '), 'running');
  await send(s, 'figs'); await keys(s, { text: 'q' });
  await R.until('the key is there', () => JSON.stringify([s.typed(), s.other()]).includes('q'));
  assert.deepEqual([(await held(s)).slice(0, 3), s.typed().includes('figs')], [[1, 'modal', 'transcript'], false]);
});

/** ⚠ What closes a dialog stands in its last row as in that of a panel. A letter that somebody types on the Screen tab as it comes up would be its answer. */
test('a dialog that asks is no panel: it holds the Screen tab\'s letters as it always did', async () => {
  const asks = fs.readFileSync(path.join(__dirname, 'fixtures/prompts/asks-2.1.355/bash-auto-mode-46.txt'), 'utf8').split('\n').map((l) => l.replace(/\u001b\[[0-9;:]*m/g, '').trimEnd()).filter(Boolean).slice(-16);
  const s = await session(['● It asks', '', ...asks], 'running'); const a = await keys(s, { text: '2' });
  assert.deepEqual([a.delivered, a.blockedBy], [false, 'modal']); await wait(1_500); assert.deepEqual([s.typed(), s.other()], [[], []]);
});

/** ⚠ It stood behind the message, which waits for as long as the view is open: whoever saw in the restart the way out of it waited without an end. */
test('a restart that somebody asks for closes the transcript view, and what waited for that goes in first', async () => {
  const esc = (s) => s.other().some((l) => l.includes('\u001b'));
  await Promise.all([view(''), ['● It drew this', '', RULE, '  q/ctrl+o to exit      / to search', '  ? to close            v to open in vi']].map(async (shown) => {
    const s = await session(shown, 'idle'); await send(s, 'figs'); await wait(800); assert.equal(esc(s), false);
    const asked = R.post(`/v1/sessions/${s.name}/restart`, {}); await R.until('the key is there', () => esc(s)); s.shows(['● It drew this', '', ...EMPTY]);
    const a = await asked; assert.equal(a.status, 202, a.text); await goesIn(s, 'figs');
  }));
  // At work or while something asks that key says something else, were the view closed by then; and so it does to a helper. A panel may be a question.
  await Promise.all([[view('working · '), 'running'], [view('working · '), 'idle'], [view('dialog waiting · '), 'idle'], [view(''), 'attention'], [HELPER, 'idle'], [AGENTS, 'idle'], [CONFIG, 'idle']].map(async ([shown, state]) => {
    const s = await session(shown, state); await send(s, 'figs'); const a = await R.post(`/v1/sessions/${s.name}/restart`, {}); assert.equal(a.status, 202, a.text);
    await wait(1_500); assert.deepEqual([s.other(), s.typed()], [[], []], shown.at(-1));
  }));
  // It is given that key once, also by two that ask at once, and where it still stands there then: on a slow machine that is only drawn late, and a second key would be the prompt's.
  const s = await session(view(''), 'idle'); const both = await Promise.all([1, 2].map(() => R.post(`/v1/sessions/${s.name}/restart`, {})));
  assert.deepEqual([both.map((a) => a.status).sort(), s.other().join('').split('\u001b').length - 1], [[202, 409], 1]);
});

test('an empty box of an earlier frame over a question that nobody here can read lets no message in, and the one that is there does', async () => {
  const ASKS = ['', '● Bash(sleep 900)', '', RULE, ' Something new asks here', ' press y or n'];
  const s = await session(['● It drew this', '', ...EMPTY.slice(0, 3), ...ASKS], 'attention');
  assert.equal((await send(s, 'figs')).delivered, false); await wait(1_500);
  assert.deepEqual([await held(s), s.typed(), s.other()], [[1, 'attention', undefined, null], [], []]);
  s.shows(['● It drew this', '', ...EMPTY]); await goesIn(s, 'figs');
});

test('the agents view does not say that a question of this session is over, and a helper\'s does: no question stands where its box is', () => {
  assert.deepEqual([AGENTS, HELPER, AT_WORK].map((l) => typing.boxBack(l)), [false, true, true]);
});

test('of each screen that was recorded, who reads what is typed there', () => {
  const dir = path.join(__dirname, 'fixtures'); const read = (f) => fs.readFileSync(path.join(dir, f), 'utf8').replace(/\n$/, '').split('\n');
  const files = fs.readdirSync(path.join(dir, 'views')).filter((f) => f.endsWith('.txt')); assert.ok(files.length >= 51);
  for (const f of files) { const kind = f.split('-')[0]; assert.equal(typing.viewUp(read(path.join('views', f))), kind === 'own' ? null : kind, f); }
  // Of all the others, none that has the box: what it says of those is a dialog's, which holds a message as it is.
  const others = fs.readdirSync(dir, { recursive: true }).map(String).filter((f) => f.endsWith('.txt') && !f.startsWith('views'));
  const taken = others.filter((f) => typing.viewUp(read(f)) && !typing.paneBlocks(typing.paneReadyForInput(read(f)).why) && !read(f)[0].includes('\\x1b'));
  assert.deepEqual([others.length > 100, taken], [true, ['prompts/asks-2.1.355/auto-mode-explains-80.txt']]);
  // Nor a message that only speaks of one, in the box or above it.
  for (const l of [['Press esc to cancel', '❯ git status'], ['esc to close', 'alex@orchard:~$'], ['❯ Press esc to cancel', '', ...EMPTY], ['● Press esc to go back', ...EMPTY], [RULE, '❯ Message @alex about the figs', RULE, HINT], [RULE, '❯ enter to return', RULE, HINT], [RULE, '❯ describe a task for a new session, please', RULE, HINT]]) assert.equal(typing.viewUp(l), null, l.join('|'));
});

test('what stands under a box tells whether it is the one that is there', () => {
  const box = EMPTY.slice(0, 3);
  const recorded = (f) => fs.readFileSync(path.join(__dirname, 'fixtures/views', f), 'utf8').replace(/\n$/, '').split('\n');
  for (const mine of [recorded('own-list-100.txt'), recorded('own-list-2-100.txt'), recorded('own-list-many-100.txt'), ['● Run it, and press Esc to cancel.', '', ...EMPTY]]) assert.deepEqual([typing.boxBack(mine), typing.boxPast(mine)], [true, false], mine.slice(-4).join('|'));
  for (const now of [EMPTY, [...box, 'orchard · main', HINT], ['❯ '], ['● Said', '❯ '], [], ['alex@orchard:~$'], ['● Said', '']]) assert.equal(typing.boxPast(now), false, now.join('|'));
  for (const old of [[...box, '', RULE, ' It asks'], [...box, '● It went on'], [...box, '', ' tab to amend · esc to cancel'], view('', box)]) assert.equal(typing.boxPast(old), true, old.join('|'));
  // The view is told by the rule over its last row: another program may say that it shows something.
  assert.deepEqual([view(''), view('working · '), ['NAME   AGE', 'figs   12', 'Showing 2 of 40'], ['Showing detailed transcript']].map((l) => typing.transcriptView(l)), [{ works: false, waits: false }, { works: true, waits: false }, null, null]);
});
