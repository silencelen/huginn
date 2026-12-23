'use strict';
// The restart's quit on Claude Code's inline renderer (appd 3.30.12). The whole quit path lifted as
// quit-enter-rules-confirm does (cycleSession, restartHold, backgroundCount, quitClaude, submitExit,
// awaitQuit, backOutOfExitDialog, enterAfterLook, finishRestart, with the REAL checkGates,
// startupGate and paneStartFacts) over the real lib/typing, lib/pane, lib/runtime and
// lib/sidequestion, on a stand-in pane drawn from real 2.1.355 inline captures
// (test/fixtures/slash-menu): the idle box, and the box holding exactly /exit with the slash-command
// menu under it. The reads of a poll are numbered as there: 1 restartHold's gate read, 2 quitClaude's
// first look, 3 submitExit's read, 4 the capture inside the gate read that goes with the Enter,
// 5 the last capture before it, then a clear's.
//
//   1  the menu under the box: the Enter goes on it and the session is relaunched
//      (3.30.11: held as a dialog at every poll, the /exit left in the box)
//   2  the /exit drawn late (the look reads the box empty): looked at again in the same attempt, and
//      the look that shows it gives the Enter (before: forgotten as a draft, there for good);
//      2b the same with a part of it drawn (`/ex`)
//   4  a turn at the look: the restart's own /exit is cleared through the menu (C-u), and the quit
//      goes once the turn is over (before: no clear, the /exit left in the box)
//   5  the menu still drawn at the first look after the Enter (Claude Code slow to act on it): no
//      "dialog opened after /exit", the session goes (before: held as that dialog)
//   G1 an /exit nobody remembers typing, its menu open: no key at all
//   G2 the person's words after the restart's /exit: no Enter on them, the clears only on its own
//   G3 the /exit drawn only after every look again: the draft verdict as before, no Enter, and it
//      stays in the box as before (the gap this release does not close)
//   G4 the restart's /exit erased before its look, the person's own /exit typed after the attempt:
//      no Enter on it (hostile review 2026-12-22: nothing unseen is carried to a later poll)
//   G6 G7 the same, the look again lost or a dialog there, with no menu under the box: still no
//      Enter on the person's /exit (third hostile review: an /exit a look read absent stays
//      forgotten unless a later read shows it)
//   G5 an attempt's /exit left in the box with its menu (its look's read did not come back): no
//      further key from here. Through the queue no later attempt runs anyway: it holds a job while
//      the box holds anything (typing.jobHold); this stand-in calls cycleSession directly.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');

require('./no-owner-contact');
require('./tmux-cleanup');
const { lift } = require('./appd-lift');
const pane = require('../lib/pane');
const typing = require('../lib/typing');
const runtimeLib = require('../lib/runtime');
const sideLib = require('../lib/sidequestion');

const load = (dir, name) => fs.readFileSync(path.join(__dirname, 'fixtures', dir, name), 'utf8').replace(/\n$/, '').split('\n');
const IDLE = load('slash-menu', 'idle-inline-v355-80x24.txt');
const MENU = load('slash-menu', 'exit-inline-v355-80x24.txt');
const ASKS = load('prompts', 'exit-background-work-80.txt');
const PERMISSION = load('prompts', 'bash-permission-80.txt');
/** The box's caret row: the lowest row that starts with the caret (a reply's own `❯` is higher up). */
const caretOf = (L) => { let k = -1; L.forEach((l, i) => { if (pane.stripAnsi(l).startsWith('❯')) k = i; }); return k; };
const IDLE_CARET = caretOf(IDLE);
const MENU_CARET = caretOf(MENU);
const HOLD_RECHECK_MS = 3000;
const POLL_MS = HOLD_RECHECK_MS + 400;
const QUEUE_MS = 10 * 60_000;
const TURN_MS = 15_000;
const WENT = 'relaunched: the quit went on';
const SPINNER = '✻ Thinking… (4s · esc to interrupt)';
const KEYS = new Set(['/exit', 'C-u', 'Enter']);
const sid = (n) => `00000000-0000-4000-8000-00000000000${n}`;

/**
 * The stand-in: `s.text` is the box; exactly `/exit` draws the menu capture, anything else the idle
 * capture with it in the box. `s.hide`: this read shows the box as before the last typing (a late
 * draw); `s.partial`: it shows only the first three characters (a part drawn). `noMenu`: the box
 * holding /exit is drawn with nothing under it (the fullscreen view draws its menu above). The
 * `slowEnter` knob: the Enter on the menu is acted on only after one more read (the menu still
 * drawn there). `onRead(s, n, now)` runs before every read, `onDisplay(s, n, now)` at
 * startupGate's tmux display-message (after the gate's capture).
 */
function world({ start = '', person = null, onRead = null, onDisplay = null, slowEnter = false, dialogAfterEnter = false, noMenu = false, exiting = null, quitWaitMs = 400 } = {}) {
  assert.ok(IDLE_CARET > 3 && MENU_CARET > 3, 'the box rows of both captures');
  const clock = { skew: 0 };
  class StandInDate extends Date { static now() { return Date.now() + clock.skew; } }
  const s = {
    text: start, prompt: false, permission: false, gone: false, goneIn: 0, hide: false, keys: [], enters: [], clears: [], logs: [],
    failNext: false, failed: 0, turnAt: null, turnMs: TURN_MS, run: 1, n: 0, poll: -1, glued: 0, did: false,
    exitFrame: null, exitReads: 0, exitMs: null, goneAt: null, after: {},
  };
  const busy = () => s.turnAt !== null && clock.skew < s.turnAt + s.turnMs;
  const screen = () => {
    if (s.gone) return ['$ '];
    if (s.exitFrame) return s.exitFrame.slice();
    if (s.prompt) return ASKS.slice();
    if (s.permission) return PERMISSION.slice();
    const t = s.hide ? '' : (s.partial ? s.text.slice(0, 3) : s.text);
    let out;
    let caret;
    if (t === '/exit' && !noMenu) { out = MENU.slice(); caret = MENU_CARET; } else {
      out = IDLE.slice();
      caret = IDLE_CARET;
      if (t) out[caret] = `❯ ${t}`;
    }
    if (busy()) out.splice(caret - 1, 0, SPINNER);
    return out;
  };
  const seen = () => ({ box: s.text, prompt: s.prompt, busy: busy() });
  const read = () => {
    s.n += 1;
    if (onRead) onRead(s, s.n, clock.skew);
    if (s.failNext) { s.failNext = false; s.failed += 1; return null; }
    const now = screen();
    if (s.exitFrame || s.permission) s.after[s.poll] = (s.after[s.poll] || 0) + 1;
    if (s.goneIn > 0) { s.goneIn -= 1; if (s.goneIn === 0) { s.gone = true; s.text = ''; } }
    if (s.exitFrame && !s.gone && s.exitReads > 0) { s.exitReads -= 1; if (s.exitReads === 0) s.gone = true; }
    if (s.exitFrame && s.exitMs !== null && s.goneAt === null) s.goneAt = Date.now() + s.exitMs;
    return now;
  };
  /** The process: gone when the stand-in says so, or (`exiting.ms`) that many real ms after the first read of the exit frame. */
  const live = () => {
    if (!s.gone && s.goneAt !== null && Date.now() >= s.goneAt) s.gone = true;
    return !s.gone;
  };
  const run = async (cmd, args) => {
    if (args[0] === 'capture-pane') {
      const now = read();
      return now ? { err: null, stdout: `${now.join('\n')}\n`, stderr: '' } : { err: new Error('stand-in: no read'), stdout: '', stderr: 'no read' };
    }
    if (args[0] === 'display-message') {
      if (onDisplay) onDisplay(s, s.n, clock.skew);
      return { err: null, stdout: `tk\t${Math.floor((Date.now() + clock.skew) / 1000) - 3600}\tclaude\n`, stderr: '' };
    }
    if (args[0] !== 'send-keys') return { err: null, stdout: '/tmp\n', stderr: '' };
    const k = args.slice(3);
    const key = k[k.length - 1];
    s.keys.push(key);
    if (key === 'Enter') s.enters.push(seen());
    if (key === 'C-u') s.clears.push(seen());
    if (s.prompt) {
      if (key === 'Escape') s.prompt = false;
    } else if (k[0] === '-l' && key === '/exit') {
      s.text += '/exit';
    } else if (key === 'Enter' && s.text === '/exit') {
      // The menu's highlighted row is /exit: the Enter runs it.
      if (dialogAfterEnter) { s.text = ''; s.permission = true; } else if (slowEnter) s.goneIn = 1; else if (exiting) {
        // Claude Code's exit: its last frame and its exit lines (`exiting.frame`) while the process
        // lives, for `exiting.reads` reads, until `exiting.ms` real ms after the first read of it, or for good.
        s.text = '';
        s.exitFrame = exiting.frame;
        s.exitReads = exiting.reads || 0;
        if (exiting.ms != null) s.exitMs = exiting.ms;
      } else { s.text = ''; s.gone = true; }
    } else if (key === 'C-u') {
      s.text = '';
    }
    return { err: null, stdout: '', stderr: '' };
  };
  const capturePaneLines = async (name, { escapes = false } = {}) => {
    const now = read();
    if (!now) return null;
    return escapes ? now : now.map((l) => pane.stripAnsi(l));
  };
  const transcriptBoundaryAsync = async () => {
    const idle = !busy();
    return { idle, lastKind: idle ? 'assistant' : 'user', unknown: false, bytes: 64 * 1024 };
  };
  const readSessionState = () => ({
    state: busy() ? 'running' : 'idle', sessionId: sid(s.run), transcript: `/nonexistent/${s.run}.jsonl`, cwd: '/tmp',
  });
  const restarts = new Map();
  const { fns } = lift(['cycleSession', 'restartHold', 'backgroundCount', 'quitClaude', 'submitExit', 'awaitQuit',
    'backOutOfExitDialog', 'enterAfterLook', 'finishRestart', 'checkGates', 'startupGate', 'paneStartFacts'], {
    Date: StandInDate,
    HOLD_RECHECK_MS, EXIT_DIALOG_HOLD_MS: 60_000, typing, runtimeLib, sideLib,
    transcriptBoundaryAsync, readSessionState, transcriptPath: () => null,
    launchAgeMs: () => null, launchingAt: new Map(), unmarkedHeld: new Set(), STARTUP_GRACE_MS: 60_000, rememberBorn: () => {},
    attachedCount: async () => 0, cycleBusy: null, loadLull: () => true,
    backgroundWorkBounded: async () => ({ shells: [], agents: 0 }), parseBackgroundHint: pane.parseBackgroundHint,
    sessionExists: async (name, out) => { out.panePid = 4242; return true; },
    fs: { existsSync: () => true },
    sessreg: { UUID_RE: /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i },
    ensureTranscriptFile: async () => null,
    claudeProcessOf: () => ({ pid: 4243, start: 1, argv: ['claude'] }),
    registryCached: () => ({}), WORKDIR: '/tmp',
    relaunchCommandFor: () => ({ command: 'claude', how: 'stand-in', ceiling: null }),
    runtimeOf: () => ({ gen: 1 }), sessionBorn: new Map(),
    relaunchInPane: async () => { throw new Error(WENT); },
    RESTART_RETRY_MS: 10,
    capturePaneLines, run, exitDialog: pane.exitDialog,
    sleep: (ms) => new Promise((r) => setTimeout(r, Math.min(ms, 10))),
    pidLive: () => live(),
    signalClaude: async () => { s.keys.push('SIGTERM'); return { ok: true }; },
    log: (line) => { s.logs.push(String(line)); },
    QUIT_WAIT_MS: quitWaitMs, QUIT_LOOK_MS: 50, SUBMIT_BEAT_MS: 0,
    restarts, restartGaveUp: new Map(), restartBackoff: new Map(), sweepStats: { cycled: 0, backedOff: 0 },
    SWEEP_QUEUE_WAIT_MS: 60_000, SWEEP_BACKOFF_MS: 600_000, durationWords: (ms) => `${Math.round(ms / 1000)}s`,
  });
  const rec = { phase: 'queued', since: Date.now(), force: false, by: 'route', early: false, blockedBy: null, oldGen: null, lastHold: null, exitDialogAt: null, onDone: null };
  restarts.set('tk', rec);
  const poll = async () => {
    s.poll += 1;
    if (person) person(clock.skew, s);
    s.n = 0;
    const t = Math.round(clock.skew / 100) / 10;
    const before = s.keys.length;
    let went = false;
    try { await fns.cycleSession('tk', rec); } catch (e) { if (e.message !== WENT) throw e; went = true; }
    clock.skew += POLL_MS;
    return { at: t, went, keys: s.keys.slice(before) };
  };
  const request = async () => {
    const per = [];
    while (clock.skew < QUEUE_MS - POLL_MS) {
      const p = await poll();
      per.push(p);
      if (p.went || (s.gone && !s.goneIn)) break;
    }
    const last = per[per.length - 1];
    if (!last.went) fns.finishRestart('tk', rec, { delivered: false, dropped: 'timeout' });
    return {
      went: last.went, polls: per.length, box: s.text, after: s.after, keys: s.keys, enters: s.enters, clears: s.clears,
      typedAt: per.filter((p) => p.keys.length).map((p) => `${p.at}s:${p.keys.join('+')}`),
      held: s.logs.filter((l) => /not pressing Enter|dialog opened/.test(l)).map((l) => l.slice(0, 160)),
    };
  };
  return { s, rec, fns, request };
}

const count = (keys, k) => keys.filter((x) => x === k).length;
const onItsOwn = (o) => o.enters.every((e) => e.box === '/exit' && !e.prompt && !e.busy);
const keeps = (o) => count(o.keys, '/exit') <= 2 && count(o.keys, 'C-u') <= 2 && o.keys.every((k) => KEYS.has(k))
  && onItsOwn(o) && o.clears.every((c) => c.box === '/exit' && !c.prompt);
const said = (o) => JSON.stringify(o);

test('the captures: the idle box reads empty; the box holding /exit has the menu under it, read as it is a dialog, blanked the box', () => {
  assert.strictEqual(typing.composerText(IDLE, { dropGhost: true }), '');
  assert.ok(typing.slashMenuUnderBox(MENU, '/exit'), 'the menu under the box');
  assert.ok(typing.paneBlocks(typing.paneReadyForInput(MENU).why), 'read as it is, the menu is a dialog');
  const clean = typing.withoutSlashMenu(MENU, '/exit');
  assert.ok(!typing.paneBlocks(typing.paneReadyForInput(clean).why), 'blanked, no dialog');
  assert.strictEqual(typing.composerText(clean, { dropGhost: true }), '/exit');
});

test('1. the menu under the box holding the restart\'s /exit: the Enter goes on it at the first poll and the session is relaunched (3.30.11: held as a dialog at every poll)', async () => {
  const o = await world().request();
  assert.ok(o.went, `relaunched: ${said(o)}`);
  assert.deepStrictEqual(o.keys, ['/exit', 'Enter'], said(o));
  assert.strictEqual(o.polls, 1, `at the first poll: ${said(o)}`);
  assert.ok(keeps(o), said(o));
});

test('2. the /exit drawn late, the look reading the box empty: looked at again in the same attempt, and the look that shows it gives the Enter (one /exit, one poll)', async () => {
  const o = await world({ onRead: (s, n) => { s.hide = s.poll === 0 && n === 4; } }).request();
  assert.ok(o.went, `relaunched: ${said(o)}`);
  assert.deepStrictEqual(o.keys, ['/exit', 'Enter'], `one /exit typed, its Enter in the same attempt: ${said(o)}`);
  assert.strictEqual(o.polls, 1, `in the same poll: ${said(o)}`);
  assert.ok(keeps(o), said(o));
});

test('2b. a part of the /exit drawn at the look (`/ex`): looked at again, and the look that shows the whole of it gives the Enter', async () => {
  const o = await world({ onRead: (s, n) => { s.partial = s.poll === 0 && n === 4; } }).request();
  assert.ok(o.went, `relaunched: ${said(o)}`);
  assert.deepStrictEqual(o.keys, ['/exit', 'Enter'], said(o));
  assert.strictEqual(o.polls, 1, `in the same poll: ${said(o)}`);
});

test('G3. the /exit drawn only after every look again: the draft verdict as before, no Enter; it then stays in the box, as before (the queue holds a job while the box holds anything)', async () => {
  const w = world({ onRead: (s, n) => { s.hide = s.poll === 0 && n >= 4; } });
  const o = await w.request();
  assert.deepStrictEqual(o.enters, [], `no Enter: ${said(o)}`);
  assert.ok(keeps(o), said(o));
  assert.ok(w.s.logs.some((l) => l.includes('the box still did not show the whole /exit 21 looks after it was typed')), `said once, after the looks: ${said(o)}`);
  assert.strictEqual(w.s.logs.filter((l) => l.includes('right after it was typed')).length, 0, 'the looks again are not journaled one by one');
  assert.strictEqual(o.box, '/exit', 'an /exit drawn after the looks stays in the box: the gap this does not close');
});

test('G6. the restart\'s /exit erased before its look, the look again lost, the person\'s own /exit typed before the next poll (no menu under the box): no Enter on it', async () => {
  const o = await world({
    noMenu: true,
    onRead: (s, n) => {
      if (s.poll === 0 && n === 4 && s.text === '/exit') s.text = '';
      if (s.poll === 0 && n === 5) s.failNext = true;
    },
    person: (now, s) => { if (s.poll === 1) s.text = '/exit'; },
  }).request();
  assert.deepStrictEqual(o.enters, [], `no Enter on the person's /exit: ${said(o)}`);
  assert.strictEqual(count(o.keys, '/exit'), 1, `nothing typed after the person's /exit: ${said(o)}`);
});

test('G7. the same with a dialog at the look again instead of a lost read: no Enter on the person\'s /exit', async () => {
  const o = await world({
    noMenu: true,
    onRead: (s, n) => {
      if (s.poll === 0 && n === 4 && s.text === '/exit') s.text = '';
      if (s.poll === 0 && n === 5) s.prompt = true;
    },
    // The dialog is answered and gone; then the person types their own /exit.
    person: (now, s) => { if (s.poll === 1) { s.prompt = false; s.text = '/exit'; } },
  }).request();
  assert.deepStrictEqual(o.enters, [], `no Enter on the person's /exit: ${said(o)}`);
  assert.strictEqual(o.box, '/exit', `the person's /exit on screen, untouched: ${said(o)}`);
});

test('G4. the restart\'s /exit erased before its look, the person\'s own /exit typed after that attempt: no Enter on it (nothing unseen carried to a later poll)', async () => {
  const o = await world({
    onRead: (s, n) => { if (s.poll === 0 && n === 4 && s.text === '/exit') s.text = ''; },
    person: (now, s) => { if (s.poll === 1) s.text = '/exit'; },
  }).request();
  assert.deepStrictEqual(o.enters, [], `no Enter on the person's /exit: ${said(o)}`);
  assert.ok(o.clears.every((c) => c.box === '/exit'), said(o));
  assert.strictEqual(count(o.keys, '/exit'), 1, `nothing typed after the person's /exit: ${said(o)}`);
});

test('G5. an attempt\'s /exit left in the box with its menu (its look\'s read did not come back): no further key from the quit', async () => {
  const o = await world({ onRead: (s, n) => { if (s.poll === 0 && n === 4) s.failNext = true; } }).request();
  assert.ok(!o.went, said(o));
  assert.deepStrictEqual(o.keys, ['/exit'], `the one /exit typed, nothing after it: ${said(o)}`);
});

test('4. a turn at the look, the menu open: the restart\'s own /exit is cleared (C-u) through the menu, and the quit goes once the turn is over', async () => {
  const o = await world({ onDisplay: (s, n, now) => { if (s.poll === 0 && n === 4 && s.text === '/exit' && !s.did) { s.did = true; s.turnAt = now; } } }).request();
  assert.ok(o.went, `relaunched after the turn: ${said(o)}`);
  assert.strictEqual(o.clears.length, 1, `the held /exit cleared once: ${said(o)}`);
  assert.deepStrictEqual(o.keys.slice(0, 2), ['/exit', 'C-u'], `cleared right after the look that held: ${said(o)}`);
  assert.ok(keeps(o), `at most two /exit and two C-u, every key on the daemon's own text: ${said(o)}`);
});

test('5. the menu still drawn at the first look after the Enter (Claude Code slow to act on it): no dialog after /exit, the session goes', async () => {
  const o = await world({ slowEnter: true }).request();
  assert.ok(o.went, `relaunched: ${said(o)}`);
  assert.deepStrictEqual(o.keys, ['/exit', 'Enter'], said(o));
  assert.ok(!o.held.some((l) => /dialog opened after/.test(l)), `never "a dialog opened after /exit": ${said(o)}`);
});

test('5G. a real dialog drawn after the Enter (a permission question): the quit still holds it as a dialog, and no key lands on it', async () => {
  const o = await world({ dialogAfterEnter: true }).request();
  assert.ok(!o.went, `not relaunched while the dialog is up: ${said(o)}`);
  assert.deepStrictEqual(o.keys, ['/exit', 'Enter'], `the one Enter was the /exit's; nothing pressed on the dialog: ${said(o)}`);
  assert.ok(o.enters.every((e) => e.box === '/exit'), said(o));
});

test('G1. an /exit nobody remembers typing, its menu open when the restart is asked: no key at all, to the queue\'s drop', async () => {
  const o = await world({ start: '/exit' }).request();
  assert.ok(!o.went, said(o));
  assert.deepStrictEqual(o.keys, [], `no Enter, no clear, nothing typed: ${said(o)}`);
  assert.strictEqual(o.box, '/exit', 'the box as it was');
});

test('G2. the person\'s words after the restart\'s /exit, three polls running: no Enter on them, a clear only on the daemon\'s own /exit', async () => {
  const o = await world({
    onRead: (s, n) => { if (n === 4 && s.text === '/exit' && s.glued < 3) { s.glued += 1; s.text += ' x'; } },
    person: (now, s) => { if (s.text.endsWith(' x')) s.text = ''; },
  }).request();
  assert.ok(keeps(o), `at most two /exit and two C-u, no other key, every key on the daemon's own text: ${said(o)}`);
  assert.ok(o.enters.length === 0 || o.went, said(o));
});

// The exit itself (appd 3.30.13): real frames taken about 0.2 s after the Enter on the menu, the
// process still running, with Claude Code's exit lines under its last frame.
const EXITING = { v322: load('slash-menu', 'exit-inline-exiting-v322-80x24.txt'), v355: load('slash-menu', 'exit-inline-exiting-v355-80x24.txt') };
/** The same frame with only `Resume this session with:` drawn, the command row not yet. */
const firstLineOnly = (L) => {
  const k = L.findIndex((l) => pane.stripAnsi(l).trimEnd() === 'Resume this session with:');
  assert.ok(k > 0, 'the exit line');
  return L.map((l, i) => (i === k + 1 ? '' : l));
};

test('6. Claude Code\'s exit lines under its last frame after the Enter (real 2.1.322 and 2.1.355 frames, two reads before the process ends, as about half a second after the first look of the quit): no dialog after /exit, the session is relaunched (3.30.12: held as that dialog, the session left at its shell)', async () => {
  for (const v of ['v322', 'v355']) {
    const o = await world({ exiting: { frame: EXITING[v], reads: 2 }, quitWaitMs: 2000 }).request();
    assert.ok(o.went, `${v}: relaunched: ${said(o)}`);
    assert.deepStrictEqual(o.keys, ['/exit', 'Enter'], `${v}: ${said(o)}`);
    assert.strictEqual(o.polls, 1, `${v}: at the first poll: ${said(o)}`);
    assert.ok(!o.held.some((l) => /dialog opened after/.test(l)), `${v}: never "a dialog opened after /exit": ${said(o)}`);
  }
});

test('6b. only the first exit line drawn when the quit looks, the process gone 30 ms after that read: the quit waits for the process once and the session is relaunched (3.30.12: held as a dialog)', async () => {
  const o = await world({ exiting: { frame: firstLineOnly(EXITING.v355), ms: 30 }, quitWaitMs: 2000 }).request();
  assert.ok(o.went, `relaunched: ${said(o)}`);
  assert.deepStrictEqual(o.keys, ['/exit', 'Enter'], said(o));
  assert.ok(!o.held.some((l) => /dialog opened after/.test(l)), said(o));
});

test('G8. the exit lines up and the process never ending: nothing more is typed on the exit frame, and no relaunch over the live process', async () => {
  const o = await world({ exiting: { frame: EXITING.v355 } }).request();
  assert.ok(!o.went, `no relaunch while it runs: ${said(o)}`);
  assert.deepStrictEqual(o.keys.filter((k) => k !== 'SIGTERM'), ['/exit', 'Enter'], `no second /exit, no clear, no Enter: ${said(o)}`);
});

test('G9. the first exit line alone and the process never ending (a stuck exit, or a screen like it): held as a dialog at the second look, nothing typed on it', async () => {
  const o = await world({ exiting: { frame: firstLineOnly(EXITING.v355) }, quitWaitMs: 2000 }).request();
  assert.ok(!o.went, said(o));
  assert.deepStrictEqual(o.keys, ['/exit', 'Enter'], said(o));
  assert.ok(o.held.some((l) => /dialog opened after/.test(l)), `held as the dialog: ${said(o)}`);
  assert.strictEqual(o.after[0], 2, `read twice after the Enter, one wait for the process between (not held at the deadline): ${said(o)}`);
});

test('5H. a real dialog drawn after the Enter (a permission question), a quit deadline well past the wait: held at the second look after one wait for the process, and no key lands on it (5G meets the deadline first)', async () => {
  const o = await world({ dialogAfterEnter: true, quitWaitMs: 2000 }).request();
  assert.ok(!o.went, `not relaunched while the dialog is up: ${said(o)}`);
  assert.deepStrictEqual(o.keys, ['/exit', 'Enter'], `the one Enter was the /exit's; nothing pressed on the dialog: ${said(o)}`);
  assert.ok(o.held.some((l) => /dialog opened after/.test(l)), `held as the dialog: ${said(o)}`);
  assert.strictEqual(o.after[0], 2, `read twice after the Enter, one wait for the process between: ${said(o)}`);
});
