'use strict';
// The title hook keeps a note that somebody is needed (`.needs/<session>`) beside the word, which the next event of any helper writes over.
const { test, before, after } = require('node:test');
const assert = require('node:assert/strict');
const { execFileSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
require('./tmux-cleanup');

const HOOK = path.join(__dirname, '..', '..', 'bin', 'huginn-claude-title');
const SOCK = `huginn-needs-${process.pid}`;
const SID = '11111111-2222-4333-8444-555555555555';
const tmux = (...args) => execFileSync('tmux', ['-L', SOCK, ...args], { encoding: 'utf8' }).trim();
let tmp;
let state;
let env;
before(() => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'title-needs-'));
  state = path.join(tmp, 'state');
  tmux('new-session', '-d', '-s', 'plum', 'sleep 600');
  env = { PATH: process.env.PATH, HOME: tmp, LANG: 'C.UTF-8', HUGINN_CLAUDE_STATE_DIR: state, HUGINN_CLAUDE_TITLE_NESTED: '0',
    TMUX: `${tmux('display-message', '-p', '#{socket_path}')},1,0`, TMUX_PANE: tmux('display-message', '-p', '-t', '=plum:', '#{pane_id}') };
});
after(() => { try { tmux('kill-server'); } catch { /* none */ } fs.rmSync(tmp, { recursive: true, force: true }); });

const hook = (event, fields = {}, more = {}) => execFileSync('/bin/bash', [HOOK, event], { encoding: 'utf8', env: { ...env, ...more },
  input: JSON.stringify({ session_id: SID, transcript_path: '/srv/orchard/plum.jsonl', cwd: '/srv/orchard', hook_event_name: event, ...fields }) });
const read = (...p) => { try { return JSON.parse(fs.readFileSync(path.join(state, ...p), 'utf8')); } catch { return null; } };

test('what Claude Code says outlasts the word that it wrote, until it ends', () => {
  hook('PreToolUse', { tool_name: 'Bash' });
  assert.equal(read('.needs', 'plum'), null);
  const from = Date.now();
  assert.equal(hook('Notification', { notification_type: 'permission_prompt', message: 'Claude needs your permission' }), '', 'and it says nothing itself');
  const note = read('.needs', 'plum');
  assert.deepEqual({ ...note, ts: 0 }, { v: 1, sessionId: SID, ts: 0, type: 'permission_prompt', pane: env.TMUX_PANE });
  assert.ok(note.ts >= from && note.ts <= Date.now(), `${note.ts}`);
  assert.ok(read('plum').ts >= note.ts && read('plum').ts - note.ts < 1000, 'the word comes after it');
  assert.equal(read('plum').noted, true, 'and says that there is a note of it, however late it comes');
  for (const event of ['PostToolUse', 'UserPromptSubmit', 'Stop', 'SubagentStop']) { hook(event, { tool_name: 'Read' }); assert.deepEqual(read('.needs', 'plum'), note, event); }
  assert.equal((fs.statSync(path.join(state, '.needs')).mode & 0o777).toString(8), '700');
  assert.equal((fs.statSync(path.join(state, '.needs', 'plum')).mode & 0o777).toString(8), '600');
  hook('SessionEnd');
  assert.deepEqual([read('.needs', 'plum'), read('plum')], [null, null]);
  assert.deepEqual(fs.readdirSync(path.join(state, '.needs')), []);
});

test('that a session is at rest needs nobody', () => {
  hook('Notification', { notification_type: 'idle_prompt' });
  assert.deepEqual([read('.needs', 'plum'), read('plum').state], [null, 'idle']);
});

test('what only tells something needs nobody: the word before it is kept beside it, and the note of a question that stands is let be', () => {
  const news = ['auth_success', 'elicitation_complete', 'elicitation_response', 'agent_completed', 'quota_auto_resume_fired'];
  const tell = (type, more = {}) => { hook('Notification', { notification_type: type, ...more }); const { state: word, was } = read('plum'); return { word, was }; };
  for (const [event, word] of [['Stop', 'idle'], ['PreToolUse', 'running']]) {
    hook(event, { tool_name: 'Bash' });
    const { ts, noted } = read('plum');
    assert.equal(noted, undefined);
    // The word is what it was before there was a `was`: what is sent waits by it.
    for (const type of news) assert.deepEqual([tell(type), read('.needs', 'plum')], [{ word: 'attention', was: { state: word, ts } }, null], type);
  }
  assert.deepEqual(tell('auth_success', { session_id: SID.replace(/1/g, '9') }), { word: 'attention', was: undefined }, 'that was the word of another conversation');
  hook('Stop');
  assert.equal(read('plum').was, undefined, 'and gone with the next event');

  hook('Notification', { notification_type: 'elicitation_dialog' });
  const note = read('.needs', 'plum');
  const { ts } = read('plum');
  assert.deepEqual([note.type, tell('auth_success'), read('.needs', 'plum')], ['elicitation_dialog', { word: 'attention', was: { state: 'attention', ts, noted: true } }, note]);
  hook('SessionEnd');
});

test('a compaction puts the word back with the time that it was said', () => {
  hook('Notification', { notification_type: 'permission_prompt' });
  const note = read('.needs', 'plum');
  const { ts } = read('plum');
  // While the session is idle. It had been answered with No, of which no hook tells.
  for (let i = 0; i < 2; i++) {
    hook('PreCompact', { trigger: 'auto' });
    hook('SessionStart', { source: 'compact' });
    hook('PostCompact');
    const { state: word, was, noted } = read('plum');
    assert.deepEqual([word, was, noted, read('.needs', 'plum')], ['attention', { state: 'attention', ts, noted: true }, undefined, note], `${i}`);
  }
  hook('PreCompact', { trigger: 'auto' });
  hook('PreCompact', { trigger: 'auto' });
  hook('PostCompact');
  assert.deepEqual(read('plum').was, { state: 'attention', ts, noted: true }, 'told of twice, it is one compaction');
  hook('Stop');
  hook('PreCompact', { trigger: 'auto' });
  hook('PostCompact');
  assert.deepEqual([read('plum').state, read('plum').was], ['idle', undefined]);
  hook('SessionEnd');
});

test('a kind that it does not know is noted with its name, and one without a name without', () => {
  hook('Notification', { notification_type: 'agent_needs_input' });
  assert.equal(read('.needs', 'plum').type, 'agent_needs_input');
  hook('Notification');
  assert.equal(read('.needs', 'plum').type, null);
});

test('of a session in the background the note says that its screen is elsewhere', async () => {
  hook('PreToolUse', { tool_name: 'Bash' });
  // Nothing above such a hook has a pane: what starts it here is gone at once, and it hangs under the first process of all.
  const file = path.join(tmp, 'payload.json');
  fs.writeFileSync(file, JSON.stringify({ session_id: SID, hook_event_name: 'Notification', notification_type: 'permission_prompt' }));
  const { TMUX, TMUX_PANE, ...rest } = env;   // eslint-disable-line no-unused-vars
  execFileSync('/bin/bash', ['-c', `( sleep 0.3; exec '${HOOK}' Notification < '${file}' ) > /dev/null 2>&1 &`], { env: { ...rest, CLAUDE_JOB_DIR: '/srv/jobs/a1b2' } });
  const isJob = () => (read('.needs', 'plum') || {}).bg;
  for (let i = 0; i < 200 && !isJob(); i++) await new Promise((ok) => setTimeout(ok, 50));
  const { bg, sessionId, type, pane } = read('.needs', 'plum');
  assert.deepEqual([bg, sessionId, type, pane], [true, SID, 'permission_prompt', undefined]);
});
