'use strict';
// The quit's keys on a pane whose mode hint under the box shows background work: after a
// look that shows work no Enter is typed, and the only key is the guarded clear (C-u) of
// the daemon's own /exit (Esc alone when the clear's look finds a prompt); the restart
// holds as `background` with no prompt drawn (typing-edges C). Lifted quitClaude,
// submitExit, awaitQuit, backOutOfExitDialog and enterAfterLook over the real lib/typing
// and lib/pane, fed stand-in panes made from fixtures/prompts: no daemon, no tmux, no
// port, no disk. Every key is recorded, and so is every key sent right after a look whose
// hint under the box counted work.
//
//   1  the first /exit's Enter: work shown under the box after the /exit was typed.
//   2  the C-u that clears a held second /exit: its own look shows work.
//   3  the C-u never takes text a person added, and never lands on a prompt.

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
const NO_WORK = '  ⏵⏵ auto mode on (shift+tab to cycle) · ← for agents';

/**
 * A stand-in Claude Code. `box(text, work)` is statusline-background-80 with `text` in the
 * box and, under it, the fixture's own hint ("1 shell, 1 monitor") when `work`, else a
 * hint that counts nothing; `asks` is its exit prompt (exit-background-work-80), drawn
 * when /exit is submitted while work runs, where any key but Esc (Stay) stops the work.
 * `onKey(s, key)` and `onLook(s)` change the stand-in as the test's story says; `s.sinceExit2`
 * counts the looks since the second /exit was typed (1 = the look before its Enter, 2 = the
 * look before the clear).
 */
function world({ onKey = () => {}, onLook = () => {} } = {}) {
  const base = load('statusline-background-80.txt');
  let caret = -1;
  let hint = -1;
  base.forEach((l, i) => {
    const t = pane.stripAnsi(l);
    if (t.startsWith('❯')) caret = i;
    if (/^\s*⏵⏵/.test(t)) hint = i;
  });
  assert.ok(caret >= 0 && hint > caret, 'the box row and the hint row');
  const asks = load('exit-background-work-80.txt');
  const s = { text: '', work: false, prompt: false, asked: 0, exits: 0, sinceExit2: 0, keys: [], onWork: [], onPrompt: [], last: null };
  const screen = () => {
    if (s.prompt) return asks.slice();
    const out = base.slice();
    out[caret] = base[caret] + s.text;
    if (!s.work) out[hint] = NO_WORK;
    return out;
  };
  const run = async (cmd, args) => {
    const k = args.slice(3);
    const key = k[k.length - 1];
    s.keys.push(key);
    const h = s.last ? pane.parseBackgroundHint(s.last) : null;
    if (h && h.total > 0) s.onWork.push(key);
    if (s.prompt) {
      if (key === 'Escape') s.prompt = false;     // Stay: the box is back, the work runs on
      else s.onPrompt.push(key);                  // anything else answers it
    } else if (k[0] === '-l' && key === '/exit') {
      s.text += '/exit';
      s.exits += 1;
    } else if (key === 'Enter' && s.text.trim() === '/exit') {
      s.text = '';
      if (s.work) { s.prompt = true; s.asked += 1; }   // Claude Code asks before it exits
    } else if (key === 'C-u') {
      s.text = '';
    }
    onKey(s, key);
    return { err: null, stdout: '', stderr: '' };
  };
  const capturePaneLines = async (name, { escapes = false } = {}) => {
    if (s.exits >= 2) s.sinceExit2 += 1;
    onLook(s);
    const now = screen();
    s.last = now;
    return escapes ? now : now.map((l) => pane.stripAnsi(l));
  };
  const { fns } = lift(['quitClaude', 'submitExit', 'awaitQuit', 'backOutOfExitDialog', 'enterAfterLook'], {
    capturePaneLines, typing, run,
    exitDialog: pane.exitDialog, parseBackgroundHint: pane.parseBackgroundHint,
    sleep: (ms) => new Promise((r) => setTimeout(r, Math.min(ms, 10))),
    pidLive: () => true,   // Claude stays
    signalClaude: async () => { s.keys.push('SIGTERM'); return { ok: true }; },
    log: () => {},
    QUIT_WAIT_MS: 400, QUIT_LOOK_MS: 50, SUBMIT_BEAT_MS: 0,
  });
  return { s, quit: (rec) => fns.quitClaude('tk', { pid: 4243, start: 1 }, rec) };
}

test('FINDING 1 (the first /exit\'s Enter): no work at either read, work shown under the box once /exit is in it: the look before the Enter shows work, so no Enter; the /exit typed is cleared (C-u), no prompt, the restart held as background', async () => {
  const { s, quit } = world({ onKey: (st, key) => { if (key === '/exit' && st.exits === 1) st.work = true; } });
  const rec = {};
  const r = await quit(rec);
  assert.deepStrictEqual(s.keys, ['/exit', 'C-u'], `keys sent (no Enter after a look that showed work under the box): ${JSON.stringify(s.keys)}`);
  assert.equal(s.asked, 0, 'no prompt drawn');
  assert.deepStrictEqual(s.onPrompt, []);
  assert.equal(r.ok, false);
  assert.equal(r.held, 'background');
  assert.strictEqual(rec.exitDialogAt, undefined, 'no prompt, so none is remembered');
});

test('GUARD 2 (the clear): the first /exit taken, the second typed on a hint counting none, work shown under the box from then on: the second /exit holds; its C-u is typed only on a look with no prompt and the daemon\'s /exit alone in the box, and no other key follows a look that shows work', async () => {
  let seen = null;
  const atClear = [];
  const { s, quit } = world({
    onKey: (st, key) => { if (key === '/exit' && st.exits === 2) st.work = true; if (key === 'C-u') atClear.push(seen); },
    onLook: (st) => { seen = { text: st.text, prompt: st.prompt }; },
  });
  const r = await quit({ exitDialogAt: null });
  assert.deepStrictEqual(s.keys, ['/exit', 'Enter', '/exit', 'C-u'], `keys sent: ${JSON.stringify(s.keys)}`);
  assert.deepStrictEqual(atClear, [{ text: '/exit', prompt: false }], 'the C-u only after a look with no prompt and exactly the daemon\'s /exit in the box');
  assert.deepStrictEqual(s.onWork, ['C-u'], `keys sent right after a look that showed work under the box: ${JSON.stringify(s.onWork)}; all keys ${JSON.stringify(s.keys)}`);
  assert.equal(s.text, '', 'the daemon\'s /exit is not left in the box');
  assert.equal(s.asked, 0, 'no prompt drawn');
  assert.equal(r.ok, false);
  assert.equal(r.held, 'background');
});

test('GUARD 3 (the clear takes nothing of a person\'s and never lands on a prompt): text added after the daemon\'s /exit stays; a prompt drawn at the clear\'s look gets Esc only', async () => {
  // (a) A person adds to the box between the look before the Enter and the clear's look.
  const a = world({
    onKey: (st, key) => { if (key === '/exit' && st.exits === 2) st.work = true; },
    onLook: (st) => { if (st.sinceExit2 === 2) st.text += ' now'; },
  });
  const ra = await a.quit({ exitDialogAt: null });
  assert.ok(!a.s.keys.includes('C-u'), `keys sent: ${JSON.stringify(a.s.keys)}`);
  assert.equal(a.s.text, '/exit now', 'the box keeps what the person typed');
  assert.equal(ra.held, 'background');
  // (b) The first /exit's prompt drawn late, at the clear's look.
  const b = world({
    onKey: (st, key) => { if (key === '/exit' && st.exits === 2) st.work = true; },
    onLook: (st) => { if (st.sinceExit2 === 2 && !st.asked) { st.text = ''; st.prompt = true; st.asked += 1; } },
  });
  const rec = { exitDialogAt: null };
  const rb = await b.quit(rec);
  assert.ok(!b.s.keys.includes('C-u'), `keys sent: ${JSON.stringify(b.s.keys)}`);
  assert.deepStrictEqual(b.s.onPrompt, [], 'nothing but Esc reached the prompt');
  assert.equal(rb.held, 'background');
});
