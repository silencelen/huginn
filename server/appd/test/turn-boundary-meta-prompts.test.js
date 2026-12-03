'use strict';
// D13 re-check: the turn-boundary rule for a local command's meta note
// (typing.localCommandNote). Shapes are 2.1.322's, learned from real
// transcripts on a host (never read here): a peer message and a scheduled
// prompt are meta `user` records WITH turn fields; the /rename and /context
// notes have none and sit straight behind the command's output.

const { test } = require('node:test');
const assert = require('node:assert');
const typing = require('../lib/typing');

const rec = (o) => `${JSON.stringify(o)}\n`;
const sid = '00000000-0000-4000-8000-000000000001';
const turn = rec({ type: 'user', message: { role: 'user', content: 'hello' }, sessionId: sid })
  + rec({ type: 'assistant', message: { role: 'assistant', content: [{ type: 'text', text: 'hi' }], stop_reason: 'end_turn' }, sessionId: sid })
  + rec({ type: 'system', subtype: 'turn_duration', durationMs: 900, sessionId: sid });
const out = (text) => rec({ type: 'system', subtype: 'local_command', level: 'info', isMeta: false, sessionId: sid,
  content: `<local-command-stdout>${text}</local-command-stdout>` });
const cmd = (name, args) => rec({ type: 'system', subtype: 'local_command', level: 'info', isMeta: false, sessionId: sid,
  content: `<command-name>/${name}</command-name>\n<command-message>${name}</command-message>\n<command-args>${args}</command-args>` });
const note = (text) => rec({ type: 'user', isMeta: true, sessionId: sid, message: { role: 'user', content: text } });
const renamed = (n) => rec({ type: 'custom-title', customTitle: n, sessionId: sid }) + rec({ type: 'agent-name', agentName: n, sessionId: sid })
  + cmd('rename', n) + out(`Session renamed to: ${n}`)
  + note(`<system-reminder>\nThe user named this session "${n}". This may indicate the session's focus or intent.\n</system-reminder>`);
const peer = rec({ type: 'user', isMeta: true, sessionId: sid, origin: { kind: 'peer' }, promptSource: 'peer', turnOrigin: 'queued',
  turnPosition: 'start', queueSkipAttachments: true, queueSkipSlashCommands: true,
  message: { role: 'user', content: 'Another Claude session sent a message: <cross-session-message>do the thing</cross-session-message>' } });
const scheduled = rec({ type: 'system', subtype: 'scheduled_task_fire', sessionId: sid })
  + rec({ type: 'user', isMeta: true, sessionId: sid, promptSource: 'scheduled', turnOrigin: 'scheduled', turnPosition: 'start',
    queuePriority: 'later', queueSkipAttachments: true, queueSkipSlashCommands: true, scheduledTaskId: 't1',
    message: { role: 'user', content: 'check the build' } });

test('control: idle after a /rename', () => {
  assert.equal(typing.boundaryFromTail(turn + renamed('api-refactor')).idle, true);
});
test('control: idle after /context', () => {
  assert.equal(typing.boundaryFromTail(turn + cmd('context', '') + out('Context Usage') + note('## Context Usage\n**Model:** x')).idle, true);
});
test('a /rename then a typed prompt reads as a turn', () => {
  const b = typing.boundaryFromTail(turn + renamed('main') + rec({ type: 'user', message: { role: 'user', content: 'go on' }, sessionId: sid }));
  assert.equal(b.idle, false);
});
test('a /rename then a peer message reads as a turn', () => {
  assert.equal(typing.boundaryFromTail(turn + renamed('main') + peer).idle, false);
});
test('a peer message straight behind a command output reads as a turn', () => {
  assert.equal(typing.boundaryFromTail(turn + cmd('model', 'opus') + out('Set model to opus') + peer).idle, false);
});
test('a scheduled prompt straight behind /context reads as a turn', () => {
  assert.equal(typing.boundaryFromTail(turn + cmd('context', '') + out('Context Usage') + note('## Context Usage') + scheduled).idle, false);
});
test('a tail cut inside the line before the note: never idle on the note alone', () => {
  const full = turn + renamed('main');
  const lines = full.split('\n');
  const noteAt = lines.length - 2;
  const cut = `${lines[noteAt - 1].slice(30)}\n${lines[noteAt]}\n`;
  assert.notEqual(typing.boundaryFromTail(cut).idle, true);
});
test('a /rename during a running turn (tool_use before it) reads as a turn', () => {
  const mid = rec({ type: 'user', message: { role: 'user', content: 'refactor' }, sessionId: sid })
    + rec({ type: 'assistant', message: { role: 'assistant', content: [{ type: 'tool_use', id: 't', name: 'Bash', input: {} }], stop_reason: 'tool_use' }, sessionId: sid });
  assert.equal(typing.boundaryFromTail(turn + mid + renamed('main')).idle, false);
});
