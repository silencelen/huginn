'use strict';
// Typing-safety edges in renames and restarts: older paths that could type into a
// person's Claude Code session against their choice. Lifted pieces of huginn-appd.js
// over the real lib/session-names, lib/typing and lib/pane (and the stand-in panes the
// restart tests use, fixtures/prompts), fed by the test: no daemon, no tmux, no port, no
// disk. Every /rename the daemon would type and every key it sends is recorded, and the
// exact keys are part of each proof.
//
//   A  the address reconcile counted the session's earlier names as its own, so it typed
//      /rename over a name a person gave back by hand; also on the /rename it sends again.
//   B  quitClaude's second /exit: an Enter after a look, with the first /exit's
//      "Background work is running" prompt drawn late, in between, took "Exit and stop tasks".

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
require('./no-owner-contact');
require('./tmux-cleanup');
const { lift } = require('./appd-lift');
const pane = require('../lib/pane');
const typing = require('../lib/typing');
const sessionNames = require('../lib/session-names');

// ---- A: the address reconcile and the /rename it sends again ------------------------

const SID = '00000000-0000-4000-8000-0000000000e1';

/**
 * One session, `cedar`, launched as `alder` and renamed alder -> birch -> cedar: its
 * registry entry wants the address `cedar` (recorded `from`), its earlier names are the
 * daemon's own (claudeNames). `live` is Claude Code's name as the native registry says.
 * The pump's last look before typing (queuedRenameOvertaken) is run on every queued
 * /rename, and what it lets through is recorded as typed.
 */
function renameWorld({ from, live }) {
  const reg = {
    cedar: {
      address: { want: 'cedar', from, at: 1, triedAt: 0 },
      claudeNames: ['alder', 'birch', 'cedar'],
      claudeSessionId: SID,
    },
  };
  const w = { live: { ...live }, logs: [], queued: [], typed: [], pumped: 0 };
  const rows = () => [{ sessionId: SID, entrypoint: 'cli', alive: true, startedAt: 1, name: w.live.name, nameSource: w.live.source }];
  const { fns } = lift(['reconcileAddresses', 'queueAddressRename', 'queuedRenameOvertaken'], {
    loadRegistry: () => reg,
    registryAddress: (name, a) => { if (a) reg[name].address = a; else delete reg[name].address; },
    registryAddressWish: (name, v) => { if (v) reg[name].addressWish = v; else delete reg[name].addressWish; },
    registryOwnName: (name, n) => { reg[name].claudeNames = sessionNames.withOwnName(reg[name].claudeNames, n); },
    readNativeRegistryAsync: async () => rows(),
    readNativeRegistry: async () => rows(),
    nativeRegistryRows: [], nativeRegistryAt: 0,
    readSessionState: () => ({ sessionId: SID }),
    projectOfSession: () => null,
    claudeVersionKnown: () => true,
    nameSupported: () => true,
    addressWishes: new Map(),
    sessionBorn: new Map([['cedar', 'born-1']]),
    sendQueues: new Map(),
    sessionNames, typing,
    runtimeLib: { looksLikeClaude: () => true },
    ADDRESS_RETRY_MS: 60_000,
    checkGates: async () => ({ idle: true, shellMode: false, composer: true, composerHolds: '', starting: false, paneWhy: null, paneSide: null }),
    sessionExists: async (name, seen) => { seen.panePid = 4242; return true; },
    claudeProcessOf: () => ({ pid: 4243, argv: ['claude'] }),
    enqueueSend: async (name, text, opts) => { w.queued.push({ text, ...opts }); return {}; },
    log: (line) => w.logs.push(line),
  });
  // The pump: each /rename queued since the last call gets its last look, on the name now.
  const pump = async () => {
    while (w.pumped < w.queued.length) {
      const entry = w.queued[w.pumped++];
      if ((await fns.queuedRenameOvertaken('cedar', entry)) === null) w.typed.push(entry.text);
    }
  };
  const reconcile = () => fns.reconcileAddresses(new Set(['cedar']));
  const pass = async () => { await reconcile(); await pump(); };
  return { reg, w, pass, pump, reconcile, fns };
}
const stands = (w) => w.logs.filter((l) => l === 'rename: cedar: Claude Code was named "alder" by hand; that name stands');

test('FINDING A1: the reconcile, with the record\'s from known (birch), meets a name typed by hand that is one of the session\'s earlier names (alder): nothing is typed, the address is dropped, "that name stands" is logged once', async () => {
  const { reg, w, pass } = renameWorld({ from: 'birch', live: { name: 'alder', source: 'user' } });
  for (let i = 0; i < 3; i++) await pass();
  assert.deepStrictEqual(w.typed, [], `typed into the session: ${JSON.stringify(w.typed)}`);
  assert.deepStrictEqual(w.queued.map((e) => e.text), [], 'nothing queued');
  assert.equal(reg.cedar.address, undefined, 'the address is dropped');
  assert.equal(stands(w).length, 1, w.logs.join('\n'));
});

test('FINDING A2: the reconcile sends the /rename again while Claude Code is still the record\'s from (birch); the person names it alder (an earlier name) by hand before it is typed: the last look lets it go, nothing is typed', async () => {
  const { reg, w, pass, pump, reconcile } = renameWorld({ from: 'birch', live: { name: 'birch', source: 'user' } });
  await reconcile();
  assert.deepStrictEqual(w.queued.map((e) => e.text), ['/rename cedar'], 'the lost /rename is sent again: still the name it had');
  assert.equal(w.queued[0].renameFrom, 'birch');
  // While it waits in the queue (behind a turn, a draft), the person types /rename alder.
  w.live = { name: 'alder', source: 'user' };
  await pump();
  assert.deepStrictEqual(w.typed, [], `typed over the name typed by hand: ${JSON.stringify(w.typed)}`);
  for (let i = 0; i < 2; i++) await pass();
  assert.equal(w.queued.length, 1, 'never queued again');
  assert.deepStrictEqual(w.typed, []);
  assert.equal(reg.cedar.address, undefined, 'the address is dropped');
  assert.equal(stands(w).length, 1, w.logs.join('\n'));
});
test('GUARD A3 (scope): a record whose from is unknown keeps the rule it had: the daemon\'s earlier names count as its own, and the /rename goes', async () => {
  const { w, pass } = renameWorld({ from: null, live: { name: 'alder', source: 'user' } });
  await pass();
  assert.deepStrictEqual(w.typed, ['/rename cedar']);
});

// The first /rename path (the rename route: record: true, no wish). Claude Code is birch
// when /rename cedar is queued; the name it shows at the pump's last look decides.
const firstPath = async (fns, w) => {
  assert.equal(await fns.queueAddressRename('cedar'), true);
  assert.deepStrictEqual(w.queued.map((e) => [e.text, e.renameFrom, e.renameWish]), [['/rename cedar', 'birch', false]]);
};

test('GUARD A4-new-name (the first /rename path): /rename cedar is queued while Claude Code is birch; the person names it rowan, a name the session never had, by hand before it is typed: the last look lets it go, nothing is typed', async () => {
  const { w, pump, fns } = renameWorld({ from: null, live: { name: 'birch', source: 'user' } });
  await firstPath(fns, w);
  w.live = { name: 'rowan', source: 'user' };
  await pump();
  assert.deepStrictEqual(w.typed, [], `typed over a new name given by hand: ${JSON.stringify(w.typed)}`);
  assert.ok(w.logs.includes('rename: cedar: the queued /rename cedar is not typed: Claude Code was named "rowan" by hand; that name stands'), w.logs.join('\n'));
});

test('GUARD A4: the same, with no name typed while it waits: the /rename is typed', async () => {
  const { w, pump, fns } = renameWorld({ from: null, live: { name: 'birch', source: 'user' } });
  await firstPath(fns, w);
  await pump();
  assert.deepStrictEqual(w.typed, ['/rename cedar']);
});

test('GUARD A2-first-path: the same, with the live name falling back to alder, an earlier name the daemon gave the session, while it waits: the /rename is typed (the rename in the app is followed; an earlier name typed back by hand looks the same and is renamed over)', async () => {
  const { w, pump, fns } = renameWorld({ from: null, live: { name: 'birch', source: 'user' } });
  await firstPath(fns, w);
  w.live = { name: 'alder', source: 'user' };
  await pump();
  assert.deepStrictEqual(w.typed, ['/rename cedar']);
  assert.ok(!w.logs.some((l) => l.includes('that name stands')), w.logs.join('\n'));
});

// ---- B: the second /exit --------------------------------------------------------------

const DIR = path.join(__dirname, 'fixtures', 'prompts');
const load = (name) => fs.readFileSync(path.join(DIR, name), 'utf8').split('\n');
const NO_WORK = '  ⏵⏵ auto mode on (shift+tab to cycle) · ← for agents';

/**
 * The stand-in Claude Code: the box (statusline-background-80, "1 shell, 1 monitor" under
 * it, or a hint that counts nothing), the box with /exit typed, and the exit prompt
 * (exit-background-work-80, where Enter takes "Exit and stop tasks" and Esc is Stay).
 */
function exitPanes({ idleWork, typedWork, menu = false }) {
  const base = load('statusline-background-80.txt');
  let caret = -1;
  let hint = -1;
  base.forEach((l, i) => {
    const t = pane.stripAnsi(l);
    if (t.startsWith('❯')) caret = i;
    if (/^\s*⏵⏵/.test(t)) hint = i;
  });
  assert.ok(caret >= 0 && hint > caret, 'the box row and the hint row');
  const idle = base.slice();
  if (!idleWork) idle[hint] = NO_WORK;
  const typed = base.slice();
  typed[caret] = base[caret] + '/exit';
  if (!typedWork) typed[hint] = NO_WORK;
  // `menu`: the slash-command menu Claude Code opens on the typed /exit (measured on
  // 2.1.316, docs/dev/claude-code-integration.md) in the rows under the box. No capture of
  // its rows is in the fixtures: this row stands in for them; what counts is that no mode
  // hint is under the box while /exit is in it.
  if (menu) typed[hint] = '  /exit                        Exit the REPL';
  // `showWork`: from now on the box, empty or holding /exit, has "1 shell, 1 monitor" under it.
  const showWork = () => { idle[hint] = base[hint]; if (!menu) typed[hint] = base[hint]; };
  return { idle, typed, asks: load('exit-background-work-80.txt'), showWork };
}

/**
 * quitClaude over a stand-in whose first /exit is taken and nothing happens yet (the box
 * comes back empty). `late` draws the first /exit's prompt LATE_MS after its Enter, or at
 * once after the look that precedes a second /exit's Enter (`betweenLookAndKey`).
 * `workFrom`: the pane shows no work until the first Enter ('enter') or until the second
 * look ('look 2', submitExit's read before the first /exit), and work from then on.
 */
function quitWorld({ idleWork, typedWork, late = false, betweenLookAndKey = false, goesOnSecond = false, menu = false, workFrom = null }) {
  const { idle, typed, asks, showWork } = exitPanes({ idleWork, typedWork, menu });
  const LATE_MS = 3000;   // half way into the one more wait (QUIT_WAIT_MS 2000), slack both ways
  const s = { screen: idle, typed, keys: [], onPrompt: [], exits: 0, enters: 0, looks: 0, firstEnterAt: 0, armed: false, drawn: false, logs: [] };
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
      if (s.exits === 2 && betweenLookAndKey) s.armed = true;
    } else if (s.screen === typed && key === 'Enter') {
      s.enters += 1;
      if (workFrom === 'enter') showWork();
      s.screen = idle;                         // taken; nothing to see yet
      if (!s.firstEnterAt) s.firstEnterAt = Date.now();
    } else if (s.screen === typed && key === 'C-u') {
      s.screen = idle;                         // the box cleared, nothing submitted
    }
    return { err: null, stdout: '', stderr: '' };
  };
  const capturePaneLines = async (name, { escapes = false } = {}) => {
    s.looks += 1;
    if (workFrom === 'look 2' && s.looks === 2) showWork();
    if (late && !s.drawn && s.firstEnterAt && Date.now() - s.firstEnterAt >= LATE_MS) { s.drawn = true; s.screen = asks; }
    const now = s.screen;
    // The look before the second /exit's Enter: the first one's prompt is drawn right after it.
    if (s.armed && now === typed) { s.armed = false; s.drawn = true; s.screen = asks; }
    return escapes ? now.slice() : now.map((l) => pane.stripAnsi(l));
  };
  const { fns } = lift(['quitClaude', 'submitExit', 'awaitQuit', 'backOutOfExitDialog', 'enterAfterLook'], {
    capturePaneLines, typing, run,
    exitDialog: pane.exitDialog, parseBackgroundHint: pane.parseBackgroundHint,
    sleep: (ms) => new Promise((r) => setTimeout(r, Math.min(ms, 10))),
    pidLive: () => !(goesOnSecond && s.enters >= 2),
    signalClaude: async () => { s.keys.push('SIGTERM'); return { ok: true }; },
    log: (line) => s.logs.push(line),
    QUIT_WAIT_MS: 2000, QUIT_LOOK_MS: 50, SUBMIT_BEAT_MS: 0,
  });
  return { s, quit: (rec) => fns.quitClaude('tk', { pid: 4243, start: 1 }, rec) };
}

test('FINDING B: the first /exit is taken, its "Background work is running" prompt comes late, drawn between the second attempt\'s look and its key: the prompt is never answered; Esc (Stay) is the only key it gets', async () => {
  // No work at the first read, work from the first Enter on: a pane that shows work at the
  // first read gets no key at all (typing-edges C).
  const { s, quit } = quitWorld({ idleWork: false, typedWork: false, late: true, betweenLookAndKey: true, workFrom: 'enter' });
  const rec = { exitDialogAt: null };
  const r = await quit(rec);
  assert.deepStrictEqual(s.onPrompt, [], `keys that reached the prompt (Enter takes "Exit and stop tasks"): ${JSON.stringify(s.onPrompt)}; all keys ${JSON.stringify(s.keys)}`);
  assert.deepStrictEqual(s.keys, ['/exit', 'Enter', 'Escape'], `keys sent: ${JSON.stringify(s.keys)}`);
  assert.equal(r.ok, false);
  assert.equal(r.held, 'background');
  assert.ok(rec.exitDialogAt > 0, 'the prompt is remembered: restartHold says background for a while');
});

test('FINDING C (decided again before the key): no work at quitClaude\'s look, work at submitExit\'s, the read just before the first /exit: no key at all, the restart held as background, no prompt', async () => {
  const { s, quit } = quitWorld({ idleWork: false, typedWork: false, workFrom: 'look 2' });
  const rec = { exitDialogAt: null };
  const r = await quit(rec);
  assert.deepStrictEqual(s.keys, [], `keys sent: ${JSON.stringify(s.keys)}`);
  assert.equal(r.ok, false);
  assert.equal(r.held, 'background');
  assert.match(r.reason, /\/exit not typed$/);
  assert.strictEqual(rec.exitDialogAt, null, 'no prompt');
});

test('FINDING B (the look before the key): an /exit typed on a hint that counted nothing, the first as the second, is not submitted when the look before its Enter shows work; the /exit it typed is cleared from the box (C-u), nothing else is typed, and the restart holds as background', async () => {
  const { s, quit } = quitWorld({ idleWork: false, typedWork: true, goesOnSecond: true });
  const r = await quit({ exitDialogAt: null });
  assert.deepStrictEqual(s.keys, ['/exit', 'C-u'], `keys sent: ${JSON.stringify(s.keys)}`);
  assert.notStrictEqual(s.screen, s.typed, '/exit is not left in the box');
  assert.equal(r.ok, false);
  assert.equal(r.held, 'background');
});

test('FINDING B (the slash menu): the menu Claude Code opens on the typed /exit takes the rows under the box, so the look before the second Enter finds no hint and holds; the /exit the daemon typed is not left in the person\'s box: one C-u, nothing else', async () => {
  const { s, quit } = quitWorld({ idleWork: false, typedWork: false, menu: true });
  const r = await quit({ exitDialogAt: null });
  assert.deepStrictEqual(s.keys, ['/exit', 'Enter', '/exit', 'C-u'], `keys sent: ${JSON.stringify(s.keys)}`);
  assert.notStrictEqual(s.screen, s.typed, '/exit is not left in the box');
  assert.deepStrictEqual(s.onPrompt, []);
  assert.equal(r.ok, false);
  assert.equal(r.held, 'background');
  assert.match(r.reason, /not submitted, and cleared from the box/);
});

test('GUARD B: the first /exit taken and nothing happening, on a pane whose hint counts no work: /exit once more, and it goes', async () => {
  const { s, quit } = quitWorld({ idleWork: false, typedWork: false, goesOnSecond: true });
  const r = await quit({ exitDialogAt: null });
  assert.deepStrictEqual(s.keys, ['/exit', 'Enter', '/exit', 'Enter'], `keys sent: ${JSON.stringify(s.keys)}`);
  assert.deepStrictEqual(s.onPrompt, []);
  assert.equal(r.ok, true);
});
