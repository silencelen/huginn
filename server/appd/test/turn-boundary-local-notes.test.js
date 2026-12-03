'use strict';
// A note a LOCAL command leaves for the model's next turn is not a turn.
//
// `/rename` and `/context` (Claude Code 2.1.3xx) run without the model and then
// append one `user` record with `isMeta: true`, right behind the command's own
// output record: "The user named this session …" for /rename, the context
// report for /context. Nothing runs on it until the person's next prompt, but
// read as the last conversational record it made an idle session read as
// mid-turn: every later automated send waited and was dropped at ten minutes,
// and the restart hold said 'running'. Both sides are pinned here: a meta
// record that DOES start or belong to a turn (a peer's message, a background
// task's notice, a skill's text, a hook's reminder, a scheduled prompt) still
// reads as one, and so does a real prompt typed after the note.
//
// The record shapes were read off real 2.1.3xx transcripts (fields, not
// content); the fixtures below are synthetic.
//
// SAFETY: pure. No daemon, no tmux, no file.

const { test } = require('node:test');
const assert = require('node:assert');

const t = require('../lib/typing');

const SID = '3f2a9c1e-5b7d-4e8f-9a0b-1c2d3e4f5a6b';
const line = (o) => JSON.stringify({ sessionId: SID, ...o });
const tail = (...recs) => `${recs.map(line).join('\n')}\n`;

const prompt = (text) => ({ type: 'user', message: { role: 'user', content: text }, promptId: 'p0' });
const answer = { type: 'assistant', message: { role: 'assistant', content: [{ type: 'text', text: 'done' }], stop_reason: 'end_turn' } };
const toolUse = { type: 'assistant', message: { role: 'assistant', content: [{ type: 'tool_use', id: 't1', name: 'Bash', input: {} }], stop_reason: 'tool_use' } };
const turnEnd = { type: 'system', subtype: 'turn_duration', durationMs: 900 };
const bookkeeping = [{ type: 'ai-title', aiTitle: 'Fix the login page' }, { type: 'mode', mode: 'normal' }];

// The 2.1.3xx local command shape: two system/local_command records.
const cmdName = (cmd, args = '') => ({ type: 'system', subtype: 'local_command', level: 'info', isMeta: false,
  content: `<command-name>/${cmd}</command-name>\n            <command-message>${cmd}</command-message>\n            <command-args>${args}</command-args>` });
const cmdOut = (cmd, out, args = '') => ({ type: 'system', subtype: 'local_command', level: 'info', isMeta: false,
  content: `<local-command-stdout>${out}</local-command-stdout>`, commandRun: { command: cmd, args } });
// The notes, with the fields the real ones carry (isMeta, promptId) and nothing else.
const renameNote = (name) => ({ type: 'user', isMeta: true, promptId: 'p1',
  message: { role: 'user', content: `<system-reminder>\nThe user named this session "${name}". This may indicate the session's focus or intent.\n</system-reminder>` } });
const contextNote = { type: 'user', isMeta: true, promptId: 'p2',
  message: { role: 'user', content: '## Context Usage\n\n**Model:** a-model\n**Tokens:** 12.3k / 200k (6%)\n' } };
const renameRecords = (name) => [
  { type: 'custom-title', customTitle: name }, { type: 'agent-name', agentName: name },
  { type: 'mode', mode: 'normal' }, { type: 'permission-mode', permissionMode: 'default' }, { type: 'session-owner' },
  cmdName('rename', name), cmdOut('rename', `Session renamed to: ${name}`, name), renameNote(name),
];

// Meta records that START or belong to a turn, with the fields 2.1.3xx gives them.
const peerMessage = { type: 'user', isMeta: true, promptId: 'p3', promptSource: 'system', origin: { kind: 'peer', name: 'api-refactor' },
  turnOrigin: 'queued', turnPosition: 'start', queueSkipAttachments: true, queueSkipSlashCommands: true, permissionMode: 'default',
  message: { role: 'user', content: 'Another Claude session sent a message: <cross-session-message from="api-refactor">ping</cross-session-message>' } };
const idleNotice = { type: 'user', isMeta: true, promptId: 'p4', promptSource: 'system', turnOrigin: 'queued', turnPosition: 'start', queuePriority: 'next',
  message: { role: 'user', content: '[Cross-session idle notice] "api-refactor", which you asked to be notified about, is idle now.' } };
const taskNotice = { type: 'user', isMeta: true, promptId: 'p5', origin: { kind: 'task-notification', producer: 'session-task' },
  message: { role: 'user', content: '[SYSTEM NOTIFICATION - NOT USER INPUT] A background task finished.' } };
const skillText = { type: 'user', isMeta: true, promptId: 'p6', sourceToolUseID: 't9', turnCompanion: true,
  message: { role: 'user', content: [{ type: 'text', text: 'Base directory for this skill: /srv/skills/x\n\nDo the thing.' }] } };
const hookReminder = { type: 'user', isMeta: true, promptId: 'p7',
  message: { role: 'user', content: '<system-reminder>\nUserPromptSubmit hook additional context: keep it short\n</system-reminder>' } };

const idle = (s) => t.boundaryFromTail(s).idle;

test('a /rename after a finished turn leaves the session between turns (the measured 2.1.322 tail)', () => {
  assert.equal(idle(tail(prompt('hello'), answer, turnEnd, ...renameRecords('api-refactor'))), true);
  // Two renames in a row, the second right behind the first one's note.
  assert.equal(idle(tail(prompt('hello'), answer, turnEnd, ...renameRecords('a'), ...renameRecords('b'))), true);
  // The ai-title and other bookkeeping after it change nothing.
  assert.equal(idle(tail(prompt('hello'), answer, turnEnd, ...renameRecords('a'), ...bookkeeping)), true);
});

test('a /context report after a finished turn leaves the session between turns', () => {
  assert.equal(idle(tail(prompt('hello'), answer, turnEnd, cmdName('context'), cmdOut('context', 'Context usage shown'), contextNote)), true);
  // The same note after the older user-record shape of a local command.
  const oldOut = { type: 'user', message: { role: 'user', content: '<local-command-stdout>Context usage shown</local-command-stdout>' } };
  const oldIn = { type: 'user', message: { role: 'user', content: '<command-name>/context</command-name>' } };
  assert.equal(idle(tail(prompt('hello'), answer, turnEnd, oldIn, oldOut, contextNote)), true);
});

test('a /rename or /context run while a turn is working leaves it working', () => {
  assert.equal(idle(tail(prompt('refactor the parser'), toolUse, ...renameRecords('a'))), false);
  assert.equal(idle(tail(prompt('refactor the parser'), cmdName('context'), cmdOut('context', 'x'), contextNote)), false);
});

test('a real prompt typed after the note is a turn start', () => {
  const b = t.boundaryFromTail(tail(prompt('hello'), answer, turnEnd, ...renameRecords('a'), prompt('now fix the tests')));
  assert.deepEqual(b, { idle: false, lastKind: 'user', unknown: false });
  assert.equal(idle(tail(prompt('hello'), answer, turnEnd, cmdName('context'), cmdOut('context', 'x'), contextNote, prompt('go on'))), false);
});

test('a real prompt that follows a meta reminder (hook context) is a turn start, and so is the reminder behind a prompt', () => {
  assert.equal(idle(tail(answer, turnEnd, hookReminder, prompt('fix the login page'))), false);
  assert.equal(idle(tail(answer, turnEnd, prompt('fix the login page'), hookReminder)), false);
  // A reminder after a local command but with a prompt behind it: the prompt answers.
  assert.equal(idle(tail(answer, turnEnd, cmdName('rename', 'a'), cmdOut('rename', 'x', 'a'), renameNote('a'), hookReminder, prompt('go'))), false);
});

test('a meta record that starts a turn is a turn, also right behind a local command\'s output', () => {
  for (const [what, rec] of [['a peer message', peerMessage], ['an idle notice', idleNotice], ['a task notice', taskNotice]]) {
    // After a finished turn (with the queue's own records between, as measured).
    assert.equal(idle(tail(answer, turnEnd, { type: 'queue-operation', operation: 'enqueue' }, { type: 'queue-operation', operation: 'dequeue' }, rec)), false, what);
    // Straight behind a local command's output (measured once for a peer message after /model).
    assert.equal(idle(tail(answer, turnEnd, cmdName('rename', 'a'), cmdOut('rename', 'x', 'a'), rec)), false, `${what} right after a /rename`);
    const oldOut = { type: 'user', message: { role: 'user', content: '<local-command-stdout>Set model to x</local-command-stdout>' } };
    assert.equal(idle(tail(answer, turnEnd, { type: 'user', message: { role: 'user', content: '<command-name>/model</command-name>' } }, oldOut, rec)), false, `${what} right after an old-shape /model`);
    // And behind the /rename's own note.
    assert.equal(idle(tail(answer, turnEnd, ...renameRecords('a'), rec)), false, `${what} after the /rename note`);
  }
  // A scheduled prompt fires as a meta record behind its own system record.
  assert.equal(idle(tail(answer, turnEnd, { type: 'system', subtype: 'scheduled_task_fire' }, { ...idleNotice, message: { role: 'user', content: 'hourly check' } })), false);
  // A skill's text rides behind the prompt that named it.
  assert.equal(idle(tail(answer, turnEnd, prompt('<command-message>x</command-message>\n<command-name>/x</command-name>'), skillText)), false);
});

test('only a note STRAIGHT behind the command\'s output, with no turn fields, is stepped over', () => {
  // Anything between the output and the note: not provably the command's.
  assert.equal(idle(tail(answer, turnEnd, cmdName('context'), cmdOut('context', 'x'), { type: 'queue-operation', operation: 'enqueue' }, contextNote)), false);
  // Behind the command's NAME record (no output yet): not its note.
  assert.equal(idle(tail(answer, turnEnd, cmdName('context'), contextNote)), false);
  // A note carrying any field a turn's prompt carries is read as that prompt.
  for (const k of ['origin', 'promptSource', 'turnOrigin', 'turnPosition', 'turnCompanion', 'sourceToolUseID', 'queuePriority']) {
    assert.equal(idle(tail(answer, turnEnd, cmdName('rename', 'a'), cmdOut('rename', 'x', 'a'), { ...renameNote('a'), [k]: 'x' })), false, k);
  }
  // A note whose output record fell outside the window (a cut first line) cannot be proved.
  const cut = line(cmdOut('rename', 'x', 'a')).slice(20);
  assert.equal(idle(`${cut}\n${line(renameNote('a'))}\n`), false);
  // Not a meta record: an ordinary user record behind an output is a prompt.
  assert.equal(idle(tail(answer, turnEnd, cmdName('context'), cmdOut('context', 'x'), prompt('hello'))), false);
});

test('the note is skipped in place: the verdict is whatever came before the command', () => {
  // The command ran after an api-error stall: still idle (the stall ended the turn).
  const stall = { type: 'assistant', isApiErrorMessage: true, message: { role: 'assistant', content: [{ type: 'text', text: 'limit' }] } };
  assert.deepEqual(t.boundaryFromTail(tail(prompt('x'), stall, ...renameRecords('a'))), { idle: true, lastKind: 'assistant', unknown: false });
  // Nothing conversational before it in the window: unknown (the caller widens), never idle.
  assert.deepEqual(t.boundaryFromTail(tail(...renameRecords('a'))), { idle: false, lastKind: null, unknown: true });
});
