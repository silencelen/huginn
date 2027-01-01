'use strict';
// A person's message to a session whose hook says "attention" though nothing asks there any more. That word stands until the next event: for as long as
// a command runs that was just allowed in auto mode, and after news of Claude Code's that asks for nothing. Its message box stands on the screen by
// then, with a suggestion in it, and the message goes in (lib/typing.js boxBack). Where no box is seen the word holds it, as it always did.
const { test, before, after } = require('node:test');
const assert = require('node:assert/strict');
const { execFileSync } = require('node:child_process');
const fs = require('node:fs');
const path = require('node:path');
const { rig, wait, RULE } = require('./asks-rig');
const typing = require('../lib/typing');
const { readScreen } = require('../lib/stillasks');

let R;
let socket;
before(async () => { R = rig('boxback', { HUGINN_APPD_SCREEN_LOOK_MS: '700' }); await R.start(); });
after(() => R.end());

const DASH = '╌'.repeat(60);
const rows = (command) => [RULE, ' Bash command', DASH, ` ${command}`, DASH, ' Do you want to proceed?'];
const dialog = (command) => [...rows(command), ' ❯ No', '   Yes', '', ' tab to amend · esc to cancel'];
/** What Claude Code suggests to say next is in it, drawn dim: by its plain reading (composerEmpty) it is not an empty one. */
const BOX = [RULE, '❯ \u001b[2mwater the figs, too\u001b[22m', RULE, '  ⏵⏵ auto mode on'];
/** With a status line that is set to begin at the edge (`"padding": -2`). */
const AT_THE_EDGE = [...BOX.slice(0, 3), 'orchard · main · 45%', BOX[3]];
const AT_WORK = ['● Bash(sleep 900)', '  ⎿  Running…', '', ' ✻ Working… (12s)', '', ...BOX];
/** One that nothing here takes for a dialog, and no box. */
const UNKNOWN = ['● Bash(sleep 900)', '', ' Something new asks here', ' press y or n'];
/** The same under the box of an earlier frame, which is still on the screen. */
const UNDER_OLD_BOX = ['● It drew this', '', ...BOX, '', '● Bash(sleep 900)', '', RULE, ' Something new asks here', ' press y or n'];
const view = (status) => ['● It drew this', ...BOX, '', RULE, `  ${status}Showing detailed transcript · ctrl+o to toggle · ? for shortcuts`];
let n = 0;
const session = async (lines, more = {}) => {
  const dir = path.join(R.tmp, 'claude', 'projects', '-srv-orchard');
  fs.mkdirSync(dir, { recursive: true });
  const transcript = path.join(dir, `${n++}.jsonl`);
  fs.writeFileSync(transcript, `${JSON.stringify({ type: 'user', message: { role: 'user', content: [{ type: 'text', text: 'Water the plums' }] }, timestamp: new Date().toISOString() })}\n`);
  const s = await R.session(lines, { state: 'running', transcript, ...more });
  socket = socket || R.tmux('display-message', '-p', '-t', `=${s.name}:`, '#{socket_path}').trim();
  const pane = R.tmux('display-message', '-p', '-t', `=${s.name}:`, '#{pane_id}').trim();
  s.hook = (event, fields = {}) => execFileSync('/bin/bash', [path.join(__dirname, '..', '..', 'bin', 'huginn-claude-title'), event], {
    input: JSON.stringify({ session_id: s.sid, transcript_path: transcript, cwd: R.tmp, hook_event_name: event, ...fields }), encoding: 'utf8',
    env: { PATH: process.env.PATH, HOME: R.tmp, LANG: 'C.UTF-8', TMUX: `${socket},1,0`, TMUX_PANE: pane, HUGINN_CLAUDE_STATE_DIR: R.state, HUGINN_CLAUDE_TITLE_NESTED: '0' },
  });
  s.needs = () => s.hook('Notification', { notification_type: 'permission_prompt', message: 'Claude needs your permission' });
  return s;
};
/** One whose question people are told of. */
const asking = async (lines = dialog('sleep 900')) => { const s = await session(lines); s.needs(); await told(s, 'attention'); return s; };
const word = (s) => JSON.parse(fs.readFileSync(path.join(R.state, s.name), 'utf8')).state;
const told = (s, state) => R.until(`${s.name} is ${state}`, async () => (await R.api('/v1/sessions')).body.sessions.find((x) => x.name === s.name).state === state);
const send = async (s, text) => { const a = await R.post(`/v1/sessions/${s.name}/keys`, { text, keys: ['Enter'] }); assert.equal(a.status, 200, a.text); return a.body; };
const goesIn = (s, text) => R.until(`"${text}" goes in`, () => s.typed().includes(text), 30_000);
/** It does not go in, not after some looks either. */
const waits = async (s, text) => {
  assert.equal((await send(s, text)).delivered, false);
  await wait(3_000);
  assert.deepEqual([(await R.api(`/v1/sessions/${s.name}/typing`)).body.queued, s.typed(), s.other()], [1, [], []]);
};

test('while a command runs that was just allowed, a message goes in', async () => {
  const s = await asking();
  assert.equal((await send(s, 'one before the answer')).delivered, false);
  assert.deepEqual([s.typed(), s.other()], [[], []]);
  s.shows(AT_WORK);     // Yes, at the keyboard: no hook tells of it
  await goesIn(s, 'one before the answer');
  await send(s, 'one after it');
  await goesIn(s, 'one after it');
  assert.equal(word(s), 'attention', 'by the hook alone both would still wait');
});

test('after news that asks for nothing, too, wherever the status line begins', async () => {
  for (const box of [BOX, AT_THE_EDGE]) {
    const s = await session(['● Done', '', ...box]);
    s.hook('Stop');
    s.hook('Notification', { notification_type: 'auth_success', message: 'Signed in' });
    assert.equal(word(s), 'attention');
    await send(s, 'figs, please');
    await goesIn(s, 'figs, please');
  }
});

test('where no message box is to be seen it waits: a question that nobody here can read stands there, or the transcript view with a box in its text', async () => {
  for (const shown of [UNKNOWN, UNDER_OLD_BOX, view(''), view('working · ')]) {
    const s = await asking();
    s.shows(shown);
    await waits(s, 'figs');
  }
});

test('the box of an earlier frame over a question that nobody here can read is not the one that is back: people are told of it, and nothing is pressed there', async () => {
  const s = await asking(UNDER_OLD_BOX);
  await wait(2_000);
  await told(s, 'attention');
  const esc = await R.post(`/v1/sessions/${s.name}/keys`, { keys: ['Escape'], unlessAsking: true });
  assert.deepEqual([esc.status, s.typed(), s.other()], [409, [], []], esc.text);
});

test('while somebody writes a command for the shell in the box, a message waits for that and is not given up', async () => {
  const s = await asking();
  assert.equal((await send(s, 'figs')).delivered, false);
  s.shows([...AT_WORK.slice(0, -BOX.length), RULE, '! ls -la', RULE, '  ! for shell mode']);
  await wait(3_000);
  const typing = (await R.api(`/v1/sessions/${s.name}/typing`)).body;
  assert.deepEqual([typing.queued, typing.lastError || null, s.typed()], [1, null, []]);
  s.shows(AT_WORK);
  await goesIn(s, 'figs');
});

test('a row under a box that says how to cancel is a dialog\'s, in one row or in two, and one at the edge is a status line\'s, a rule or a row of the conversation', () => {
  const rows = (...under) => [...BOX.slice(0, 3), ...under];
  for (const own of [['  ⏵⏵ auto mode on · esc to interrupt'], ['orchard · main · 45%', '  ⏵⏵ auto mode on'], ['[orchard] main', '$0.42 · 45 %', '', '  ? for shortcuts'],
    ...['✦ Opus 5.6 · main', '◷ 12:45 · main', '✴ main', '+12 -3 · main'].map((status) => [status, '  ⏸ manual mode on · esc to interrupt'])]) assert.equal(typing.boxBack(rows(...own)), true, own.join('|'));
  for (const under of [['', ' tab to amend · esc to cancel'], ['', ' enter to stay in auto mode · esc to', ' cancel'], ['', ' press again to', ' cancel'], ['● It went on'], ['✽ Building… (41s · ↓ 1.2k tokens)', ''], ['· Computing…', '  ⏸ manual mode on · esc to interrupt'], [RULE, ' It asks'],
    ['orchard · main · 45%', '', '● It went on'], ['orchard · main · 45%', RULE, ' It asks'], ['orchard · main · 45%', '', ' enter to confirm · esc to cancel']]) {
    assert.equal(typing.boxBack(rows(...under)), false, under.join('|'));
  }
});

test('nor does it go into one that stands behind a question that was just answered from the apps, while Claude Code has told nobody of that yet', async () => {
  const s = await session([], { asks: [{ rows: rows('sleep 900'), options: ['No', 'Yes'], numbers: false }, { rows: UNKNOWN, options: [], numbers: false }] });
  s.needs();
  await told(s, 'attention');
  const { prompt } = (await R.api(`/v1/sessions/${s.name}/screen`)).body;
  const r = await R.post(`/v1/sessions/${s.name}/answer`, { option: 2, fingerprint: prompt.fingerprint });
  assert.equal(r.status, 200, r.text);
  await told(s, 'running');
  assert.equal((await send(s, 'figs')).delivered, false);
  await wait(3_000);
  assert.deepEqual([(await R.api(`/v1/sessions/${s.name}/typing`)).body.queued, s.typed()], [1, [[0, 'Yes']]]);
});

test('/context, /compact, the wrap-up, the archive and an Interrupt say that a question waits for as long as one may, and no longer', async () => {
  const all = async (s) => {
    const of = (p, body) => R.post(`/v1/sessions/${s.name}/${p}`, body);
    return [await of('context/refresh'), await of('compact'), await of('soft-end', { auto: false }), await of('archive', { mode: 'graceful' }), await of('keys', { keys: ['Escape'], unlessAsking: true })].map(({ status, text }) => (status === 409 ? 'refused' : status) + (/answer the waiting question first|waits for an answer/.test(text) ? ', a question waits' : ''));
  };
  const s = await asking();
  assert.deepEqual(await all(s), Array(5).fill('refused, a question waits'));
  for (const shown of [UNKNOWN, UNDER_OLD_BOX]) {
    s.shows(shown);
    assert.deepEqual(await all(s), Array(5).fill('refused, a question waits'));
  }
  assert.deepEqual([s.typed(), s.other()], [[], []]);
  s.shows(AT_WORK);
  await told(s, 'running');
  assert.equal(word(s), 'attention');
  const now = await all(s);
  assert.deepEqual(now.filter((x) => /question/.test(x)), [], `${now}`);
});

/** In the transcript view there is no box for the gate. Where it says that Claude works, no question waits behind it. */
test('of every recorded screen the gate says what the look at the questions says', () => {
  const dir = path.join(__dirname, 'fixtures');
  const files = fs.readdirSync(dir, { recursive: true }).map(String).filter((f) => f.endsWith('.txt'));
  const back = files.filter((f) => {
    const lines = fs.readFileSync(path.join(dir, f), 'utf8').replace(/\n$/, '').split('\n');
    const box = !typing.paneBlocks(typing.paneReadyForInput(lines).why) && typing.boxBack(lines);
    assert.equal(box || !!(typing.transcriptView(lines) || {}).works, !!(readScreen(lines.map((l) => l.replace(/\u001b\[[0-9;]*m/g, ''))) || {}).over, f);
    return box;
  });
  assert.ok(files.length > 100 && back.length >= 12 && back.length < files.length / 4, `${files.length}, ${back.length}`);
});
