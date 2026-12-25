'use strict';
// The rows of the account question are the person's e-mail addresses. The apps have them from the daemon itself.
// A push and a Telegram message go through other people's servers, and the journal is kept: those have none of them.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const { lift, between, SRC } = require('./appd-lift');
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

test('the journal says what was answered word for word, and leaves out only an address', () => {
  // Every line that says so, run as it stands over the answer to one question or the other.
  const lines = SRC.match(/log\(`(?:answer|questions): .*`\)/g).filter((l) => /label/i.test(l));
  assert.equal(lines.length, 7, lines.join('\n'));
  const said = (line, labels) => {
    const heard = [];
    const row = { number: 2, label: labels[0] };
    new Function('log', 'typing', 'name', 'option', 'chosen', 'row', 'desired', 'labels', 'labelsOf', 'q', line)(
      (l) => heard.push(l), typing, 'build', 2, row, row, [1, 2], labels, () => labels, { kind: 'permission', toolName: 'Bash' });
    return heard[0];
  };
  const labelsIn = (name) => paneLib.detectPrompt(capture(name)).options.map((o) => o.label);
  const account = labelsIn('account-dialog-80');
  for (const line of lines) {
    const cut = Number(/\.slice\(0, (\d+)\)/.exec(line)[1]);
    for (const label of [...labelsIn('bash-permission-80'), "Yes, and don't ask again for npx tool@1.2.3", "Yes, and don't ask again for ssh me@box", 'Yes, for npx @scope/tool@latest']) {
      assert.ok(said(line, [label]).endsWith(` (${label.slice(0, cut)})`), said(line, [label]));
    }
    assert.ok(said(line, [account[2]]).endsWith(' (Copy to … and continue)'), said(line, [account[2]]));
    // One that stands where the line is cut leaves nothing of itself there.
    const long = account[3].replace('alex.placeho', `alex.placeho${'.of.the.long.name'.repeat(3)}`);
    for (const label of [account[3], long]) assert.ok(said(line, [label]).endsWith(" (Continue, and don't ask again for … → …)"), said(line, [label]));
  }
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

test('nor does a line about what the box holds have one: the question\'s rows are read as a box, too', () => {
  const holds = typing.composerText(ACCOUNT, { dropGhost: true });
  assert.match(holds, ADDRESS);
  const said = [typing.draftHeldLogLine('build', holds), typing.emptyBoxHeldLogLine('build', holds), typing.draftOverdueLogLine('build', 60_000, holds)];
  // The daemon's own line, run as it stands.
  new Function('log', 'typing', 'name', 'gaveUp', 'gate', between('log(`typing: ${name}: ${gaveUp}', ');\n'))((l) => said.push(l), typing, 'build', 'gave up', { composerHolds: holds });
  assert.equal(said.length, 4);
  for (const line of said) {
    assert.match(line, /\| composer: Exit Claude Code Change login Copy to … and continue/);
    assert.doesNotMatch(line, ADDRESS);
  }
  // Cut by the pane's edge it is one still, and everything else is there word for word.
  assert.match(typing.draftHeldLogLine('build', 'write to sam.placeho@exam\n  ple.org about me@host:~$ and tool@1.2.3 today'), /composer: write to … ple\.org about me@host:~\$ and tool@1\.2\.3 today$/);
});
