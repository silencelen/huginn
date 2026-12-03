'use strict';
// D13 hostile check, pure half. Each test here is RED on a defect at a9a3265f.
//
// SAFETY: pure. No daemon, no tmux, no file outside the module under test.

const { test } = require('node:test');
const assert = require('node:assert');

const rt = require('../lib/runtime');
const typing = require('../lib/typing');

const ID = '3f2a9c1e-5b7d-4e8f-9a0b-1c2d3e4f5a6b';

// ---------------------------------------------------------------- replayArgs
// Claude Code's parser (commander) gives a REQUIRED-value option the next word
// whatever it looks like: `--append-system-prompt '-no emojis'` is a system
// prompt of "-no emojis". withoutName reads that value as `-n` + "o emojis"
// and strips it, so the option swallows the NEXT word instead and the word
// after that becomes a positional prompt: the relaunch types a prompt nobody
// sent. Before D13 (no name to put back) the same argv replayed intact.
test('the replay never eats the value of another flag that happens to start with -n', () => {
  const argv = ['--append-system-prompt', '-no emojis in commit messages', '--effort', 'high'];
  assert.deepStrictEqual(rt.replayArgs(argv, ID), ['--resume', ID, ...argv], 'without a name: intact');
  assert.deepStrictEqual(rt.replayArgs(argv, ID, { name: 'main' }), ['--resume', ID, '--name', 'main', ...argv],
    'with a name only the name flags may change');
});

test('the replay never leaves a value-taking flag without its value (claude would exit to a bare shell)', () => {
  // `--model -n`: commander gives --model the value "-n"; `x` is a prompt word.
  const argv = ['--model', '-n', 'x'];
  const out = rt.replayArgs(argv, ID, { name: 'main' });
  assert.notEqual(out[out.length - 1], '--model', `--model lost its value: ${JSON.stringify(out)}`);
});

// ------------------------------------------------- the queued /rename's records
// What Claude Code 2.1.322 appends for `/rename b`, measured live on a private
// tmux server (D13 check, 12-02): the title records, two system/local_command
// records, and a META user record carrying a system-reminder. No turn runs and
// no Stop hook fires. The session is idle, at an empty composer.
function afterRename(name) {
  return [
    { type: 'user', message: { role: 'user', content: 'hello' }, sessionId: ID },
    { type: 'assistant', message: { role: 'assistant', content: [{ type: 'text', text: 'hi' }], stop_reason: 'end_turn' }, sessionId: ID },
    { type: 'system', subtype: 'turn_duration', durationMs: 900, sessionId: ID },
    { type: 'custom-title', customTitle: name, sessionId: ID },
    { type: 'agent-name', agentName: name, sessionId: ID },
    { type: 'mode', mode: 'normal', sessionId: ID },
    { type: 'permission-mode', permissionMode: 'default', sessionId: ID },
    { type: 'session-owner', sessionId: ID },
    { type: 'system', subtype: 'local_command', level: 'info', isMeta: false, sessionId: ID,
      content: `<command-name>/rename</command-name>\n            <command-message>rename</command-message>\n            <command-args>${name}</command-args>` },
    { type: 'system', subtype: 'local_command', level: 'info', isMeta: false, sessionId: ID,
      content: `<local-command-stdout>Session renamed to: ${name}</local-command-stdout>`, commandRun: { command: 'rename', args: name } },
    { type: 'user', isMeta: true, promptId: 'p1', sessionId: ID,
      message: { role: 'user', content: `<system-reminder>\nThe user named this session "${name}". This may indicate the session's focus or intent.\n</system-reminder>` } },
  ].map((r) => JSON.stringify(r)).join('\n') + '\n';
}

test('after the queued /rename is delivered, the session still reads as between turns', () => {
  // The automated lane (huginn-appd.js checkGates -> transcriptBoundary) and the
  // restart hold (restartHold: gate.idle === false -> 'running') both read this.
  // Mid-turn here holds every later automated send until it is dropped at ten
  // minutes, and holds a restart, on a session that is sitting idle.
  const b = typing.boundaryFromTail(afterRename('b'));
  assert.equal(b.idle, true, `read as ${JSON.stringify(b)}`);
});
