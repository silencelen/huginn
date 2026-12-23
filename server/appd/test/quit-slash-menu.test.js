'use strict';
// The restart's quit and Claude Code's slash-command menu (appd 3.30.12), on real captures of
// /exit typed into an idle box, 80x24, a throwaway in a neutral folder (test/fixtures/slash-menu):
// the inline renderer draws the menu UNDER the box (where 3.30.11 read its highlighted row as a
// dialog's and never pressed the Enter), the fullscreen renderer draws it above.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const typing = require('../lib/typing');
const { stripAnsi } = require('../lib/pane');

const fx = (f) => fs.readFileSync(path.join(__dirname, 'fixtures', 'slash-menu', f), 'utf8').replace(/\n$/, '').split('\n');
const INLINE = ['exit-inline-v322-80x24.txt', 'exit-inline-v355-80x24.txt', 'exit-inline-v355-100x32.txt'];
const FULLSCREEN = ['exit-fullscreen-v322-80x24.txt', 'exit-fullscreen-v355-80x24.txt'];
const MODAL = { blockedBy: 'modal', why: 'a dialog opened before the Enter' };
const at = (L, re) => L.findIndex((l) => re.test(stripAnsi(l)));
const HEAD_RE = /^ {2}❯ \/exit {2,}Exit the CLI$/;

test('inline: the menu under a box holding /exit is found, and with it blanked the Enter goes (3.30.11: a dialog)', () => {
  for (const f of INLINE) {
    const L = fx(f);
    assert.deepStrictEqual(typing.enterRefusal(L, '/exit', { hadComposer: true }), MODAL, `${f}: read as it is`);
    const head = at(L, HEAD_RE);
    const menu = typing.slashMenuUnderBox(L, '/exit');
    assert.ok(menu, `${f}: the menu`);
    assert.strictEqual(menu.from, head, f);
    assert.ok(menu.to >= head + 3, `${f}: the rows after the highlighted one are the menu's too`);
    const clean = typing.withoutSlashMenu(L, '/exit');
    assert.strictEqual(clean.length, L.length, f);
    // Only the menu's rows are blank; every row above is untouched, the box with them.
    for (let k = 0; k < L.length; k++) {
      if (k >= menu.from && k <= menu.to) assert.strictEqual(clean[k], '', `${f} row ${k}`);
      else assert.strictEqual(clean[k], L[k], `${f} row ${k}`);
    }
    assert.strictEqual(typing.composerText(clean, { dropGhost: true }), '/exit', f);
    assert.strictEqual(typing.enterRefusal(clean, '/exit', { hadComposer: true }), null, f);
  }
});

test('fullscreen: the menu drawn above the box is not under it, and the screen already reads as the box', () => {
  for (const f of FULLSCREEN) {
    const L = fx(f);
    assert.ok(at(L, HEAD_RE) >= 0, `${f}: the menu is on the screen`);
    assert.strictEqual(typing.slashMenuUnderBox(L, '/exit'), null, f);
    assert.strictEqual(typing.withoutSlashMenu(L, '/exit'), L, f);
    assert.strictEqual(typing.composerText(L, { dropGhost: true }), '/exit', f);
    assert.strictEqual(typing.enterRefusal(L, '/exit', { hadComposer: true }), null, f);
  }
});

test('only a bare command, and only the one highlighted: anything else is not this menu', () => {
  const L = fx('exit-inline-v355-80x24.txt');
  for (const cmd of ['/export', '/context', '/exit now', 'exit', '', null, undefined, '/Exit']) {
    assert.strictEqual(typing.slashMenuUnderBox(L, cmd), null, String(cmd));
    assert.strictEqual(typing.withoutSlashMenu(L, cmd), L, String(cmd));
  }
  assert.strictEqual(typing.slashMenuUnderBox(null, '/exit'), null);
});

test('the box holding more than /exit, or no whole box above the menu, is not this menu', () => {
  const L = fx('exit-inline-v355-80x24.txt');
  const head = at(L, HEAD_RE);
  const swap = (k, row) => L.map((l, i) => (i === k ? row : l));
  for (const [what, M] of [
    ['more in the box', swap(head - 2, '❯ /exit now')],
    ['a person\'s words in the box', swap(head - 2, '❯ please /exit')],
    ['no top rule', swap(head - 3, 'some text the box does not have')],
    ['no bottom rule', swap(head - 1, '  a row where the rule was')],
  ]) {
    assert.strictEqual(typing.slashMenuUnderBox(M, '/exit'), null, what);
    // Not the menu: the very same lines come back, so the Enter decides exactly as 3.30.11 did.
    assert.strictEqual(typing.withoutSlashMenu(M, '/exit'), M, what);
  }
  // The box holding more than /exit is still refused, as before.
  assert.notStrictEqual(typing.enterRefusal(swap(head - 2, '❯ /exit now'), '/exit', { hadComposer: true }), null);
});

test('a dialog, a footer, a numbered or option row under or after the menu: not this menu, and the Enter still holds', () => {
  const L = fx('exit-inline-v355-80x24.txt');
  const head = at(L, HEAD_RE);
  const after = (rows) => [...L.slice(0, head + 4), ...rows, ...L.slice(head + 4 + rows.length)];
  const swap = (k, row) => L.map((l, i) => (i === k ? row : l));
  const col = (t) => `${' '.repeat(36)}${t}`;
  for (const [what, M] of [
    ['a footer after it', after(['  Enter to confirm · Esc to cancel'])],
    ['a numbered row after it', after(['  ❯ 1. Yes, and don\'t ask again'])],
    ['an option row with no slash', swap(head + 1, '    Yes, allow once                 Run it')],
    ['a permission question', after(['  Do you want to proceed?', '  ❯ 1. Yes', '    2. No'])],
    ['a working row', after(['✻ Thinking… (2s · esc to interrupt)'])],
    // The hostile review's probes (2026-12-22): rows indented like a wrapped line, or behind a
    // command and its gap, that are a dialog's.
    ['a permission question six deep', after(['      Do you want to proceed?', '      ❯ 1. Yes', '        2. No', '      Enter to confirm · Esc to cancel'])],
    ['an option behind a command row', swap(head + 1, '    /yes                            ❯ 1. Yes, allow once')],
    ['a numbered option behind a command row', swap(head + 1, '    /yes                            1. Yes, allow once')],
    ['an option right under the head', swap(head + 1, '      ❯ 1. Yes')],
    ['an option in the description column', after([col('❯ 1. Yes')])],
    ['a footer in the description column', after([col('Enter to confirm · Esc to cancel')])],
    ['a description two columns out', swap(head + 1, '    /context                          Show what fills the context')],
    ['a wrapped line two columns out', swap(head + 3, `  ${L[head + 3]}`)],
    ['a row the head\'s description column does not start', swap(head + 1, '    /context  Show what fills the context')],
  ]) {
    assert.strictEqual(typing.slashMenuUnderBox(M, '/exit'), null, what);
    // Not the menu: the very same lines come back, so the Enter decides exactly as 3.30.11 did.
    assert.strictEqual(typing.withoutSlashMenu(M, '/exit'), M, what);
  }
  // A dialog after the menu still holds the Enter, as it did.
  for (const rows of [['  Enter to confirm · Esc to cancel'], ['  Do you want to proceed?', '  ❯ 1. Yes', '    2. No']]) {
    assert.deepStrictEqual(typing.enterRefusal(after(rows), '/exit', { hadComposer: true }), MODAL, rows.join(' / '));
  }
  // The wrapped line the capture really has sits in the description column (the probe above moves it).
  assert.match(stripAnsi(L[head + 3]), /^ {36}\S/, 'the capture\'s wrapped line, in the head\'s column');
  // Claude Code's own /exit prompt over background work, drawn in the menu's place: never the menu.
  const ask = fs.readFileSync(path.join(__dirname, 'fixtures', 'prompts', 'exit-background-work-v2-80.txt'), 'utf8').replace(/\n$/, '').split('\n');
  assert.strictEqual(typing.slashMenuUnderBox(ask, '/exit'), null, 'the background-work prompt');
});

test('the lowest head is the live menu: a head-shaped row, or a whole older box and menu, higher up does not hide it', () => {
  const L = fx('exit-inline-v355-80x24.txt');
  const head = at(L, HEAD_RE);
  // A reply quoting a pane: the head's row, two rows from the top.
  const quoted = L.map((l, i) => (i === 1 ? '  ❯ /exit                           Exit the CLI' : l));
  const q = typing.slashMenuUnderBox(quoted, '/exit');
  assert.ok(q, 'found under a quoted head');
  assert.strictEqual(q.from, head);
  // An older frame of the box and its menu left above the live one after a redraw.
  const frame = L.slice(head - 3, head + 4);
  const twice = [...L.slice(0, head - 3), ...frame, ...L.slice(head - 3)].slice(0, L.length + frame.length);
  const t = typing.slashMenuUnderBox(twice, '/exit');
  assert.ok(t, 'found under an older frame');
  assert.strictEqual(t.from, head + frame.length, 'the live head, the lower one');
  const clean = typing.withoutSlashMenu(twice, '/exit');
  assert.strictEqual(typing.composerText(clean, { dropGhost: true }), '/exit');
  assert.strictEqual(typing.enterRefusal(clean, '/exit', { hadComposer: true }), null);
});

test('C-u with the menu up clears the box on real Claude Code (2.1.322 and 2.1.355 captures): the box reads empty, no menu, nothing blocks', () => {
  for (const f of ['exit-inline-cleared-v322-80x24.txt', 'exit-inline-cleared-v355-80x24.txt']) {
    const L = fx(f);
    assert.strictEqual(typing.composerText(L, { dropGhost: true }), '', f);
    assert.strictEqual(typing.slashMenuUnderBox(L, '/exit'), null, f);
    assert.ok(!typing.paneBlocks(typing.paneReadyForInput(L).why), `${f}: nothing blocks`);
    assert.ok(typing.composerDrawn(L), `${f}: the box is drawn`);
  }
});

// The frame after the Enter (appd 3.30.13): Claude Code's own exit lines come under the inline
// view's last frame, which still shows the box and the menu, for about half a second while the
// process ends; read as it is that screen is a dialog, and 3.30.12's restart held on it.
const EXITING_INLINE = ['exit-inline-exiting-v322-80x24.txt', 'exit-inline-exiting-v355-80x24.txt',
  'exit-inline-exiting-v322-100x32.txt', 'exit-inline-exiting-v355-100x32.txt'];
const EXITING_FULLSCREEN = ['exit-fullscreen-exiting-v322-80x24.txt', 'exit-fullscreen-exiting-v355-80x24.txt'];
const RESUME_RE = /^Resume this session with:$/;
const prompts = (f) => fs.readFileSync(path.join(__dirname, 'fixtures', 'prompts', f), 'utf8').replace(/\n$/, '').split('\n');

test('the exit frame on real Claude Code (2.1.322 and 2.1.355, 80x24 and 100x32): inline it reads as a dialog and is no menu any more (3.30.12 held there); exitLinesShown names it in both views', () => {
  for (const f of EXITING_INLINE) {
    const L = fx(f);
    assert.ok(at(L, HEAD_RE) > 0, `${f}: the menu's highlighted row still drawn`);
    assert.ok(typing.paneBlocks(typing.paneReadyForInput(L).why), `${f}: read as it is, a dialog`);
    assert.strictEqual(typing.slashMenuUnderBox(L, '/exit'), null, `${f}: the exit lines end the menu's reading`);
    assert.strictEqual(typing.exitLinesShown(L), true, f);
  }
  for (const f of EXITING_FULLSCREEN) {
    const L = fx(f);
    assert.ok(!typing.paneBlocks(typing.paneReadyForInput(L).why), `${f}: no dialog`);
    assert.strictEqual(typing.exitLinesShown(L), true, f);
  }
});

test('exitLinesShown only when the exit lines are the last thing on the screen: the menu, the box, a dialog, an option or more rows under them, a missing or other command, all refused', () => {
  for (const f of [...INLINE, ...FULLSCREEN, 'idle-inline-v355-80x24.txt', 'exit-inline-cleared-v322-80x24.txt', 'exit-inline-cleared-v355-80x24.txt']) {
    assert.strictEqual(typing.exitLinesShown(fx(f)), false, f);
  }
  assert.strictEqual(typing.exitLinesShown(null), false);
  assert.strictEqual(typing.exitLinesShown([]), false);
  const L = fx('exit-inline-exiting-v355-80x24.txt');
  const k = at(L, RESUME_RE);
  assert.ok(k > 0 && /^claude /.test(stripAnsi(L[k + 1])), 'the capture: the two exit lines');
  const top = L.slice(0, k + 1);
  const cmd = 'claude --strict-mcp-config --resume 2249e4f5-977f-49a6-abe1-54cbddeb3619';
  const yes = (rows) => typing.exitLinesShown([...top, ...rows]);
  // As drawn, coloured or plain, with blank rows round it, and with a shell's prompt under it.
  assert.strictEqual(yes([L[k + 1]]), true);
  assert.strictEqual(yes(['', cmd, '', '']), true);
  assert.strictEqual(yes([cmd, 'alex@example:~$']), true, 'the shell prompt under it (the process gone)');
  // Wrapped: at 40 columns, mid-word and at the space before the id.
  assert.strictEqual(yes(['claude --model claude-opus-5-5 --strict-m', 'cp-config --resume 2249e4f5-977f-49a6-ab', 'e1-54cbddeb3619']), true);
  assert.strictEqual(yes(['claude --model claude-opus-5-5 --resume', '2249e4f5-977f-49a6-abe1-54cbddeb3619']), true);
  // Refused: the command not drawn yet, another command, no `--resume`, too many rows.
  assert.strictEqual(yes([]), false, 'only the first line drawn');
  assert.strictEqual(yes(['', '  ']), false);
  assert.strictEqual(yes(['npx claude --resume 2249e4f5-977f-49a6-abe1-54cbddeb3619']), false);
  assert.strictEqual(yes(['claude --continue']), false);
  assert.strictEqual(yes([cmd, 'a', 'b', 'c', 'd', 'e']), false, 'more than the command and a prompt under it');
  // Refused: a caret, an option, a footer or a trust row under the command.
  for (const row of ['❯ ', '  ❯ 1. Yes', '  2. No', 'Enter to confirm · Esc to cancel', ' Yes, I trust this folder']) {
    assert.strictEqual(yes([cmd, row]), false, JSON.stringify(row));
  }
  // An older exit's lines with the live box under them (a session resumed in the same pane), or a
  // real dialog under them: refused, as is the lower line alone in a reply.
  const IDLE = fx('idle-inline-v355-80x24.txt');
  const box = IDLE.slice(at(IDLE, /^─{8,}/));
  assert.ok(box.length >= 3, 'the idle box rows');
  assert.strictEqual(yes([cmd, ...box]), false, 'the box under an older exit');
  assert.strictEqual(yes([cmd, ...prompts('bash-permission-80.txt')]), false, 'a dialog under an older exit');
  assert.strictEqual(typing.exitLinesShown([...L.slice(0, k), '  Resume this session with: claude --resume x', '']), false, 'quoted in a row');
});
