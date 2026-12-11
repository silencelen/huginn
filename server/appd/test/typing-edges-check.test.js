'use strict';
// Hostile check of typing edge B (quitClaude's second /exit, typing-edges): the second
// /exit is typed only while the pane's mode-hint row counts no work, and a pane with no
// hint row fails the quit with nothing typed. parseBackgroundHint takes the lowest of the
// last ten non-empty rows that begins with a mode glyph, wherever it is: with no hint row
// under the box, a reply row above it that begins (after the indent every reply row has)
// with one of those glyphs is read as a hint that counts nothing.
//
// Lifted pieces of huginn-appd.js over the real lib/typing and lib/pane and the stand-in
// panes the restart tests use (fixtures/prompts): no daemon, no tmux, no port, no disk.
// Every key the daemon sends is recorded; the exact keys are part of each proof.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
require('./no-owner-contact');
require('./tmux-cleanup');
const { lift } = require('./appd-lift');
const pane = require('../lib/pane');
const typing = require('../lib/typing');

const DIR = path.join(__dirname, 'fixtures', 'prompts');
const load = (name) => fs.readFileSync(path.join(DIR, name), 'utf8').split('\n');
const GLYPH_REPLY = '  ▶ the r5 probe keeps running until it is stopped';

/**
 * statusline-background-80 ("1 shell, 1 monitor still running" above the box, the same
 * count on the hint row under it), with the hint row taken away unless `hintRow` (a narrow
 * pane, an older Claude Code), and with a reply row that begins with a glyph under the
 * last reply when `glyphRow`. `typed` is the box with /exit in it; `asks` the exit prompt
 * (exit-background-work-80: Enter takes "Exit and stop tasks", Esc is Stay).
 */
function panes({ glyphRow, hintRow }) {
  const base = load('statusline-background-80.txt');
  let caret = -1;
  let hint = -1;
  let reply = -1;
  base.forEach((l, i) => {
    const t = pane.stripAnsi(l);
    if (t.startsWith('❯')) caret = i;
    if (/^\s*⏵⏵/.test(t)) hint = i;
    if (/^●\s+armed/.test(t)) reply = i;
  });
  assert.ok(reply >= 0 && caret > reply && hint > caret, 'the reply row, the box row and the hint row');
  const idle = base.slice();
  if (!hintRow) idle[hint] = '';
  if (glyphRow) idle.splice(reply + 1, 0, GLYPH_REPLY);
  const at = glyphRow ? caret + 1 : caret;
  const typed = idle.slice();
  typed[at] = idle[at] + '/exit';
  return { idle, typed, asks: load('exit-background-work-80.txt') };
}

/**
 * quitClaude over a stand-in whose first /exit is taken and nothing happens yet (the box
 * comes back empty). The first /exit's prompt is drawn late: right after the look that
 * precedes a second /exit's Enter, so a key sent after that look lands on it.
 */
function quitWorld(opts) {
  const { idle, typed, asks } = panes(opts);
  const s = { screen: idle, keys: [], onPrompt: [], exits: 0, armed: false, logs: [] };
  const run = async (cmd, args) => {
    const k = args.slice(3);
    const key = k[k.length - 1];
    s.keys.push(key);
    if (s.screen === asks) {
      if (key === 'Escape') s.screen = idle;   // Stay: the box is back, the work runs on
      else s.onPrompt.push(key);               // Enter or a digit: the work is stopped
    } else if (k[0] === '-l' && key === '/exit') {
      s.screen = typed;
      s.exits += 1;
      if (s.exits === 2) s.armed = true;
    } else if (s.screen === typed && key === 'Enter') {
      s.screen = idle;                         // taken; nothing to see yet
    }
    return { err: null, stdout: '', stderr: '' };
  };
  const capturePaneLines = async (name, { escapes = false } = {}) => {
    const now = s.screen;
    if (s.armed && now === typed) { s.armed = false; s.screen = asks; }
    return escapes ? now.slice() : now.map((l) => pane.stripAnsi(l));
  };
  const { fns } = lift(['quitClaude', 'submitExit', 'awaitQuit', 'backOutOfExitDialog', 'enterAfterLook'], {
    capturePaneLines, typing, run,
    exitDialog: pane.exitDialog, parseBackgroundHint: pane.parseBackgroundHint,
    sleep: (ms) => new Promise((r) => setTimeout(r, Math.min(ms, 10))),
    pidLive: () => true,
    signalClaude: async () => { s.keys.push('SIGTERM'); return { ok: true }; },
    log: (line) => s.logs.push(line),
    QUIT_WAIT_MS: 2000, QUIT_LOOK_MS: 50, SUBMIT_BEAT_MS: 0,
  });
  return { s, quit: (rec) => fns.quitClaude('tk', { pid: 4243, start: 1 }, rec) };
}

test('FINDING B-hint: no hint row under the box, and a reply row above it that begins with a mode glyph: it is not a hint, so the quit fails with nothing typed again; the late prompt gets no key', async () => {
  const { s, quit } = quitWorld({ glyphRow: true, hintRow: false });
  const r = await quit({ exitDialogAt: null });
  const read = pane.parseBackgroundHint(panes({ glyphRow: true, hintRow: false }).idle);
  assert.deepStrictEqual(s.onPrompt, [], `keys that reached the prompt (Enter takes "Exit and stop tasks"): ${JSON.stringify(s.onPrompt)}; all keys ${JSON.stringify(s.keys)}; the reply row read as a hint: ${JSON.stringify(read)}`);
  assert.deepStrictEqual(s.keys, ['/exit', 'Enter'], `keys sent: ${JSON.stringify(s.keys)}`);
  assert.equal(r.ok, false);
  assert.equal(r.held, undefined, `held ${r.held}: ${r.reason}`);
  assert.deepStrictEqual(read, null, 'the pane has no hint row: the reply row is not one');
});

test('GUARD B-blind: no hint row under the box and no glyph above it: the second /exit is not typed, the quit fails, nothing else is sent', async () => {
  const { s, quit } = quitWorld({ glyphRow: false, hintRow: false });
  const r = await quit({ exitDialogAt: null });
  assert.deepStrictEqual(s.keys, ['/exit', 'Enter'], `keys sent: ${JSON.stringify(s.keys)}`);
  assert.deepStrictEqual(s.onPrompt, []);
  assert.equal(r.ok, false);
  assert.equal(r.held, undefined);
  assert.match(r.reason, /no mode hint/);
});

test('GUARD B-lowest: the hint row counts work and a glyph reply row sits above the box: the hint row is the one read, so the first read shows work: no key at all, the restart holds as background', async () => {
  const { s, quit } = quitWorld({ glyphRow: true, hintRow: true });
  const r = await quit({ exitDialogAt: null });
  assert.deepStrictEqual(s.keys, [], `keys sent: ${JSON.stringify(s.keys)}`);
  assert.deepStrictEqual(s.onPrompt, []);
  assert.equal(r.ok, false);
  assert.equal(r.held, 'background');
});
