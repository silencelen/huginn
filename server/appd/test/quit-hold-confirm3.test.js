'use strict';
// A held restart's bound and its end (ffb1f4488: restartHold keeps the rows under the box read
// after a look that showed work once /exit was typed, holds as background until they change, and
// for good after a second such look). Lifted cycleSession, restartHold, backgroundCount,
// quitClaude, submitExit, awaitQuit, backOutOfExitDialog and enterAfterLook over the real
// lib/typing, lib/pane and lib/runtime, fed a stand-in pane made from fixtures/prompts: no
// daemon, no tmux, no port, no disk. The queue's polls run one after another on a clock moved
// HOLD_RECHECK_MS + 400 ms per poll, so every time the restart keeps ages as it would live.
//
//   1  GUARD (attack 1): over 20 polls of one request on a pane whose work never ends, at most
//      two /exit and C-u pairs, whatever the rows under the box do: a footer that changes on
//      every read, a read after the clear that fails, no closed box after the clear.
//   2  FINDING (attack 2): work that is real and ends about 30 s into the request. After the
//      look hold the restart never goes on before the queue drops it at 10 minutes: rows that
//      never change (the work shows only while /exit is in the box) hold it on the first look,
//      and rows that change on every read spend the second look while the work still runs.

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

const DIR = path.join(__dirname, 'fixtures', 'prompts');
const load = (name) => fs.readFileSync(path.join(DIR, name), 'utf8').split('\n');
const HOLD_RECHECK_MS = 3000;
const POLL_MS = HOLD_RECHECK_MS + 400;
const QUEUE_MS = 10 * 60_000;
const WENT = 'relaunched: the quit went on';
// The mode hint with no work; a ticking footer (a clock in it) changes its spacing on every read.
const noWork = (tick) => `  ⏵⏵ auto mode on${' '.repeat(1 + (tick % 3))}(shift+tab to cycle) · ← for agents`;

/**
 * A stand-in Claude Code whose background work runs while the clock is under `until` ms, and
 * shows in the hint under the box only while /exit is in the box. `tick`: the footer changes on
 * every read. `afterClear`: the first read after a C-u gets no read ('fail') or no closed box
 * ('nobox'). An Enter on /exit draws the exit prompt while the work runs (any key but Esc stops
 * it); once the work ended, Claude leaves.
 */
function world({ until = Infinity, tick = false, afterClear = null } = {}) {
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
  const works = () => clock.skew < until;
  const s = { text: '', prompt: false, gone: false, asked: 0, keys: [], reads: 0, cleared: false };
  const screen = () => {
    if (s.gone) return ['$ '];
    if (s.prompt) return asks.slice();
    const out = base.slice();
    out[caret] = base[caret] + s.text;
    if (!(works() && s.text.trim() === '/exit')) out[hint] = noWork(tick ? s.reads : 0);
    return out;
  };
  const run = async (cmd, args) => {
    if (args[0] !== 'send-keys') return { err: null, stdout: '/tmp\n', stderr: '' };
    const k = args.slice(3);
    const key = k[k.length - 1];
    s.keys.push(key);
    if (s.prompt) {
      if (key === 'Escape') s.prompt = false;
    } else if (k[0] === '-l' && key === '/exit') {
      s.text += '/exit';
    } else if (key === 'Enter' && s.text.trim() === '/exit') {
      s.text = '';
      if (works()) { s.prompt = true; s.asked += 1; } else s.gone = true;
    } else if (key === 'C-u') {
      s.text = '';
      s.cleared = true;
    }
    return { err: null, stdout: '', stderr: '' };
  };
  const capturePaneLines = async (name, { escapes = false } = {}) => {
    s.reads += 1;
    let now = screen();
    if (s.cleared) {
      s.cleared = false;
      if (afterClear === 'fail') return null;
      if (afterClear === 'nobox') now = now.slice(0, caret - 1);
    }
    return escapes ? now : now.map((l) => pane.stripAnsi(l));
  };
  const checkGates = async (name) => {
    const lines = await capturePaneLines(name, { escapes: true });
    return {
      sessionState: { state: 'idle' }, idle: true, noTurnYet: false, lines,
      paneWhy: lines ? typing.paneReadyForInput(lines).why : null,
      composerHolds: lines ? typing.composerText(lines, { dropGhost: true }) : null,
    };
  };
  const { fns } = lift(['cycleSession', 'restartHold', 'backgroundCount', 'quitClaude', 'submitExit', 'awaitQuit',
    'backOutOfExitDialog', 'enterAfterLook'], {
    Date: StandInDate,
    HOLD_RECHECK_MS, EXIT_DIALOG_HOLD_MS: 60_000, checkGates, typing, runtimeLib,
    attachedCount: async () => 0, cycleBusy: null, loadLull: () => true,
    backgroundWorkBounded: async () => ({ shells: [], agents: 0 }), parseBackgroundHint: pane.parseBackgroundHint,
    sessionExists: async (name, seen) => { seen.panePid = 4242; return true; },
    readSessionState: () => ({ sessionId: '00000000-0000-4000-8000-000000000001', transcript: '/nonexistent/t.jsonl', cwd: '/tmp' }),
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
    log: () => {},
    QUIT_WAIT_MS: 400, QUIT_LOOK_MS: 50, SUBMIT_BEAT_MS: 0,
  });
  const rec = { phase: 'queued', since: Date.now(), force: false, by: 'route', early: false, blockedBy: null, oldGen: null, lastHold: null, exitDialogAt: null, onDone: null };
  // One queue poll; the clock then moves on to the next one.
  const poll = async () => {
    const at = Math.round(clock.skew / 100) / 10;
    const before = s.keys.length;
    let r = null;
    let went = false;
    try { r = await fns.cycleSession('tk', rec); } catch (e) { if (e.message !== WENT) throw e; went = true; }
    clock.skew += POLL_MS;
    return { at, ok: r ? r.ok : true, held: r && r.held ? r.held.blockedBy : null, went, keys: s.keys.slice(before) };
  };
  return { s, rec, clock, poll };
}

const count = (keys, k) => keys.filter((x) => x === k).length;
const enterOnExit = (keys) => keys.some((k, i) => k === 'Enter' && i > 0 && keys[i - 1] === '/exit');

test('GUARD 1 (attack 1): over 20 polls of one request on a pane whose work never ends, at most two /exit and C-u pairs and no other key: a footer that changes on every read, a read after the clear that fails, no closed box after the clear', async () => {
  for (const v of [{ tick: true }, { afterClear: 'fail' }, { afterClear: 'nobox' }, { tick: true, afterClear: 'fail' }]) {
    const w = world(v);
    const per = [];
    for (let i = 0; i < 20; i++) per.push(await w.poll());
    const said = `${JSON.stringify(v)}: ${JSON.stringify(per.filter((p) => p.keys.length))}`;
    assert.ok(count(w.s.keys, '/exit') <= 2 && count(w.s.keys, 'C-u') <= 2, `at most two /exit and C-u pairs in 20 polls: ${said}`);
    assert.deepStrictEqual(w.s.keys.filter((k) => k !== '/exit' && k !== 'C-u'), [], `no other key (no Enter on running work): ${said}`);
    assert.equal(w.s.asked, 0, `no prompt drawn: ${said}`);
    assert.ok(per.every((p) => p.ok && p.held === 'background' && !p.went), `every poll holds as background: ${said}`);
  }
});

test('FINDING 2 (attack 2): work that is real and ends about 30 s into the request: the restart goes on before the queue drops it at 10 minutes, with no Enter while the work ran and at most two pairs, whether the rows under the box never change or change on every read', async () => {
  const out = [];
  for (const tick of [false, true]) {
    const w = world({ until: 30_000, tick });
    const per = [];
    while (w.clock.skew < QUEUE_MS - POLL_MS) {
      const p = await w.poll();
      per.push(p);
      if (p.went || enterOnExit(p.keys)) break;
    }
    const last = per[per.length - 1];
    out.push({
      footer: tick ? 'ticking' : 'unchanged', went: last.went || enterOnExit(last.keys), lastPollAt: last.at, polls: per.length,
      pairs: count(w.s.keys, 'C-u'), asked: w.s.asked, keys: w.s.keys, holds: [...new Set(per.map((p) => p.held))],
      typedAt: per.filter((p) => p.keys.length).map((p) => `${p.at}s:${p.keys.join('+')}`),
    });
  }
  const said = JSON.stringify(out);
  assert.ok(out.every((o) => o.went), `the work ended at 30 s; the restart goes on before the queue's 10 minutes: ${said}`);
  assert.ok(out.every((o) => o.asked === 0 && o.pairs <= 2), `no Enter while the work ran, at most two pairs: ${said}`);
});
