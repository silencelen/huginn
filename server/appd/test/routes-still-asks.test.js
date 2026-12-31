'use strict';
// A question that no request tells of (lib/stillasks.js), through the hook itself and the daemon: the row, the digest that the apps wait on
// and the conversation all say that somebody is needed for as long as it stands there, and no longer.
const { test, before, after } = require('node:test');
const assert = require('node:assert/strict');
const { execFileSync } = require('node:child_process');
const fs = require('node:fs');
const path = require('node:path');
const { rig, wait, BOX, RULE } = require('./asks-rig');
const permhook = require('../lib/permhook');

let R;
let socket;
let relay;
before(async () => {
  R = rig('stillasks', { HUGINN_APPD_SCREEN_LOOK_MS: '700' });
  relay = { HUGINN_APPD_TELEGRAM_SCRIPT: path.join(R.tmp, 'relay.sh') };
  fs.writeFileSync(relay.HUGINN_APPD_TELEGRAM_SCRIPT, ':\n');
  await R.start(relay);
});
after(() => R.end());

const DASH = '╌'.repeat(60);
const NO = ['No', 'Yes'];
const rows = (command) => [RULE, ' Bash command', DASH, ` ${command}`, DASH, ' Do you want to proceed?'];
const dialog = (command, { no = 'No', foot = 'tab to amend · esc to cancel' } = {}) => [...rows(command), ` ❯ ${no}`, '   Yes', '', ` ${foot}`];
const view = (status) => ['● Bash(sleep 900)', '  ⎿  Running…', ...dialog('mkdir figs'), '', RULE, `  ${status}Showing detailed transcript · ctrl+o to toggle · ? for shortcuts`];
/** Taller than its window: which question it is, it does not say. */
const TALL = fs.readFileSync(path.join(__dirname, 'fixtures', 'prompts', 'asks-2.1.355', 'bash-auto-mode-tall-80x24.txt'), 'utf8').replace(/\n$/, '')
  .replace(/\u001b\[[0-9;]*m/g, '').split('\n').map((l) => l.trimEnd());
let n = 0;
const says = (transcript, text) => fs.appendFileSync(transcript, `${JSON.stringify({ type: 'user', message: { role: 'user', content: [{ type: 'text', text }] }, timestamp: new Date().toISOString() })}\n`);
/** A session at work, with a conversation. */
const session = async (lines, more = {}) => {
  const dir = path.join(R.tmp, 'claude', 'projects', '-srv-orchard');
  fs.mkdirSync(dir, { recursive: true });
  const transcript = path.join(dir, `${n++}.jsonl`);
  says(transcript, 'Water the plums');
  const s = await R.session(lines, { state: 'running', transcript, ...more });
  socket = socket || R.tmux('display-message', '-p', '-t', `=${s.name}:`, '#{socket_path}').trim();
  const pane = R.tmux('display-message', '-p', '-t', `=${s.name}:`, '#{pane_id}').trim();
  /** An event of Claude Code's in it, told to the hook that server/setup.sh installs. */
  const hook = (event, fields = {}) => execFileSync('/bin/bash', [path.join(__dirname, '..', '..', 'bin', 'huginn-claude-title'), event], {
    input: JSON.stringify({ session_id: s.sid, transcript_path: transcript, cwd: R.tmp, hook_event_name: event, ...fields }), encoding: 'utf8',
    env: { PATH: process.env.PATH, HOME: R.tmp, LANG: 'C.UTF-8', TMUX: `${socket},1,0`, TMUX_PANE: pane, HUGINN_CLAUDE_STATE_DIR: R.state, HUGINN_CLAUDE_TITLE_NESTED: '0' },
  });
  return Object.assign(s, { transcript, hook, needs: () => hook('Notification', { notification_type: 'permission_prompt', message: 'Claude needs your permission' }) });
};
const row = async (s) => (await R.api('/v1/sessions?preview=1')).body.sessions.find((x) => x.name === s.name);
const fileOf = (s) => JSON.parse(fs.readFileSync(path.join(R.state, s.name), 'utf8')).state;
/** What each look says of it. */
const words = async (s) => [(await row(s)).state, (await R.api('/v1/watch')).body.sessions[s.name], (await R.api(`/v1/sessions/${s.name}/transcript`)).body.state];
const all = (word) => [word, word, word];
const turns = (s, word) => R.until(`${word}, everywhere`, async () => `${await words(s)}` === `${all(word)}`);
/** So often somebody was told that it needs an answer. */
const rung = (s) => (R.log.match(new RegExp(`session_attention for ${s.name}\\b`, 'g')) || []).length;
const stays = async (s, word, ms) => { for (const by = Date.now() + ms; Date.now() < by; await wait(100)) assert.deepEqual(await words(s), all(word)); };

test('it needs somebody for as long as it stands, whatever else happens in that session', async () => {
  const s = await session(dialog('mkdir plums'));
  await stays(s, 'running', 900);   // Claude Code has said nothing yet: who sits there may be about to answer
  s.needs();
  await turns(s, 'attention');
  const { stateSince } = await row(s);
  for (const [event, word] of [['PostToolUse', 'running'], ['Stop', 'idle'], ['PreToolUse', 'running']]) {
    s.hook(event, { tool_name: 'Read', agent_id: 'a1' });
    assert.equal(fileOf(s), word);
    await stays(s, 'attention', 600);
  }
  for (const lines of [dialog('mkdir plums', { no: 'No, and tell Claude what to do differently', foot: 'esc to cancel' }), view('dialog waiting · '), dialog('mkdir plums')]) {
    s.shows(lines);
    await stays(s, 'attention', 900);
  }
  const now = await row(s);
  assert.equal(now.stateSince, stateSince);
  assert.match(JSON.stringify(now.asks), /mkdir plums/);
  s.shows(BOX);
  await turns(s, 'running');
});

test('once it is answered from the apps the session is at work, however long its command takes', async () => {
  const s = await session([], { asks: [{ rows: rows('sleep 900'), options: NO, numbers: false }] });
  s.needs();
  await turns(s, 'attention');
  const { prompt } = (await R.api(`/v1/sessions/${s.name}/screen`)).body;
  const r = await R.post(`/v1/sessions/${s.name}/answer`, { option: 2, fingerprint: prompt.fingerprint });
  assert.deepEqual([r.status, r.body.label], [200, 'Yes'], r.text);
  await turns(s, 'running');
  await stays(s, 'running', 1500);
  assert.equal(fileOf(s), 'attention', 'which its own file does not know');
});

test('once it is answered at the keyboard, too, and the next question is another one', async () => {
  const s = await session(dialog('sleep 900'));
  s.needs();
  await turns(s, 'attention');
  s.shows(view('working · '));
  await turns(s, 'running');
  s.shows(dialog('mkdir pears'));
  await stays(s, 'running', 1500);
  s.needs();
  await turns(s, 'attention');
  assert.match(JSON.stringify((await row(s)).asks), /mkdir pears/);
  s.shows(BOX);
  await turns(s, 'running');
  s.hook('Stop');
  await turns(s, 'idle');
});

test('a No at the keyboard ends the turn, and no hook tells of it', async () => {
  const s = await session(dialog('mkdir plums'));
  s.needs();
  await turns(s, 'attention');
  says(s.transcript, '[Request interrupted by user for tool use]');
  s.shows(BOX);
  await turns(s, 'idle');
  assert.equal((await row(s)).interrupted, true);
});

test('what only tells something, such as that somebody has signed in, needs nobody', async () => {
  const s = await session(BOX);
  s.hook('Stop');
  await turns(s, 'idle');
  const { stateSince } = await row(s);
  s.hook('Notification', { notification_type: 'auth_success' });
  assert.equal(fileOf(s), 'attention', 'which is what holds a message, as before');
  await stays(s, 'idle', 1500);
  assert.equal((await row(s)).stateSince, stateSince);
  // It comes right behind the answer to an MCP server's question, and takes nothing from that one's end.
  s.hook('PreToolUse', { tool_name: 'mcp__orchard__pick' });
  await turns(s, 'running');     // as a turn is seen that has begun seconds before
  s.shows([RULE, '  MCP server “orchard” requests your input', '  How many plums should I pick?', '', '  ❯ Count*:  ▸ not set', '', '    Accept    Decline', '', '  ↑/↓ to navigate · esc to cancel']);
  s.hook('Notification', { notification_type: 'elicitation_dialog' });
  await turns(s, 'attention');
  s.hook('Notification', { notification_type: 'elicitation_response' });
  await stays(s, 'attention', 900);
  s.shows(BOX);
  await turns(s, 'running');
  assert.equal(fileOf(s), 'attention');
  await stays(s, 'running', 1500);
  // A No from the apps has ended the turn since.
  s.hook('PreToolUse', { tool_name: 'Bash' });
  s.hook('Notification', { notification_type: 'auth_success' });
  await turns(s, 'running');
  fs.mkdirSync(path.join(R.state, '.perm', s.name), { recursive: true });
  assert.ok(permhook.setNote(R.state, s.name, 'over', { sessionId: s.sid, at: Date.now(), stopped: true }));
  await turns(s, 'idle');
});

test('of two that follow each other each is told of, and once, where nobody can read whether it is another one', async () => {
  await Promise.all([[dialog('mkdir plums'), TALL], [TALL, dialog('mkdir pears')]].map(async ([first, second], k) => {
    const s = await session(first);
    s.needs();
    await turns(s, 'attention');
    await R.until('the first notice', () => rung(s));
    const { stateSince } = await row(s);
    s.hook('PostToolUse', { tool_name: 'Bash' });
    s.shows(second);
    await stays(s, 'attention', 5500);
    assert.deepEqual([(await row(s)).stateSince, rung(s)], [stateSince, 1], `${k}: Claude Code has not said anything of it yet`);
    s.needs();
    await R.until('the second notice', () => rung(s) > 1);
    assert.ok((await row(s)).stateSince > stateSince);
    await stays(s, 'attention', 2000);
    assert.equal(rung(s), 2);
    s.shows(BOX);
    await turns(s, 'running');
  }));
});

test('an answer from the apps to another question leaves the one standing that is on the screen', async () => {
  const s = await session(dialog('mkdir plums'));
  s.needs();
  await turns(s, 'attention');
  await R.until('the notice', () => rung(s));
  // The model asks something of its own meanwhile, which waits behind it.
  for (const event of ['PreToolUse', 'PostToolUse']) s.hook(event, { tool_name: 'AskUserQuestion', tool_input: { questions: [{ question: 'Which tree first?', options: [{ label: 'The plum' }, { label: 'The pear' }] }] } });
  fs.mkdirSync(path.join(R.state, '.perm', s.name), { recursive: true });
  assert.ok(permhook.setNote(R.state, s.name, 'over', { sessionId: s.sid, at: Date.now() }));
  await turns(s, 'running');
  await turns(s, 'attention');
  await R.until('the notice again', () => rung(s) === 2);
  s.shows(BOX);
  await turns(s, 'running');
});

test('its screen is the pane that it runs in, whichever is in front', async () => {
  const s = await session(dialog('mkdir plums'));
  s.needs();
  await turns(s, 'attention');
  const [box, asks] = [BOX, dialog('mkdir pears')].map((lines, k) => { const file = path.join(R.tmp, `${s.name}.${k}`); fs.writeFileSync(file, lines.join('\n')); return file; });
  // Somebody works with a Claude Code on another machine, in a window beside it.
  R.tmux('new-window', '-t', `=${s.name}:`, `cat '${box}'; sleep 600`);
  await stays(s, 'attention', 2000);
  R.tmux('new-window', '-t', `=${s.name}:`, `cat '${asks}'; sleep 600`);
  s.draw(BOX);
  await turns(s, 'running');
});

test('a compaction of a session at rest is no news', async () => {
  const s = await session(dialog('mkdir plums'));
  s.needs();
  await turns(s, 'attention');
  await R.until('the notice', () => rung(s));
  says(s.transcript, '[Request interrupted by user for tool use]');
  s.shows(BOX);
  await turns(s, 'idle');
  s.hook('PreCompact', { trigger: 'auto' });
  s.hook('SessionStart', { source: 'compact' });
  s.hook('PostCompact');
  assert.equal(fileOf(s), 'attention', 'which is what holds a message, as before');
  await turns(s, 'idle');
  await stays(s, 'idle', 1500);
  assert.equal(rung(s), 1);
});

test('a session that is renamed meanwhile goes on needing somebody', async () => {
  const s = await session(dialog('mkdir plums'));
  s.needs();
  await turns(s, 'attention');
  s.hook('PostToolUse', { tool_name: 'Read' });
  const { stateSince } = await row(s);
  const to = `${s.name}-b`;
  assert.equal((await R.post(`/v1/sessions/${s.name}/rename`, { name: to })).status, 200);
  await stays({ ...s, name: to }, 'attention', 900);
  assert.equal((await row({ name: to })).stateSince, stateSince);
});

test('a daemon that starts again knows of both: what stands, and what is over', async () => {
  const [stands, over, meanwhile] = [await session(dialog('mkdir plums')), await session(dialog('sleep 900')), await session(dialog('sleep 901'))];
  for (const s of [stands, over, meanwhile]) { s.needs(); await turns(s, 'attention'); }
  stands.hook('PostToolUse', { tool_name: 'Read' });
  over.shows(['✻ Working… (3s)', '', ...BOX]);
  await turns(over, 'running');
  await R.stop();
  meanwhile.shows(BOX);
  await R.start(relay);
  await turns(stands, 'attention');
  await turns(meanwhile, 'running');
  assert.deepEqual([stands, over, meanwhile].map(fileOf), ['running', 'attention', 'attention'], 'their files say otherwise');
  await stays(over, 'running', 900);
  // The end of a session takes its notes with it.
  stands.hook('SessionEnd');
  assert.deepEqual(fs.readdirSync(path.join(R.state, '.needs')).filter((f) => f === stands.name), []);
});
