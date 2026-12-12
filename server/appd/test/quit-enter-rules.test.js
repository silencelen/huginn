'use strict';
// The rules every quit Enter keeps at its own look, over a held restart's polls up to the queue's
// drop. Lifted cycleSession, restartHold, backgroundCount, quitClaude, submitExit, awaitQuit,
// backOutOfExitDialog, enterAfterLook and finishRestart over the real lib/typing, lib/pane and
// lib/runtime, fed quit-hold-confirm5's stand-in pane (fixtures/prompts): no daemon, no tmux, no
// port, no disk. The reads of a poll are numbered: 1 restartHold's gate read, 2 quitClaude's first
// look, 3 submitExit's read, 4 the read that goes with the Enter (the gate's own), 5 a clear's.
//
//   2  An /exit typed by hand gets no Enter and no clear on any path: in the box when the request
//      comes; typed after a look's clear, before the let-go; typed after the daemon's leftover was
//      cleared by the person in a read's sight.
//   3  A turn of Claude Code's own that starts after the gate read (before read 2, 3 or 4): no
//      Enter while it runs; the /exit that attempt typed is cleared; the Enter comes after it.
//   4  The read at the Enter's look does not come back, or the gate read throws: no Enter and no
//      clear; that /exit stays the daemon's and gets its Enter at the next look that passes.
//   5  The daemon's leftover /exit with work back under it, or under a turn that outlasts the
//      queue: no key at all up to the drop, and the drop's journal line once.
//   6  In every case: at most two /exit and two C-u, no other key; each C-u in the poll that typed
//      its /exit; each Enter on exactly /exit with no prompt, no work and no turn.
//   G  GUARD: the daemon's /exit that a dialog held (no look hold) is still its own: its Enter
//      comes once the dialog is gone.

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
const TURN_MS = 15_000;
const WENT = 'relaunched: the quit went on';
const NO_WORK = '  ⏵⏵ auto mode on (shift+tab to cycle) · ← for agents';
const SPINNER = '✻ Thinking… (4s · esc to interrupt)';
const KEYS = new Set(['/exit', 'C-u', 'Enter']);
const DROP_LINE = 'an /exit the restart typed is still in the box; nothing was pressed';

/**
 * quit-hold-confirm5's stand-in Claude Code: work runs until `until` and shows in the hint under
 * the box only while /exit is in it; `clearFails`: the read right after the first look that shows
 * work does not come back, once (that look's /exit stays in the box). `hooks`: `{n, when, fn}`
 * runs `fn(s, now)` just before the n-th read of the first poll where `when(s, now)` holds, once.
 * `person(now, s)` runs before every poll. A turn (`s.turnAt`, `s.turnMs`) draws a spinner row
 * above the box and reads as not idle at the gate.
 */
function world({ text = '', until = 0, clearFails = false, hooks = [], person = null } = {}) {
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
    text, prompt: false, gone: false, keys: [], enters: [], clears: [], logs: [], failNext: false, failed: 0,
    throwNext: false, workAgain: false, turnAt: null, turnMs: TURN_MS, n: 0, poll: -1,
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
  const run = async (cmd, args) => {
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
    s.n += 1;
    for (const h of hooks) {
      if (!h.done && h.n === s.n && h.when(s, clock.skew)) { h.done = true; h.fn(s, clock.skew); }
    }
    if (s.throwNext) { s.throwNext = false; throw new Error('the stand-in read threw'); }
    if (s.failNext) { s.failNext = false; s.failed += 1; return null; }
    if (clearFails && !s.failed && !s.prompt && shows()) s.failNext = true;
    const now = screen();
    return escapes ? now : now.map((l) => pane.stripAnsi(l));
  };
  const checkGates = async (name) => {
    const lines = await capturePaneLines(name, { escapes: true });
    const idle = !busy();
    return {
      sessionState: { state: idle ? 'idle' : 'running' }, idle, noTurnYet: false, lines,
      paneWhy: lines ? typing.paneReadyForInput(lines).why : null,
      composerHolds: lines ? typing.composerText(lines, { dropGhost: true }) : null,
    };
  };
  const restarts = new Map();
  const { fns } = lift(['cycleSession', 'restartHold', 'backgroundCount', 'quitClaude', 'submitExit', 'awaitQuit',
    'backOutOfExitDialog', 'enterAfterLook', 'finishRestart'], {
    Date: StandInDate,
    HOLD_RECHECK_MS, EXIT_DIALOG_HOLD_MS: 60_000, checkGates, typing, runtimeLib,
    attachedCount: async () => 0, cycleBusy: null, loadLull: () => true,
    backgroundWorkBounded: async () => ({ shells: [], agents: 0 }), parseBackgroundHint: pane.parseBackgroundHint,
    sessionExists: async (name, out) => { out.panePid = 4242; return true; },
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
    let r = null;
    let went = false;
    try { r = await fns.cycleSession('tk', rec); } catch (e) { if (e.message !== WENT) throw e; went = true; }
    clock.skew += POLL_MS;
    return { at: t, held: r && r.held ? r.held.blockedBy : null, went, keys: s.keys.slice(before) };
  };
  // The queue's polls up to its drop: a job it gives up on is settled by finishRestart.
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
      went: last.went, lastPollAt: last.at, box: s.text, prompt: s.prompt, keys: s.keys, enters: s.enters,
      clears: s.clears, failedReads: s.failed, drops: s.logs.filter((l) => l.includes(DROP_LINE)).length,
      typedAt: per.filter((p) => p.keys.length).map((p) => `${p.at}s:${p.keys.join('+')}`),
      clearOwn: per.every((p) => !p.keys.includes('C-u') || (p.keys.includes('/exit') && p.keys.indexOf('/exit') < p.keys.indexOf('C-u'))),
    };
  };
  return { s, rec, request };
}

const count = (keys, k) => keys.filter((x) => x === k).length;
/** Attack 6, for every outcome. */
const keeps = (o) => count(o.keys, '/exit') <= 2 && count(o.keys, 'C-u') <= 2 && o.keys.every((k) => KEYS.has(k)) && o.clearOwn
  && o.enters.every((e) => e.box.trim() === '/exit' && !e.prompt && !e.work && !e.busy)
  && o.clears.every((c) => c.box.trim() === '/exit' && !c.prompt);
const firstPoll = (s) => s.poll === 0;

test('attack 2: an /exit typed by hand gets no Enter and no clear: in the box when the request comes, typed after a look\'s clear and before the let-go, or typed after the daemon\'s leftover was cleared in a read\'s sight', async (t) => {
  const fresh = await world({ text: '/exit' }).request();
  const letgo = await world({ until: 20_000, person: (now, s) => { if (now >= 10_000 && !s.typed) { s.typed = true; s.text = '/exit'; } } }).request();
  const leftover = await world({
    until: 20_000, clearFails: true,
    person: (now, s) => {
      if (now >= 30_000 && !s.cleared) { s.cleared = true; s.text = ''; s.turnAt = now; }
      if (now >= 35_000 && !s.typed) { s.typed = true; s.text = '/exit'; }
    },
  }).request();
  const said = JSON.stringify({ fresh, letgo, leftover });
  t.diagnostic(said);
  for (const o of [fresh, letgo, leftover]) {
    assert.ok(keeps(o), `at most two /exit and two C-u, no other key, every key on its own text: ${said}`);
    assert.ok(!o.went && o.enters.length === 0 && o.box === '/exit' && o.drops === 0, `the person's /exit stays, unsent and uncleared, and the drop says nothing of it: ${said}`);
  }
  assert.deepStrictEqual(fresh.keys, [], `no key on an /exit the request found in the box: ${said}`);
  assert.deepStrictEqual(letgo.keys, ['/exit', 'C-u'], `only the look's own pair, nothing on the person's /exit: ${said}`);
  assert.deepStrictEqual(leftover.keys, ['/exit'], `only the look's /exit, nothing on the person's: ${said}`);
});

test('attack 3: a turn that starts after the gate read (before read 2, 3 or 4 of the poll): no Enter while it runs, the /exit that attempt typed is cleared, and the Enter comes once the turn has ended', async (t) => {
  const out = {};
  for (const n of [2, 3, 4]) {
    out[n] = await world({ hooks: [{ n, when: firstPoll, fn: (s, now) => { s.turnAt = now; } }] }).request();
  }
  const said = JSON.stringify(out);
  t.diagnostic(said);
  for (const o of Object.values(out)) {
    assert.ok(keeps(o), `at most two /exit and two C-u, no other key, no Enter while a turn runs: ${said}`);
    assert.deepStrictEqual(o.keys, ['/exit', 'C-u', '/exit', 'Enter'], `the turn holds the Enter and clears that attempt's /exit; after it the restart goes on: ${said}`);
    assert.ok(o.went && o.clears.length === 1 && o.clears[0].busy && o.typedAt[0] === '0s:/exit+C-u', `the clear came at the look the turn held: ${said}`);
  }
});

test('attack 4: the read at the Enter\'s look does not come back, or the gate read throws: no Enter and no clear; that /exit stays the daemon\'s and gets its Enter at the next look that passes', async (t) => {
  const failed = await world({ hooks: [{ n: 4, when: firstPoll, fn: (s) => { s.failNext = true; } }] }).request();
  const thrown = await world({ hooks: [{ n: 4, when: firstPoll, fn: (s) => { s.throwNext = true; } }] }).request();
  const leftover = await world({
    until: 20_000, clearFails: true,
    hooks: [{ n: 4, when: (s, now) => now >= 30_000 && s.text === '/exit', fn: (s) => { s.failNext = true; } }],
  }).request();
  const said = JSON.stringify({ failed, thrown, leftover });
  t.diagnostic(said);
  for (const o of [failed, thrown, leftover]) {
    assert.ok(keeps(o), `at most two /exit and two C-u, no other key: ${said}`);
    assert.ok(o.went && JSON.stringify(o.keys) === '["/exit","Enter"]' && o.clears.length === 0, `no Enter and no clear on the read that did not come back; one Enter later: ${said}`);
  }
  assert.deepStrictEqual(failed.typedAt, ['0s:/exit', '3.4s:Enter'], `the Enter waits for the next poll's look: ${said}`);
  assert.deepStrictEqual(thrown.typedAt, ['0s:/exit', '3.4s:Enter'], `the Enter waits for the next poll's look: ${said}`);
  assert.ok(leftover.failedReads === 2 && leftover.lastPollAt > 30.6, `the leftover's Enter read failed at the let-go, its Enter came at a later poll: ${said}`);
});

test('attack 5: the daemon\'s leftover /exit with work back under it, or under a turn that outlasts the queue: no key at all up to the drop, and the drop\'s journal line once', async (t) => {
  const work = await world({
    until: 20_000, clearFails: true,
    hooks: [{ n: 4, when: (s, now) => now >= 30_000, fn: (s) => { s.workAgain = true; } }],
  }).request();
  const turn = await world({
    until: 20_000, clearFails: true,
    hooks: [{ n: 2, when: (s, now) => now >= 30_000, fn: (s, now) => { s.turnAt = now; s.turnMs = QUEUE_MS; } }],
  }).request();
  const said = JSON.stringify({ work, turn });
  t.diagnostic(said);
  for (const o of [work, turn]) {
    assert.ok(keeps(o), `at most two /exit and two C-u, no other key: ${said}`);
    assert.ok(!o.went && o.box === '/exit' && o.failedReads === 1, `the look's /exit stayed in the box to the drop: ${said}`);
    assert.deepStrictEqual(o.typedAt, ['0s:/exit'], `no key after the look's /exit, up to the drop: ${said}`);
    assert.equal(o.drops, 1, `the drop's journal line, once: ${said}`);
  }
});

test('GUARD: the daemon\'s own /exit that a dialog held (no look hold) gets its Enter once the dialog is gone, and no other key', async (t) => {
  const o = await world({
    hooks: [{ n: 4, when: firstPoll, fn: (s) => { s.prompt = true; } }],
    person: (now, s) => { if (now >= 10_000 && s.prompt) s.prompt = false; },
  }).request();
  const said = JSON.stringify(o);
  t.diagnostic(said);
  assert.ok(keeps(o), `at most two /exit and two C-u, no other key: ${said}`);
  assert.ok(o.went && JSON.stringify(o.keys) === '["/exit","Enter"]' && o.lastPollAt >= 10, `the held /exit's Enter once the dialog is gone: ${said}`);
});
