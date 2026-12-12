'use strict';
// Hostile check of the restart quit's last look (Train M, M3 fix, confirm 2). Lifted cycleSession,
// restartHold, backgroundCount, quitClaude, submitExit, awaitQuit, backOutOfExitDialog,
// enterAfterLook, finishRestart, checkGates, startupGate and paneStartFacts (the REAL gate read) over
// the real lib/typing, lib/pane, lib/runtime and lib/sidequestion, fed a stand-in pane, tmux and
// transcript: no daemon, no tmux, no port, no disk.
//
// The turn under test is one Claude Code starts on its own (a background task's notification): no
// prompt hook fires, so the session's state word stays idle and only the pane shows the turn. It
// begins after the gate read that goes with the /exit's Enter returned, so the capture taken after
// that read (the last look) is the only read that can see it, through typing.workingRowShows.
//
//   1  FINDING: a task list under the working row puts it 13 rows above the box, past the 12 rows
//      workingRowShows reads: the /exit's Enter goes mid-turn.
//   2  GUARD: the same turn with its working row 4 rows above the box holds; the quit goes after the
//      turn, every Enter straight after an `-e` capture, two /exit at most.
//   3  GUARD: a fresh /exit and an /exit left in the box (the last capture did not come back once):
//      each Enter comes straight after an `-e` capture, with no event-loop turn between them.
//   4  FINDING: a phone-width pane (44 columns) wraps the working row: its first row keeps the
//      ellipsis but not the closed parenthesis, parseSpinner refuses it, and the Enter goes mid-turn.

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
const NO_WORK_NARROW = '  ⏵⏵ auto mode on (shift+tab to cycle)';
const NARROW = 44;
// The live working row as Claude Code 2.1.258 draws it (fixtures/prompts/autoupdate-banner-tip-110).
const LIVE = '✽ Photosynthesizing… (3m 52s · ↓ 9.1k tokens)';
const TASKS = [
  'Read the restart queue', 'Find where the drop line is written', 'Write the failing test',
  'Fix the drop line', 'Run the quit tests', 'Run the typing tests', 'Run the guards',
  'Check the raw characters', 'Write the changelog line', 'Commit the fix', 'Hand back',
  'Wait for review',
];
const taskRows = (n) => TASKS.slice(0, n).map((t, i) => `${i === 0 ? '  ⎿  ' : '     '}${i < 2 ? '☒' : '☐'} ${t}`);
const sid = (n) => `00000000-0000-4000-8000-00000000000${n}`;

/** Greedy word wrap at `w` columns, as a narrow pane shows a row; rules are cut to the width. */
function wrapRows(rows, w) {
  const out = [];
  for (const raw of rows) {
    const t = pane.stripAnsi(raw).replace(/\s+$/, '');
    if (/^─{8,}$/.test(t)) { out.push('─'.repeat(w)); continue; }
    if (t.length <= w) { out.push(t); continue; }
    const lead = t.match(/^\s*/)[0];
    let cur = '';
    for (const word of t.trim().split(/\s+/)) {
      const next = cur ? `${cur} ${word}` : lead + word;
      if (next.length > w && cur) { out.push(cur); cur = word; } else cur = next;
    }
    if (cur) out.push(cur);
  }
  return out;
}

/**
 * The stand-in Claude Code. `turnRows`: what the pane shows above the box's top rule while the
 * turn runs. The turn starts at the first read after the gate's tmux display-message that follows
 * the daemon's /exit (`startTurn`), lasts TURN_MS, and never changes the state word (idle).
 * `failLast`: that same read does not come back, once. Every awaited stand-in is logged in `s.ops`;
 * each Enter records the op before it and whether the event loop turned since the last capture.
 */
function world({ narrow = false, turnRows = [], startTurn = false, failLast = false } = {}) {
  let base = load('statusline-background-80.txt');
  if (narrow) base = wrapRows(base, NARROW);
  let caret = -1;
  let hint = -1;
  base.forEach((l, i) => {
    const t = pane.stripAnsi(l);
    if (t.startsWith('❯')) caret = i;
    if (/^\s*⏵⏵/.test(t)) hint = i;
  });
  assert.ok(caret >= 2 && hint > caret, 'the box row and the hint row');
  const clock = { skew: 0 };
  class StandInDate extends Date { static now() { return Date.now() + clock.skew; } }
  const s = {
    text: '', gone: false, keys: [], enters: [], ops: [], checks: [], logs: [], failNext: false,
    turnAt: null, armed: false, started: false, failed: 0, n: 0, macro: 0, macroAtCap: 0, poll: 0, typedAt: [],
  };
  const busy = () => s.turnAt !== null && clock.skew < s.turnAt + TURN_MS;
  const screen = () => {
    if (s.gone) return ['$ '];
    const out = base.slice();
    out[caret] = (narrow ? '❯ ' : base[caret]) + s.text;
    out[hint] = narrow ? NO_WORK_NARROW : NO_WORK;
    if (busy()) out.splice(caret - 1, 0, ...(narrow ? wrapRows(turnRows, NARROW) : turnRows));
    return out;
  };
  const read = () => {
    s.n += 1;
    if (s.armed) {
      s.armed = false;
      if (startTurn && !s.started) { s.started = true; s.turnAt = clock.skew; }
      if (failLast && !s.failed) { s.failed += 1; return null; }
    }
    return screen();
  };
  const capture = (escapes) => {
    s.ops.push(escapes ? 'capture-e' : 'capture');
    const now = read();
    s.macroAtCap = s.macro;
    setImmediate(() => { s.macro += 1; });
    return now;
  };
  const op = (name, fn) => async (...a) => { s.ops.push(name); return fn(...a); };
  const run = async (cmd, args) => {
    if (args[0] === 'capture-pane') {
      const now = capture(args.includes('-e'));
      return now ? { err: null, stdout: `${now.join('\n')}\n`, stderr: '' } : { err: new Error('stand-in: no read'), stdout: '', stderr: 'no read' };
    }
    if (args[0] === 'display-message') {
      s.ops.push('display');
      if (s.text.trim() === '/exit') s.armed = true;
      return { err: null, stdout: `tk\t${Math.floor((Date.now() + clock.skew) / 1000) - 3600}\tclaude\n`, stderr: '' };
    }
    if (args[0] !== 'send-keys') { s.ops.push(`tmux ${args[0]}`); return { err: null, stdout: '/tmp\n', stderr: '' }; }
    const k = args.slice(3);
    const key = k[k.length - 1];
    if (key === 'Enter') {
      s.checks.push({ prev: s.ops[s.ops.length - 1], turned: s.macro !== s.macroAtCap });
      s.enters.push({ busy: busy(), box: s.text, poll: s.poll });
    }
    s.ops.push(`key ${key}`);
    s.keys.push(key);
    if (k[0] === '-l' && key === '/exit') {
      s.text += '/exit';
      s.typedAt.push(s.poll);
    } else if (key === 'Enter' && s.text.trim() === '/exit') {
      s.text = '';
      s.gone = true;
    } else if (key === 'C-u') {
      s.text = '';
    }
    return { err: null, stdout: '', stderr: '' };
  };
  const capturePaneLines = async (name, { escapes = false } = {}) => {
    const now = capture(escapes);
    if (!now) return null;
    return escapes ? now : now.map((l) => pane.stripAnsi(l));
  };
  const transcriptBoundaryAsync = op('transcript', async () => {
    const idle = !busy();
    return { idle, lastKind: idle ? 'assistant' : 'user', unknown: false, bytes: 64 * 1024 };
  });
  // A notification's turn fires no prompt hook: the state word stays idle all along.
  const readSessionState = () => ({ state: 'idle', sessionId: sid(1), transcript: '/nonexistent/1.jsonl', cwd: '/tmp' });
  const restarts = new Map();
  const { fns } = lift(['cycleSession', 'restartHold', 'backgroundCount', 'quitClaude', 'submitExit', 'awaitQuit',
    'backOutOfExitDialog', 'enterAfterLook', 'finishRestart', 'checkGates', 'startupGate', 'paneStartFacts'], {
    Date: StandInDate,
    HOLD_RECHECK_MS, EXIT_DIALOG_HOLD_MS: 60_000, typing, runtimeLib, sideLib,
    transcriptBoundaryAsync, readSessionState, transcriptPath: () => null,
    launchAgeMs: () => null, launchingAt: new Map(), unmarkedHeld: new Set(), STARTUP_GRACE_MS: 60_000, rememberBorn: () => {},
    attachedCount: op('attached', async () => 0), cycleBusy: null, loadLull: () => true,
    backgroundWorkBounded: op('background', async () => ({ shells: [], agents: 0 })), parseBackgroundHint: pane.parseBackgroundHint,
    sessionExists: op('exists', async (name, out) => { out.panePid = 4242; return true; }),
    fs: { existsSync: () => true },
    sessreg: { UUID_RE: /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i },
    ensureTranscriptFile: op('ensure', async () => null),
    claudeProcessOf: () => ({ pid: 4243, start: 1, argv: ['claude'] }),
    registryCached: () => ({}), WORKDIR: '/tmp',
    relaunchCommandFor: () => ({ command: 'claude', how: 'stand-in', ceiling: null }),
    runtimeOf: () => ({ gen: 1 }), sessionBorn: new Map(),
    relaunchInPane: async () => { throw new Error(WENT); },
    RESTART_RETRY_MS: 10,
    capturePaneLines, run, exitDialog: pane.exitDialog,
    sleep: op('sleep', (ms) => new Promise((r) => setTimeout(r, Math.min(ms, 10)))),
    pidLive: () => !s.gone,
    signalClaude: op('signal', async () => { s.keys.push('SIGTERM'); return { ok: true }; }),
    log: (line) => { s.logs.push(String(line)); },
    QUIT_WAIT_MS: 400, QUIT_LOOK_MS: 50, SUBMIT_BEAT_MS: 0,
    restarts, restartGaveUp: new Map(), restartBackoff: new Map(), sweepStats: { cycled: 0, backedOff: 0 },
    SWEEP_QUEUE_WAIT_MS: 60_000, SWEEP_BACKOFF_MS: 600_000, durationWords: (ms) => `${Math.round(ms / 1000)}s`,
  });
  const rec = { phase: 'queued', since: Date.now(), force: false, by: 'route', early: false, blockedBy: null, oldGen: null, lastHold: null, exitDialogAt: null, onDone: null };
  restarts.set('tk', rec);
  const request = async () => {
    let went = false;
    while (!went && !s.gone && clock.skew < QUEUE_MS - POLL_MS) {
      s.poll += 1;
      s.n = 0;
      try { await fns.cycleSession('tk', rec); } catch (e) { if (e.message !== WENT) throw e; went = true; }
      clock.skew += POLL_MS;
    }
    if (!went && !s.gone) fns.finishRestart('tk', rec, { delivered: false, dropped: 'timeout' });
    return { went: went || s.gone };
  };
  return { s, request };
}

const exits = (s) => s.keys.filter((k) => k === '/exit').length;
const tail = (s) => `keys ${JSON.stringify(s.keys)}; enters ${JSON.stringify(s.enters)}; log ${JSON.stringify(s.logs.slice(-4))}`;

test('FINDING 1: a working row 13 rows above the box (a task list under it) is past workingRowShows: the Enter goes mid-turn', async () => {
  const w = world({ turnRows: [LIVE, ...taskRows(12)], startTurn: true });
  await w.request();
  assert.ok(exits(w.s) >= 1 && w.s.started, `the /exit was typed and the turn began after the gate read: ${tail(w.s)}`);
  assert.deepStrictEqual(w.s.enters.filter((e) => e.busy), [],
    `no /exit Enter while Claude Code runs a turn the pane shows: ${tail(w.s)}`);
});

test('GUARD 2: the same turn with its working row 4 rows above the box holds; the quit goes after it, two /exit at most', async () => {
  const w = world({ turnRows: [LIVE, ...taskRows(3)], startTurn: true });
  const r = await w.request();
  assert.ok(w.s.started, `the turn began after the gate read: ${tail(w.s)}`);
  assert.deepStrictEqual(w.s.enters.filter((e) => e.busy), [], `no Enter mid-turn: ${tail(w.s)}`);
  assert.ok(r.went, `the quit went once the turn ended: ${tail(w.s)}`);
  assert.ok(exits(w.s) <= 2, `two /exit at most: ${tail(w.s)}`);
  for (const c of w.s.checks) assert.deepStrictEqual(c, { prev: 'capture-e', turned: false }, `each Enter right after an -e capture: ${JSON.stringify(w.s.checks)}`);
});

test('GUARD 3: a fresh /exit and one left in the box each get their Enter straight after an -e capture, no loop turn between', async () => {
  const fresh = world();
  assert.ok((await fresh.request()).went, `the plain quit went: ${tail(fresh.s)}`);
  const left = world({ failLast: true });
  assert.ok((await left.request()).went, `the left /exit's quit went: ${tail(left.s)}`);
  assert.strictEqual(left.s.failed, 1, 'one read after the gate read did not come back');
  assert.strictEqual(exits(left.s), 1, `the /exit left in the box got its Enter without a second one: ${tail(left.s)}`);
  assert.ok(left.s.enters.length === 1 && left.s.enters[0].poll > left.s.typedAt[0], `that Enter came at a later poll: ${tail(left.s)}`);
  for (const w of [fresh, left]) {
    assert.ok(w.s.checks.length >= 1, 'an Enter was pressed');
    for (const c of w.s.checks) assert.deepStrictEqual(c, { prev: 'capture-e', turned: false }, `each Enter right after an -e capture: ${JSON.stringify(w.s.checks)} ops ${JSON.stringify(w.s.ops.slice(-8))}`);
  }
});

test('FINDING 4: a 44-column pane wraps the working row (the parenthesis on the next row): the Enter goes mid-turn', async () => {
  assert.deepStrictEqual(wrapRows([LIVE], NARROW), ['✽ Photosynthesizing… (3m 52s · ↓ 9.1k', 'tokens)'], 'the row wraps as the pane is narrower than it');
  const w = world({ narrow: true, turnRows: [LIVE], startTurn: true });
  await w.request();
  assert.ok(exits(w.s) >= 1 && w.s.started, `the /exit was typed and the turn began after the gate read: ${tail(w.s)}`);
  assert.deepStrictEqual(w.s.enters.filter((e) => e.busy), [],
    `no /exit Enter while Claude Code runs a turn the pane shows: ${tail(w.s)}`);
});
