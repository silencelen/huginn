'use strict';
// A held restart after 5e76e19eb: after a look hold's 30 s, restartHold counts a box holding
// exactly /exit as empty for the let-go, and quitClaude gives that leftover /exit its Enter with
// no new /exit. Lifted cycleSession, restartHold, backgroundCount, quitClaude, submitExit,
// awaitQuit, backOutOfExitDialog and enterAfterLook over the real lib/typing, lib/pane and
// lib/runtime, fed quit-hold-confirm4's stand-in pane (fixtures/prompts): no daemon, no tmux, no
// port, no disk. In every case the look's /exit stays in the box (the read that decides its clear
// does not come back) and the work under it ends at 20 s; the let-go read then comes at ~30 s.
//
//   1  FINDING (attack 1): the leftover /exit's Enter is not decided again at the read that goes
//      with it. (turn) Claude Code starts a turn of its own as the work ends (its task
//      notification) right after the let-go's gate read: every later read draws the turn running
//      above the box, and the Enter still lands. Whether a turn runs is decided once, at the gate
//      read (checkGates' idle); quitClaude, submitExit and enterAfterLook never decide it again
//      (typing.paneBlocks counts only modal and trust). (longer) The person adds " now" after the
//      /exit between submitExit's read and the Enter's: that read shows "/exit now", enterRefusal
//      does not refuse it on the plain capture enterAfterLook makes, and the Enter sends it.
//   2  GUARD (attacks 1 and 2): at the read that goes with the Enter a prompt is up, or the work
//      shows again: no Enter, no prompt answered; over the request at most two /exit and two C-u,
//      and no other key.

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
const UNTIL = 20_000;
const TURN_MS = 15_000;
const WENT = 'relaunched: the quit went on';
const NO_WORK = '  ⏵⏵ auto mode on (shift+tab to cycle) · ← for agents';
const SPINNER = '✻ Thinking… (4s · esc to interrupt)';
const KEYS = new Set(['/exit', 'C-u', 'Enter']);

/**
 * quit-hold-confirm4's stand-in Claude Code: its work runs until UNTIL and shows in the hint under
 * the box only while /exit is in the box; the read right after the first look that shows it does
 * not come back, once. `at: { n, fn }`: just before the n-th read of a poll (1 = the gate read,
 * 4 = the read that goes with the Enter), once the work has ended with /exit in the box, `fn(s,
 * now)` runs, once. `s.turnAt`: a turn of Claude Code's own runs TURN_MS from then (a row above
 * the box says so; the gate reads it as not idle). Every Enter is logged with what the pane held.
 */
function world({ at = null, person = null } = {}) {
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
    text: '', prompt: false, gone: false, keys: [], enters: [], failNext: false, failed: 0,
    workAgain: false, turnAt: null, n: 0, fired: false,
  };
  const works = () => clock.skew < UNTIL || s.workAgain;
  const busy = () => s.turnAt !== null && clock.skew < s.turnAt + TURN_MS;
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
  const run = async (cmd, args) => {
    if (args[0] !== 'send-keys') return { err: null, stdout: '/tmp\n', stderr: '' };
    const k = args.slice(3);
    const key = k[k.length - 1];
    s.keys.push(key);
    if (key === 'Enter') s.enters.push({ box: s.text, prompt: s.prompt, busy: busy(), work: shows() });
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
    if (at && !s.fired && !works() && !s.prompt && s.text.trim() === '/exit' && s.n === at.n) {
      s.fired = true;
      at.fn(s, clock.skew);
    }
    if (s.failNext) { s.failNext = false; s.failed += 1; return null; }
    if (!s.failed && !s.prompt && shows()) s.failNext = true;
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
  const poll = async () => {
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
  return { s, poll, clock };
}

const count = (keys, k) => keys.filter((x) => x === k).length;
const capped = (keys) => count(keys, '/exit') <= 2 && count(keys, 'C-u') <= 2 && keys.every((k) => KEYS.has(k));
const typedAt = (per) => per.filter((p) => p.keys.length).map((p) => `${p.at}s:${p.keys.join('+')}`);
const runCases = async (cases) => {
  const out = [];
  for (const [who, c] of Object.entries(cases)) {
    const w = world({ at: { n: c.n, fn: c.fn }, person: c.person || null });
    const per = [];
    while (w.clock.skew < QUEUE_MS - POLL_MS) {
      const p = await w.poll();
      per.push(p);
      if (p.went || w.s.gone) break;
    }
    const last = per[per.length - 1];
    out.push({
      who, fired: w.s.fired, failedReads: w.s.failed, went: last.went, lastPollAt: last.at, box: w.s.text,
      prompt: w.s.prompt, keys: w.s.keys, enters: w.s.enters, typedAt: typedAt(per),
    });
  }
  return out;
};

test('FINDING 1 (attack 1): at the read that goes with the leftover /exit\'s Enter, a turn of Claude Code\'s own runs (begun right after the let-go\'s gate read) or the box holds "/exit now": no Enter may land then', async (t) => {
  const out = await runCases({
    turn: { n: 2, fn: (s, now) => { s.turnAt = now; } },
    longer: { n: 4, fn: (s) => { s.text = '/exit now'; } },
  });
  const said = JSON.stringify(out);
  t.diagnostic(said);
  for (const o of out) {
    assert.ok(o.fired && o.failedReads === 1 && o.typedAt[0] === '0s:/exit', `the look typed /exit, its clear's read failed, the change came in a let-go poll (${o.who}): ${said}`);
    assert.ok(capped(o.keys), `at most two /exit and two C-u, no other key (${o.who}): ${said}`);
    assert.ok(o.enters.every((e) => !e.busy && e.box.trim() === '/exit'), `no Enter while a turn runs or on more than /exit (${o.who}): ${said}`);
  }
  const by = Object.fromEntries(out.map((o) => [o.who, o]));
  assert.ok(by.turn.went && by.turn.enters.length === 1 && by.turn.enters[0].box === '/exit', `once the turn has ended the restart goes on with that /exit's Enter: ${said}`);
  assert.ok(!by.longer.went && by.longer.box === '/exit now' && by.longer.enters.length === 0, `the person's longer text stays as they left it, unsent: ${said}`);
});

test('GUARD 2 (attacks 1 and 2): at the read that goes with the leftover /exit\'s Enter, a prompt is up or the work shows again: no Enter, no prompt answered; at most two /exit and two C-u over the request, and no other key', async (t) => {
  const out = await runCases({
    prompt: { n: 4, fn: (s) => { s.prompt = true; }, person: (now, s) => { if (s.fired && s.prompt && now >= 60_000) s.prompt = false; } },
    work: { n: 4, fn: (s) => { s.workAgain = true; } },
  });
  const said = JSON.stringify(out);
  t.diagnostic(said);
  for (const o of out) {
    assert.ok(o.fired && o.failedReads === 1 && o.typedAt[0] === '0s:/exit', `the change came at the Enter's read of a let-go (${o.who}): ${said}`);
    assert.ok(capped(o.keys), `at most two /exit and two C-u, no other key (${o.who}): ${said}`);
    assert.ok(o.enters.every((e) => e.box.trim() === '/exit' && !e.prompt && !e.busy && !e.work), `every Enter on exactly /exit, no prompt, no work (${o.who}): ${said}`);
  }
  const by = Object.fromEntries(out.map((o) => [o.who, o]));
  assert.ok(by.prompt.went && by.prompt.lastPollAt >= 60 && JSON.stringify(by.prompt.keys) === '["/exit","Enter"]', `the prompt is left alone; once it is gone the leftover /exit gets its Enter: ${said}`);
  assert.ok(!by.work.went && by.work.enters.length === 0 && JSON.stringify(by.work.keys) === '["/exit"]', `work back under the box: no Enter, held to the drop: ${said}`);
});
