'use strict';
// The rows of the account question are the person's e-mail addresses. The apps have them from the daemon itself.
// A push and a Telegram message go through other people's servers, and the journal is kept: those have none of them.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const { lift, SRC } = require('./appd-lift');
const alertsLib = require('../lib/alerts');
const clientsLib = require('../lib/clients');
const paneLib = require('../lib/pane');
const questionsLib = require('../lib/questions');
const typing = require('../lib/typing');
const { digest } = require('../lib/watch');

const capture = (name) => fs.readFileSync(path.join(__dirname, 'fixtures', 'prompts', `${name}.txt`), 'utf8').replace(/\n$/, '').split('\n');
const ACCOUNT = capture('account-dialog-80');
const ADDRESS = /placeho/;

/** What is sent when a session that was working shows [lines] and waits for an answer: the pushes and the Telegram messages. */
async function announced(lines) {
  const sent = { pushes: [], messages: [], journal: [] };
  let saved = { enabled: true, mode: 'always', sent: {}, prev: null, delivered: 0, lastAt: null };
  let state = 'running';
  const { fns } = lift(['alertTickInner'], {
    ...alertsLib, clientsLib, clientState: clientsLib.emptyState(), questionsLib, digest,
    restarts: new Map(), log: (...a) => sent.journal.push(a.join(' ')),
    listSessions: async () => [{ name: 'build', state, attachedClients: 0, project: null }],
    chatStates: () => [], chatAsksNow: () => ({}), headroomFacts: () => ({}), questionsFor: () => [],
    captureScreen: async () => ({ lines }), accountDialogUp: paneLib.accountDialogUp,
    promptFor: (name, l) => { const p = paneLib.detectPrompt(l); return { prompt: p && { ...p, fingerprint: paneLib.promptFingerprint(p) } }; },
    deliverPush: async (a) => { sent.pushes.push(JSON.parse(JSON.stringify(a))); return { sent: 1 }; },
    deliverTelegram: async (text) => { sent.messages.push(text); return true; },
    loadAlertState: () => saved, saveAlertState: (st) => { saved = JSON.parse(JSON.stringify(st)); },
  });
  await fns.alertTickInner(saved);
  state = 'attention';
  await fns.alertTickInner(saved);
  return sent;
}

test('a push and a Telegram message say that it asks about the account, in words of ours', async () => {
  const { pushes, messages, journal } = await announced(ACCOUNT);
  assert.equal(pushes.length, 1);
  assert.equal(messages.length, 1);
  const [push] = pushes;
  assert.deepEqual([push.kind, push.subject, push.title], ['session_attention', 'build', 'build needs you']);
  assert.match(push.text, /^Claude Code session build .*\baccount\b.*\.$/);
  assert.ok(messages[0].includes('build needs you') && messages[0].includes(push.text), messages[0]);
  assert.deepEqual([push.options, push.fingerprint], [undefined, undefined], 'no buttons: their words are the rows');
  assert.doesNotMatch(JSON.stringify({ pushes, messages, journal }), ADDRESS);
});

test('any other question goes out with its rows, to be answered from the notification', async () => {
  for (const name of ['bash-permission-80', 'trust-dialog-v3-80']) {
    const { pushes: [push], messages: [message] } = await announced(capture(name));
    const { options } = paneLib.detectPrompt(capture(name));
    assert.deepEqual(push.options, options.map(({ number, label }) => ({ number, label })), name);
    assert.ok(push.fingerprint, name);
    for (const { label } of options) assert.ok(message.includes(label), `${name}: ${label}`);
  }
});

test('the journal has the number of what was answered, whatever the question', () => {
  const lines = SRC.match(/log\(`(?:answer|questions): .*`\)/g);
  assert.ok(lines.length >= 7, `${lines.length} lines`);
  for (const line of lines) assert.doesNotMatch(line, /label/i, line);
});

test('nor are the addresses among the rows of the pane that the journal has with a message that was not sent', () => {
  const held = { why: 'a dialog opened before the Enter', blockedBy: 'modal' };
  for (const [what, lines] of Object.entries({
    'the question': ACCOUNT,
    'Claude Code\'s exit lines under it': [...ACCOUNT, 'Resume this session with:', 'claude --resume 0123'],
    'its rows wrapped in a narrow pane': ['  Started as    alex.placeho@exam', '  ple.net', '    Exit Claude Code', '    Copy to', '    sam.placeho@example.org', '    and continue'],
  })) {
    for (const line of [typing.enterHeldLogLine('build', held, lines), typing.pasteLostLogLine('build', 3000, lines), typing.submitStalledLogLine('build', 1000, lines)]) {
      assert.doesNotMatch(line, ADDRESS, what);
      assert.match(line, /\| pane: .*(Copy to|Exit Claude Code|and continue)/, `${what}: what was there is still said`);
    }
  }
  assert.match(typing.paneTail(['● done', 'root@box:~# ', '[me@box proj]$ ']), /root@box:~# \| \[me@box proj\]\$$/, 'a shell\'s prompt is no address');
});
