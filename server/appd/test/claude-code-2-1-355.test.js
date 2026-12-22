'use strict';
// Claude Code 2.1.355 (2026-12-22): the screens it redrew that appd reads, pinned to real
// captures from a throwaway session in a neutral folder (test/fixtures/prompts/*-v3-80.txt,
// *-v2-80.txt, test/fixtures/hints/agent-switcher-*-80.txt and test/fixtures/btw/inline-answered-v3-80x24.txt).
// Each test says what 3.30.10 read instead. The 2.1.322 captures keep their own tests.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const pane = require('../lib/pane');
const typing = require('../lib/typing');
const { sideQuestion, overlayUp, overlayGone } = require('../lib/sidequestion');
const { screen } = require('./btw-screens');

const fx = (f) => fs.readFileSync(path.join(__dirname, 'fixtures', f.startsWith('agent-switcher-') ? 'hints' : 'prompts', f), 'utf8').replace(/\n$/, '').split('\n');
const NONE = { shells: 0, monitors: 0, agents: 0, total: 0 };

test('the /model picker with its lowercase footer is the picker (3.30.10: no picker, so the ladder could not use it)', () => {
  const L = fx('model-picker-v3-80.txt');
  assert.strictEqual(pane.modelPickerShown(L), true);
  const rows = pane.parseModelPicker(L);
  assert.deepStrictEqual(rows.map((r) => [r.n, r.label, r.family]), [
    [1, 'Default (recommended)', null],
    [2, 'Opus 5.6', 'opus'],
    [3, 'Fable 5.2', 'fable'],
    [4, 'Sonnet 5.6', 'sonnet'],
    [5, 'Haiku 5.5', 'haiku'],
  ]);
  assert.deepStrictEqual(rows.filter((r) => r.current).map((r) => r.label), ['Haiku 5.5']);
  assert.deepStrictEqual(rows.filter((r) => r.cursor).map((r) => r.label), ['Haiku 5.5']);
  // `▸ More models` ends the run; it is no row and no `… +N models` count.
  assert.deepStrictEqual([rows.more, rows.total], [0, 5]);
});

test('the same picker with a prompt box drawn under it is still not the picker', () => {
  const L = fx('model-picker-v3-80.txt');
  const boxed = [...L, '─'.repeat(80), '❯ ', '─'.repeat(80), '  ⏵⏵ auto mode on (shift+tab to cycle) · ← 1 agent'];
  assert.strictEqual(pane.modelPickerShown(boxed), false);
});

test('Switch model? after `s` reads as the dialog the ladder answers', () => {
  const p = pane.detectPrompt(fx('switch-model-confirm-v2-80.txt'));
  assert.strictEqual(p.question, 'Switch model?');
  assert.deepStrictEqual(p.options.map((o) => o.label), ['Yes, switch to Sonnet 5.6', 'No, go back']);
});

test('the trust dialog asking "Trust this folder?" is the trust dialog (3.30.10: null)', () => {
  const L = fx('trust-dialog-v3-80.txt');
  const d = pane.detectTrustDialog(L);
  assert.ok(d, 'detected');
  assert.strictEqual(d.question, 'Trust this folder?');
  assert.deepStrictEqual(d.options.map((o) => [o.number, o.label, o.selected]), [
    [1, 'No, exit', true],
    [2, 'Yes, I trust this folder', false],
  ]);
  assert.strictEqual(d.unnumbered, true);
  assert.deepStrictEqual(pane.detectPrompt(L), d);
  assert.strictEqual(typing.paneReadyForInput(L).why, 'trust');
});

test('`← 1 agent` is the agent switcher, not background work (3.30.10: one agent on every screen)', () => {
  for (const anywhere of [false, true]) {
    assert.deepStrictEqual(pane.parseBackgroundHint(fx('agent-switcher-idle-80.txt'), { anywhere }), NONE);
    assert.deepStrictEqual(pane.parseBackgroundHint(fx('agent-switcher-shell-80.txt'), { anywhere }),
      { shells: 1, monitors: 0, agents: 0, total: 1 });
  }
});

test('a counted agent that is not the switcher still counts', () => {
  const rule = '─'.repeat(60);
  const hint = (h) => pane.parseBackgroundHint([rule, '❯ ', rule, h]);
  assert.deepStrictEqual(hint('  ⏵⏵ auto mode on · 2 agents · ← 1 agent'), { shells: 0, monitors: 0, agents: 2, total: 2 });
  assert.deepStrictEqual(hint('  ⏸ manual mode on · 1 shell, 1 monitor · ← 3 agents · ↓ to manage'),
    { shells: 1, monitors: 1, agents: 0, total: 2 });
  assert.deepStrictEqual(hint('  ⏵⏵ auto mode on (shift+tab to cycle) · ← for agents'), NONE);
});

test('/exit over a background shell still meets the prompt quitClaude backs out of', () => {
  const d = pane.exitDialog(fx('exit-background-work-v2-80.txt'));
  assert.ok(d, 'detected');
  assert.deepStrictEqual(d.work, ['shell · Run sleep 30 in background']);
  assert.deepStrictEqual(d.prompt.options.map((o) => o.label), ['Exit and stop tasks', 'Move to background and exit', 'Stay']);
});

test('the inline side question, its footer lowercase and a named rule under its echo, is read (3.30.10: null)', () => {
  const L = screen('inline-answered-v3-80x24');
  const s = sideQuestion(L);
  assert.ok(s, 'read');
  assert.deepStrictEqual([s.question, s.answer, s.answering, s.cut], ['what is two plus two', 'Four.', false, false]);
  assert.strictEqual(overlayUp(L), true);
  assert.strictEqual(overlayGone(L), false);
});

test('the prompt box coming back under a named rule reads as the overlay gone (3.30.10: never)', () => {
  const L = fx('agent-switcher-idle-80.txt');
  assert.strictEqual(overlayUp(L), false);
  assert.strictEqual(overlayGone(L), true);
});

test('a session preview skips the named top rule and the /buddy hint (3.30.10: the rule headlined it)', () => {
  assert.deepStrictEqual(pane.previewLines(fx('agent-switcher-idle-80.txt')),
    ['❯ Reply with exactly: pong', '● pong', '✻ Cooked for 0s · done 10:37 AM']);
  const rule = '─'.repeat(60);
  const L = ['● the answer', '', `${' '.repeat(54)}/buddy`, `${'─'.repeat(51)} lane-name ─`, '❯ ', rule,
    '  ⏵⏵ auto mode on (shift+tab to cycle) · ← 1 agent'];
  assert.deepStrictEqual(pane.previewLines(L), ['● the answer']);
  // A rule with words in it that is not the box's top is still content.
  assert.deepStrictEqual(pane.previewLines(['── a heading someone wrote ──', '● ok']), ['── a heading someone wrote ──', '● ok']);
});
