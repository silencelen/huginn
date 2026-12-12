'use strict';
// Hostile check of the restart quit's Enter rules (Train M, M3). Lifted cycleSession, restartHold,
// backgroundCount, quitClaude, submitExit, awaitQuit, backOutOfExitDialog, enterAfterLook and
// finishRestart as quit-enter-rules does, but with the REAL checkGates, startupGate and
// paneStartFacts (quit-enter-rules hands in a stand-in gate whose capture is its last await), over
// the real lib/typing, lib/pane, lib/runtime and lib/sidequestion: a stand-in pane, tmux and
// transcript; no daemon, no tmux, no port, no disk. The reads of a poll are numbered as there:
// 1 restartHold's gate read, 2 quitClaude's first look, 3 submitExit's read, 4 the capture inside
// the gate read that goes with the Enter, 5 a clear's.
//
//   1  FINDING: the gate read awaits after its capture: startupGate's tmux display-message, and,
//      when the session moved to another run, a whole transcript re-read. A key the person types
//      into the box there, or a turn Claude Code starts on its own (a task's notification: no
//      prompt hook, so the state word stays idle), is not in the look, and the Enter lands on it.
//   3  FINDING: the look holds on a box with more than /exit in it (`draft`, the person typed after
//      the daemon's /exit) and counts no look, so every later poll types one more /exit in front
//      of the person's next words: no cap of two /exit in the request.
//   4  FINDING: the drop's journal line says the daemon's /exit is still in the box when no read
//      ever saw it there (a dialog covered the box from the look to the drop); once it is right.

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

const DIR = path.join(__dirname, 'fixtures', 'prompts');
const load = (name) => fs.readFileSync(path.join(DIR, name), 'utf8').split('\n');
const HOLD_RECHECK_MS = 3000;
const POLL_MS = HOLD_RECHECK_MS + 400;
const QUEUE_MS = 10 * 60_000;
const TURN_MS = 15_000;
const WENT = 'relaunched: the quit went on';
const NO_WORK = '  ⏵⏵ auto mode on (shift+tab to cycle) · ← for agents';
const SPINNER = '✻ Thinking… (4s · esc to interrupt)';
const KEYS = new Set(['/exit', 'C-u', 'Enter']);
const DROP_LINE = 'an /exit the restart typed is still in the box; nothing was pressed';
const sid = (n) => `00000000-0000-4000-8000-00000000000${n}`;

/**
 * quit-hold-confirm5's stand-in Claude Code (as quit-enter-rules), read through the real gate:
 * `onRead(s, n, now)` runs before every read, `onDisplay(s, n, now)` at startupGate's tmux
 * display-message (after the gate's capture), `onTurnRead(s, file, now)` (awaited) at each
 * transcript read. `s.hookless`: a turn that fires no prompt hook (the state word stays idle).
 */
function world({ until = 0, clearFails = false, person = null, onRead = null, onDisplay = null, onTurnRead = null } = {}) {
  const base = load('statusline-background-80.txt');
  let caret = -1;
  let hint = -1;
  base.forEach((l, i) => {
    const t = pane.stripAnsi(l);
    if (t.startsWith('❯')) caret = i;
    if (/^\s*⏵⏵/.test(t)) hint = i;
  });
  assert.ok(caret >= 2 && hint > caret, 'the box row and the hint row');
  const asks = load('exit-background-work-80.txt');
  const clock = { skew: 0 };
  class StandInDate extends Date { static now() { return Date.now() + clock.skew; } }
  const s = {
    text: '', prompt: false, gone: false, keys: [], enters: [], clears: [], logs: [], failNext: false, failed: 0,
    blind: false, workAgain: false, turnAt: null, turnMs: TURN_MS, hookless: false, run: 1, n: 0, poll: -1, glued: 0,
  };
  const works = () => clock.skew < until || s.workAgain;
  const busy = () => s.turnAt !== null && clock.skew < s.turnAt + s.turnMs;
  const shows = () => works() && s.text.trim() === '/exit';
  const screen = () => {
    if (s.gone) return ['$ '];
    if (s.prompt) return asks.slice();
    const out = base.slice();
    out[caret] = base[caret] + s.text;
    if (!shows()) out[hint] = NO_WORK;
    if (busy()) out.splice(caret - 1, 0, SPINNER);
    return out;
  };
  const seen = () => ({ box: s.text, prompt: s.prompt, busy: busy(), work: shows() });
  const read = () => {
    s.n += 1;
    if (onRead) onRead(s, s.n, clock.skew);
    if (s.blind || s.failNext) { s.failNext = false; s.failed += 1; return null; }
    if (clearFails && !s.failed && !s.prompt && shows()) s.failNext = true;
    return screen();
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
    } else if (key === 'Enter' && s.text.trim() === '/exit') {
      s.text = '';
      if (works()) s.prompt = true; else s.gone = true;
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
  const transcriptBoundaryAsync = async (file) => {
    if (onTurnRead) await onTurnRead(s, file, clock.skew);
    const idle = !busy();
    return { idle, lastKind: idle ? 'assistant' : 'user', unknown: false, bytes: 64 * 1024 };
  };
  const readSessionState = () => ({
    state: busy() && !s.hookless ? 'running' : 'idle', sessionId: sid(s.run), transcript: `/nonexistent/${s.run}.jsonl`, cwd: '/tmp',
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
    pidLive: () => !s.gone,
    signalClaude: async () => { s.keys.push('SIGTERM'); return { ok: true }; },
    log: (line) => { s.logs.push(String(line)); },
    QUIT_WAIT_MS: 400, QUIT_LOOK_MS: 50, SUBMIT_BEAT_MS: 0,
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
      if (p.went || s.gone) break;
    }
    const last = per[per.length - 1];
    if (!last.went) fns.finishRestart('tk', rec, { delivered: false, dropped: 'timeout' });
    return {
      went: last.went, box: s.text, keys: s.keys, enters: s.enters, clears: s.clears, failedReads: s.failed,
      drops: s.logs.filter((l) => l.includes(DROP_LINE)).length,
      typedAt: per.filter((p) => p.keys.length).map((p) => `${p.at}s:${p.keys.join('+')}`),
      clearOwn: per.every((p) => !p.keys.includes('C-u') || (p.keys.includes('/exit') && p.keys.indexOf('/exit') < p.keys.indexOf('C-u'))),
    };
  };
  return { s, rec, fns, request };
}

const count = (keys, k) => keys.filter((x) => x === k).length;
const onItsOwn = (o) => o.enters.every((e) => e.box.trim() === '/exit' && !e.prompt && !e.work && !e.busy);
const keeps = (o) => count(o.keys, '/exit') <= 2 && count(o.keys, 'C-u') <= 2 && o.keys.every((k) => KEYS.has(k)) && o.clearOwn
  && onItsOwn(o) && o.clears.every((c) => c.box.trim() === '/exit' && !c.prompt);
/** At the gate read that goes with the first poll's Enter, once its capture is taken. */
const atTheLook = (s, n) => s.poll === 0 && n === 4 && s.text === '/exit' && !s.did;

test('FINDING 1: the gate read awaits after its capture (startupGate\'s tmux read; the transcript re-read of a moved run): a key the person types, or a turn Claude Code starts on its own, in that window is not in the look, and the Enter lands on it', async (t) => {
  const typed = await world({ onDisplay: (s, n) => { if (atTheLook(s, n)) { s.did = true; s.text += ' now'; } } }).request();
  const turned = await world({ onDisplay: (s, n, now) => { if (atTheLook(s, n)) { s.did = true; s.turnAt = now; s.hookless = true; } } }).request();
  const moved = await world({
    onDisplay: (s, n) => { if (atTheLook(s, n)) { s.did = true; s.run = 2; } },
    onTurnRead: async (s, file) => {
      if (s.did && !s.typed && file.endsWith('/2.jsonl')) {
        await new Promise((r) => setTimeout(r, 20)); // a slow disk: the new run's transcript read
        s.typed = true;
        s.text += ' now';
      }
    },
  }).request();
  const said = JSON.stringify({ typed, turned, moved });
  t.diagnostic(said);
  assert.ok(onItsOwn(typed), `an Enter only on exactly the daemon's /exit: the person's " now" came during startupGate's display-message, after the capture the Enter took as its look: ${said}`);
  assert.ok(onItsOwn(turned), `no Enter while Claude Code runs a turn of its own: it started during startupGate's display-message, after the capture and the transcript read: ${said}`);
  assert.ok(onItsOwn(moved), `an Enter only on exactly the daemon's /exit: the person's " now" came during the moved run's transcript re-read, after the capture: ${said}`);
});

test('FINDING 3: the look holds on more than /exit in the box (draft) at three polls running, the person clearing it each time: at most two /exit in the request, no key on the person\'s text, no other key', async (t) => {
  const o = await world({
    onRead: (s, n) => { if (n === 4 && s.text === '/exit' && s.glued < 3) { s.glued += 1; s.text += ' x'; } },
    person: (now, s) => { if (s.text.endsWith(' x')) s.text = ''; },
  }).request();
  const said = JSON.stringify(o);
  t.diagnostic(said);
  assert.ok(keeps(o), `at most two /exit and two C-u, no other key, every key on the daemon's own text: ${said}`);
});

test('FINDING 4: the drop\'s journal line only when a read saw the daemon\'s /exit in the box (not when the look and every read after it did not come back, nor when a dialog came up at the look and stayed), and only once', async (t) => {
  const blind = await world({ onRead: (s, n) => { if (s.poll === 0 && n === 4) s.blind = true; } }).request();
  const dialog = await world({ onRead: (s, n) => { if (s.poll === 0 && n === 4) s.prompt = true; } }).request();
  const w = world({ until: 20_000, clearFails: true, onRead: (s, n, now) => { if (n === 4 && now >= 30_000) s.workAgain = true; } });
  const left = await w.request();
  w.fns.finishRestart('tk', w.rec, { delivered: false, dropped: 'timeout' });
  const twice = w.s.logs.filter((l) => l.includes(DROP_LINE)).length;
  const said = JSON.stringify({ blind, dialog, left, twice });
  t.diagnostic(said);
  assert.ok(left.drops === 1 && twice === 1 && left.box === '/exit', `the /exit a look saw stays to the drop: its line, once, and a second settle writes none: ${said}`);
  assert.equal(blind.drops, 0, `no read came back after the /exit was typed: nothing saw it in the box, so no line says it is there: ${said}`);
  assert.equal(dialog.drops, 0, `a dialog covered the box from the look to the drop: no read saw the /exit in the box, so no line says it is there: ${said}`);
});
