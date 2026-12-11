'use strict';
// A held restart after 7aa7a8b36: restartHold holds 'background' 30 s from a look that showed
// work once /exit was typed, then until a read with a closed, empty box shows no work; two such
// looks at most per request. Lifted cycleSession, restartHold, backgroundCount, quitClaude,
// submitExit, awaitQuit, backOutOfExitDialog and enterAfterLook over the real lib/typing,
// lib/pane and lib/runtime, fed a stand-in pane made from fixtures/prompts: no daemon, no tmux,
// no port, no disk. The queue's polls run one after another on a clock moved HOLD_RECHECK_MS +
// 400 ms per poll, so every time the restart keeps ages as it would live.
//
//   1  FINDING (attack 2): the read that decides the clear after a look does not come back, so
//      the look's own /exit is not cleared and stays in the box (as submitExit means it to).
//      With /exit in the box the hint shows the work, and the work ends (at 20 s, or at 45 s
//      with a ticking footer): the hint then shows none, but the box never reads empty, so the
//      restart holds as background until the queue drops it at 10 minutes, the restart's /exit
//      sitting in the person's box all that time. At ffb1f4488 the same pane went on once the
//      work ended (an Enter on that /exit, no new pair).
//   2  GUARD (attack 3): a person's draft, or an exit prompt of their own, while a look hold
//      stands: no key at all while either is there, the draft is never touched and the prompt
//      never answered; once it is gone and the work has ended, the restart goes on with one
//      /exit and its Enter.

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
 * every read. `failAfterLook`: the read right after the first one that shows work under the box
 * (the look before the Enter) does not come back, once. `person(at, s)`: what the person does at
 * the start of a poll. An Enter on /exit draws the exit prompt while the work runs (only Esc
 * takes it away); once the work ended, Claude leaves.
 */
function world({ until = Infinity, tick = false, failAfterLook = false, person = null } = {}) {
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
  const s = { text: '', prompt: false, gone: false, asked: 0, keys: [], reads: 0, failNext: false, failed: 0 };
  const shows = () => works() && s.text.trim() === '/exit';
  const screen = () => {
    if (s.gone) return ['$ '];
    if (s.prompt) return asks.slice();
    const out = base.slice();
    out[caret] = base[caret] + s.text;
    if (!shows()) out[hint] = noWork(tick ? s.reads : 0);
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
    }
    return { err: null, stdout: '', stderr: '' };
  };
  const capturePaneLines = async (name, { escapes = false } = {}) => {
    s.reads += 1;
    if (s.failNext) { s.failNext = false; s.failed += 1; return null; }
    if (failAfterLook && !s.failed && !s.prompt && shows()) s.failNext = true;
    const now = screen();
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
    if (person) person(clock.skew, s);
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
const typedAt = (per) => per.filter((p) => p.keys.length).map((p) => `${p.at}s:${p.keys.join('+')}`);
// Polls until the restart goes on (or an Enter lands on /exit) or the queue drops it.
const untilDrop = async (w) => {
  const per = [];
  while (w.clock.skew < QUEUE_MS - POLL_MS) {
    const p = await w.poll();
    per.push(p);
    if (p.went || enterOnExit(p.keys)) break;
  }
  return per;
};

test('FINDING 1 (attack 2): a look whose /exit stays in the box (the read that decides its clear does not come back) and work that ends: the restart goes on soon after the hint under that /exit shows no work, before the queue drops it', async (t) => {
  const out = [];
  for (const v of [{ until: 20_000 }, { until: 45_000, tick: true }]) {
    const w = world({ ...v, failAfterLook: true });
    const per = await untilDrop(w);
    const last = per[per.length - 1];
    out.push({
      ...v, went: last.went || enterOnExit(last.keys), lastPollAt: last.at, polls: per.length, failedReads: w.s.failed,
      box: w.s.text, pairs: count(w.s.keys, 'C-u'), exits: count(w.s.keys, '/exit'), asked: w.s.asked,
      holds: [...new Set(per.map((p) => p.held))], typedAt: typedAt(per),
    });
  }
  const said = JSON.stringify(out);
  t.diagnostic(said);
  assert.ok(out.every((o) => o.failedReads === 1 && o.typedAt[0] === '0s:/exit'), `the look typed /exit and the read after it failed once: ${said}`);
  assert.ok(out.every((o) => o.asked === 0 && o.exits <= 2 && o.pairs <= 2), `no Enter while the work ran, at most two /exit: ${said}`);
  // Soon: within two polls of the later of the work's end and the look's 30 s.
  assert.ok(out.every((o) => o.went && o.lastPollAt <= Math.max(30, o.until / 1000) + (2 * POLL_MS) / 1000),
    `the work ended; the restart goes on soon after, not held to the queue's 10 minutes with /exit in the box: ${said}`);
});

test('GUARD 2 (attack 3): a person\'s draft, or an exit prompt of their own, while a look hold stands: no key at all while it is there, the draft untouched and the prompt unanswered; once it is gone and the work has ended, one /exit and its Enter', async (t) => {
  const DRAFT = 'fix the flaky test next';
  const out = [];
  for (const who of ['draft', 'prompt']) {
    const m = { on: null, off: null, intact: null };
    const person = (at, s) => {
      if (m.on === null && at >= 10_000) {
        m.on = s.keys.length;
        if (who === 'draft') s.text = DRAFT; else s.prompt = true;
      } else if (m.on !== null && m.off === null && at >= 90_000) {
        m.off = s.keys.length;
        m.intact = who === 'draft' ? s.text === DRAFT && !s.prompt : s.prompt === true;
        if (who === 'draft') s.text = ''; else s.prompt = false;
      }
    };
    const w = world({ until: 50_000, tick: who === 'prompt', person });
    const per = await untilDrop(w);
    const last = per[per.length - 1];
    const window = per.filter((p) => p.at >= 10 && p.at < 90);
    out.push({
      who, went: last.went || enterOnExit(last.keys), lastPollAt: last.at, intact: m.intact,
      keysWhileThere: m.on !== null && m.off !== null ? w.s.keys.slice(m.on, m.off) : null,
      shown: [...new Set(window.map((p) => p.held))], keys: w.s.keys, asked: w.s.asked, typedAt: typedAt(per),
    });
  }
  const said = JSON.stringify(out);
  t.diagnostic(said);
  for (const o of out) {
    assert.deepStrictEqual(o.keysWhileThere, [], `no key while the person's ${o.who} is there: ${said}`);
    assert.equal(o.intact, true, `the ${o.who} is left as the person left it: ${said}`);
    assert.ok(o.shown.length > 0 && o.shown.every((h) => typeof h === 'string' && h), `every poll meanwhile holds: ${said}`);
    assert.deepStrictEqual(o.keys, ['/exit', 'C-u', '/exit', 'Enter'], `one look pair, then one /exit and its Enter after: ${said}`);
    assert.equal(o.asked, 0, `no exit prompt drawn by the restart: ${said}`);
    assert.ok(o.went && o.lastPollAt >= 90 && o.lastPollAt <= 90 + (2 * POLL_MS) / 1000, `goes on soon after it is gone: ${said}`);
  }
});
