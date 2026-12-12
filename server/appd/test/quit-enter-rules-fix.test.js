'use strict';
// The restart quit's Enter rules after the M3 fix (Train M). Lifted cycleSession, restartHold,
// backgroundCount, quitClaude, submitExit, awaitQuit, backOutOfExitDialog, enterAfterLook,
// finishRestart, checkGates, startupGate and paneStartFacts (the REAL gate read) over the real
// lib/typing, lib/pane, lib/runtime and lib/sidequestion, fed quit-enter-rules-confirm's stand-in
// pane, tmux and transcript: no daemon, no tmux, no port, no disk. The reads of a poll are numbered:
// 1 restartHold's gate read, 2 quitClaude's first look, 3 submitExit's read, 4 the capture inside the
// gate read that goes with the Enter, 5 the capture taken after that gate read returns (the last
// look), 6 a clear's.
//
//   2  The capture after the gate read is the last await before the Enter: the session's state word
//      says a turn runs (a prompt hook fired after the gate's capture, no working row yet), or that
//      capture does not come back: no Enter then; the /exit is entered only at a later look.
//   4  At most two /exit per request on every variant: a look that does not come back and the
//      person clearing the box each time types no third /exit (the restart holds to the drop, the
//      box clean); the drop's journal line only when a read saw the daemon's /exit in the box; a
//      draft the person leaves after the daemon's /exit gets no key at all.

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
 * quit-enter-rules-confirm's stand-in Claude Code, read through the real gate: `onRead(s, n, now)`
 * before every read, `onDisplay(s, n, now)` at startupGate's tmux display-message (after the gate's
 * capture), `person(now, s)` before every poll. `s.word`: the state word the session's state file
 * holds, when set (a prompt hook's 'running'); otherwise as the turn says.
 */
function world({ until = 0, person = null, onRead = null, onDisplay = null } = {}) {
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
    workAgain: false, turnAt: null, turnMs: TURN_MS, word: null, n: 0, poll: -1,
  };
  const works = () => clock.skew < until || s.workAgain;
  const busy = () => s.turnAt !== null && clock.skew < s.turnAt + s.turnMs;
  const shows = () => works() && s.text.trim() === '/exit';
  const stateWord = () => s.word || (busy() ? 'running' : 'idle');
  const screen = () => {
    if (s.gone) return ['$ '];
    if (s.prompt) return asks.slice();
    const out = base.slice();
    out[caret] = base[caret] + s.text;
    if (!shows()) out[hint] = NO_WORK;
    if (busy()) out.splice(caret - 1, 0, SPINNER);
    return out;
  };
  const seen = () => ({ box: s.text, prompt: s.prompt, busy: busy(), work: shows(), word: stateWord() });
  const read = () => {
    s.n += 1;
    if (onRead) onRead(s, s.n, clock.skew);
    if (s.failNext) { s.failNext = false; s.failed += 1; return null; }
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
  const transcriptBoundaryAsync = async () => {
    const idle = !busy();
    return { idle, lastKind: idle ? 'assistant' : 'user', unknown: false, bytes: 64 * 1024 };
  };
  const readSessionState = () => ({ state: stateWord(), sessionId: sid(1), transcript: '/nonexistent/1.jsonl', cwd: '/tmp' });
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
  return { s, request };
}

const count = (keys, k) => keys.filter((x) => x === k).length;
const onItsOwn = (o) => o.enters.every((e) => e.box.trim() === '/exit' && !e.prompt && !e.work && !e.busy && e.word !== 'running');
const keeps = (o) => count(o.keys, '/exit') <= 2 && count(o.keys, 'C-u') <= 2 && o.keys.every((k) => KEYS.has(k)) && o.clearOwn
  && onItsOwn(o) && o.clears.every((c) => c.box.trim() === '/exit' && !c.prompt);
/** At the gate read that goes with the first poll's Enter, once its capture is taken. */
const atTheLook = (s, n) => s.poll === 0 && n === 4 && s.text === '/exit' && !s.did;

test('attack 2: after the gate read the state word says a turn runs (no working row yet), or the capture taken after it does not come back: no Enter then; the /exit is entered only at a later look', async (t) => {
  const word = await world({
    // At the capture taken after the gate read (5): the gate's own state word said idle.
    onRead: (s, n) => { if (s.poll === 0 && n === 5 && s.text === '/exit' && !s.did) { s.did = true; s.word = 'running'; } },
    person: (now, s) => { if (now >= 10_000) s.word = null; },
  }).request();
  const lost = await world({ onDisplay: (s, n) => { if (atTheLook(s, n)) { s.did = true; s.failNext = true; } } }).request();
  const lostThenTyped = await world({
    onDisplay: (s, n) => {
      if (atTheLook(s, n)) { s.did = true; s.failNext = true; } else if (s.poll === 1 && n === 4 && s.text === '/exit') s.text += ' now';
    },
  }).request();
  const said = JSON.stringify({ word, lost, lostThenTyped });
  t.diagnostic(said);
  for (const o of [word, lost, lostThenTyped]) assert.ok(keeps(o), `at most two /exit and two C-u, no other key, every Enter on exactly /exit with no turn: ${said}`);
  assert.ok(word.went && JSON.stringify(word.keys) === '["/exit","C-u","/exit","Enter"]' && word.typedAt[0] === '0s:/exit+C-u',
    `the state word read at the last look holds the Enter and that attempt's /exit is cleared; the Enter comes after the turn: ${said}`);
  assert.ok(lost.went && JSON.stringify(lost.typedAt) === '["0s:/exit","3.4s:Enter"]' && lost.clears.length === 0,
    `no Enter and no clear when the last capture does not come back; the Enter at the next look: ${said}`);
  assert.ok(!lostThenTyped.went && JSON.stringify(lostThenTyped.keys) === '["/exit"]' && lostThenTyped.box === '/exit now',
    `the person's words typed after the next gate read's capture get no Enter: ${said}`);
});

test('attack 4: at most two /exit per request when every look is lost and the person clears the box each time; the drop\'s line only when a read saw the daemon\'s /exit; a draft left after it gets no key', async (t) => {
  const lostLoop = await world({
    onDisplay: (s, n) => { if (n === 4 && s.text === '/exit') s.failNext = true; },
    person: (now, s) => { if (s.text === '/exit') s.text = ''; },
  }).request();
  const dialogThenWork = await world({
    onRead: (s, n) => { if (s.poll === 0 && n === 4) s.prompt = true; },
    person: (now, s) => { if (now >= 10_000 && s.prompt) { s.prompt = false; s.workAgain = true; } },
  }).request();
  const draftStays = await world({ onRead: (s, n) => { if (n === 4 && s.text === '/exit' && !s.glued) { s.glued = true; s.text += ' x'; } } }).request();
  const said = JSON.stringify({ lostLoop, dialogThenWork, draftStays });
  t.diagnostic(said);
  for (const o of [lostLoop, dialogThenWork, draftStays]) assert.ok(keeps(o), `at most two /exit and two C-u, no other key: ${said}`);
  assert.ok(!lostLoop.went && JSON.stringify(lostLoop.keys) === '["/exit","/exit"]' && lostLoop.box === '' && lostLoop.drops === 0,
    `two /exit, then held to the drop with the box clean: ${said}`);
  assert.ok(!dialogThenWork.went && JSON.stringify(dialogThenWork.keys) === '["/exit"]' && dialogThenWork.box === '/exit' && dialogThenWork.drops === 1,
    `a later read saw the /exit under the work: no key, and the drop's line once: ${said}`);
  assert.ok(!draftStays.went && JSON.stringify(draftStays.keys) === '["/exit"]' && draftStays.box === '/exit x' && draftStays.drops === 0,
    `the person's draft after the daemon's /exit stays as they left it: ${said}`);
});
