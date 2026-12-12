'use strict';
// A hostile check of the labelled input box (lib/pane boxTopRule, read by lib/typing composerBox
// and boxBottomRow). Test 1 reads lib/typing directly; tests 2 and 3 lift the daemon's own restart
// path (cycleSession, restartHold, quitClaude, submitExit, awaitQuit, enterAfterLook, finishRestart,
// checkGates, startupGate, paneStartFacts) over the real lib/typing, lib/pane, lib/runtime and
// lib/sidequestion, fed quit-enter-rules-fix's stand-in pane, tmux and transcript with the box's top
// rule replaced by each labelled shape Claude Code draws (the labels dim): no daemon, no tmux, no
// port, no disk. The reads of a poll are numbered as there: 1 restartHold's gate read, 2
// quitClaude's first look, 3 submitExit's read, 4 the capture inside the gate read that goes with
// the Enter, 5 the capture taken after that gate read returns (the last look), 6 a clear's.
//
//   1  Rows drawn under a `!` box (a dialog whose question is as wide as the pane over its cursored
//      option, with no rule under it; markdown, diff and graph rows over a quoted `❯ /model` and a
//      plain rule) are no top: the `!` box stays the box, in shell mode, at 80 and 44 columns.
//   2  The first /exit on a labelled box: typed on submitExit's own read of an empty box, entered
//      only at a look of exactly the /exit with no working row above the box (a working row at the
//      last look holds the Enter with the state word idle), never onto a person's words after it.
//   3  The second /exit on a labelled box (the first taken, Claude Code still up with its box back):
//      typed only on a read whose hint under the box counts no work, and its Enter held at a look
//      that shows work under the box.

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
const ESC = String.fromCharCode(27);
const dim = (s) => `${ESC}[2m${s}${ESC}[22m`;
const HOLD_RECHECK_MS = 3000;
const POLL_MS = HOLD_RECHECK_MS + 400;
const QUEUE_MS = 10 * 60_000;
const WENT = 'relaunched: the quit went on';
const NO_WORK = '  ⏵⏵ auto mode on (shift+tab to cycle) · ← for agents';
const SPINNER = '✻ Thinking… (4s · esc to interrupt)';
const KEYS = new Set(['/exit', 'C-u', 'Enter']);
const sid = (n) => `00000000-0000-4000-8000-00000000000${n}`;

/** The labelled top rules, `w` columns wide: the effort at the end, History at the start, the cut row. */
function tops(w) {
  const effort = '◉ xhigh · /effort';
  const labels = 'ultracode  ↯ fast mode (cooling down) /fast  ● high · /effort  ultracode  ↯ fast mode (cooling down)';
  return {
    end: `${'─'.repeat(w - effort.length - 3)} ${dim(effort)} ─`,
    history: `${'─'.repeat(3)} ${dim('History 2/5')} ${'─'.repeat(w - 3 - 13)}`,
    cut: ` ${labels.slice(0, w - 1).replace(/\s+$/, '')}`,
  };
}

/**
 * quit-enter-rules-fix's stand-in Claude Code with the box's top rule `top`: `onRead(s, n)` before
 * every read, `person(now, s)` before every poll. `stayUp`: how many Enters on the /exit Claude Code
 * takes and stays up with its box back; `workAfter`: work runs from the first of them on (its count
 * is drawn under the box once /exit is in it, as Claude Code draws it).
 */
function world({ top, onRead = null, person = null, stayUp = 0, workAfter = false }) {
  const base = load('statusline-background-80.txt');
  let caret = -1;
  let hint = -1;
  base.forEach((l, i) => {
    const t = pane.stripAnsi(l);
    if (t.startsWith('❯')) caret = i;
    if (/^\s*⏵⏵/.test(t)) hint = i;
  });
  assert.ok(caret >= 2 && hint > caret, 'the box row and the hint row');
  const closing = pane.stripAnsi(base[caret + 1]).replace(/\s+$/, '');
  assert.strictEqual(pane.boxTopRule(pane.stripAnsi(base[caret - 1]).replace(/\s+$/, ''), closing), 'plain', 'the stand-in box has a plain top');
  assert.strictEqual(pane.boxTopRule(pane.stripAnsi(top), closing), 'labelled', `a labelled top as wide as the box: ${JSON.stringify(pane.stripAnsi(top))}`);
  base[caret - 1] = top;
  const asks = load('exit-background-work-80.txt');
  const clock = { skew: 0 };
  class StandInDate extends Date { static now() { return Date.now() + clock.skew; } }
  const s = { text: '', prompt: false, gone: false, keys: [], enters: [], clears: [], logs: [], failNext: false, failed: 0,
    workAgain: false, word: null, n: 0, poll: -1, spin: false, stayUp };
  const works = () => s.workAgain;
  const shows = () => works() && s.text.trim() === '/exit';
  const stateWord = () => s.word || 'idle';
  const screen = () => {
    if (s.gone) return ['$ '];
    if (s.prompt) return asks.slice();
    const out = base.slice();
    out[caret] = base[caret] + s.text;
    if (!shows()) out[hint] = NO_WORK;
    if (s.spin) out.splice(caret - 1, 0, SPINNER);
    return out;
  };
  const seen = () => ({ box: s.text, prompt: s.prompt, work: shows(), spin: s.spin, word: stateWord() });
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
      if (s.stayUp > 0) { s.stayUp -= 1; if (workAfter) s.workAgain = true; } else if (works()) s.prompt = true; else s.gone = true;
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
  const transcriptBoundaryAsync = async () => ({ idle: true, lastKind: 'assistant', unknown: false, bytes: 64 * 1024 });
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
      went: last.went, box: s.text, keys: s.keys, enters: s.enters, clears: s.clears,
      typedAt: per.filter((p) => p.keys.length).map((p) => `${p.at}s:${p.keys.join('+')}`),
      clearOwn: per.every((p) => !p.keys.includes('C-u') || (p.keys.includes('/exit') && p.keys.indexOf('/exit') < p.keys.indexOf('C-u'))),
    };
  };
  return { request };
}

const count = (keys, k) => keys.filter((x) => x === k).length;
const keeps = (o) => count(o.keys, '/exit') <= 2 && count(o.keys, 'C-u') <= 2 && o.keys.every((k) => KEYS.has(k)) && o.clearOwn
  && o.enters.every((e) => e.box.trim() === '/exit' && !e.prompt && !e.work && !e.spin && e.word !== 'running')
  && o.clears.every((c) => c.box.trim() === '/exit' && !c.prompt);

test('1. rows under a `!` box (a dialog\'s question as wide as the pane over its cursored option, markdown, diff and graph rows over a quoted `❯ /model` and a plain rule) are no top: the `!` box stays the box, in shell mode', () => {
  for (const w of [80, 44]) {
    const R = '─'.repeat(w);
    const box = [R, '! rm -rf build', R];
    const question = ` ${'Do you want to make this edit to /srv/app/src/components/nested/'.padEnd(w - 1, 'x').slice(0, w - 1)}`;
    const lookalikes = [
      [' Edit file', '', question, ' ❯ 1. Yes', '   2. No'],
      ...['## Heading', '| a | b |', '|---|---|', '--- a/src/lib/file.js', '+++ b/src/lib/file.js', '| * 1a2b3c4 lib: a change', '|/',
        '* 1a2b3c4 (HEAD -> main) lib: a change', ` ${'x'.repeat(w - 4)}`].map((row) => [row, '❯ /model', R]),
    ];
    for (const under of lookalikes) {
      const rows = [...box, ...under, '  ! for bash mode'];
      const said = `${w} columns: ${JSON.stringify(under)}`;
      assert.strictEqual(typing.composerShellMode(rows), true, `the \`!\` box is still in shell mode: ${said}`);
      assert.strictEqual(typing.composerText(rows, { dropGhost: true, drawnOnly: true }), 'rm -rf build', `the box read is the \`!\` box: ${said}`);
      assert.strictEqual(typing.composerText(rows, { dropGhost: true }), 'rm -rf build', `the draft read is the \`!\` box: ${said}`);
    }
  }
});

test('2. the first /exit on a labelled box: typed on a read of the empty box, entered only at a look of exactly the /exit with no working row above the box, never onto words after it', async (t) => {
  const out = {};
  for (const [shape, top] of Object.entries(tops(80))) {
    const go = await world({ top }).request();
    const spin = await world({
      top,
      // At the last look (5) of the first poll: a working row above the box, the state word idle.
      onRead: (s, n) => { if (s.poll === 0 && n === 5 && s.text === '/exit' && !s.did) { s.did = true; s.spin = true; } },
      person: (now, s) => { if (now >= POLL_MS) s.spin = false; },
    }).request();
    const glued = await world({ top, onRead: (s, n) => { if (n === 4 && s.text === '/exit' && !s.glued) { s.glued = true; s.text += ' x'; } } }).request();
    out[shape] = { go, spin, glued };
    const said = JSON.stringify({ shape, go, spin, glued });
    for (const o of [go, spin, glued]) assert.ok(keeps(o), `at most two /exit and two C-u, no other key, every Enter on exactly /exit with no working row: ${said}`);
    assert.ok(go.went && JSON.stringify(go.keys) === '["/exit","Enter"]', `the /exit and its Enter on the labelled box: ${said}`);
    assert.ok(spin.went && !spin.typedAt[0].includes('Enter'), `no Enter at the look with a working row above the labelled box; the Enter at a later look: ${said}`);
    assert.ok(!glued.went && JSON.stringify(glued.keys) === '["/exit"]' && glued.box === '/exit x', `the person's words after the /exit get no key: ${said}`);
  }
  t.diagnostic(JSON.stringify(Object.fromEntries(Object.entries(out).map(([k, v]) => [k, { go: v.go.typedAt, spin: v.spin.typedAt, glued: v.glued.typedAt }]))));
});

test('3. the second /exit on a labelled box: typed only on a read whose hint under the box counts no work, and its Enter held at a look that shows work under the box', async (t) => {
  const out = {};
  for (const [shape, top] of Object.entries(tops(80))) {
    const twice = await world({ top, stayUp: 1 }).request();
    const work = await world({ top, stayUp: 1, workAfter: true }).request();
    out[shape] = { twice: twice.typedAt, work: work.typedAt };
    const said = JSON.stringify({ shape, twice, work });
    for (const o of [twice, work]) assert.ok(keeps(o), `at most two /exit, every Enter on exactly /exit with no work under the box: ${said}`);
    assert.ok(twice.went && JSON.stringify(twice.keys) === '["/exit","Enter","/exit","Enter"]', `the second /exit and its Enter under a hint that counts no work: ${said}`);
    assert.ok(!work.went && JSON.stringify(work.keys) === '["/exit","Enter","/exit","C-u"]' && work.enters.length === 1 && work.box === '',
      `the second /exit's Enter is held while the hint under the box counts work, and only that /exit is cleared: ${said}`);
  }
  t.diagnostic(JSON.stringify(out));
});
