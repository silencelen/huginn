'use strict';
// A held restart's keys over the queue's re-reads (fcc3f4074: no Enter on the first /exit
// either when the look before it shows work under the box; the /exit it typed is cleared and
// the restart holds as background). Lifted cycleSession, restartHold, backgroundCount,
// quitClaude, submitExit, awaitQuit, backOutOfExitDialog and enterAfterLook over the real
// lib/typing, lib/pane and lib/runtime, fed a stand-in pane made from fixtures/prompts: no
// daemon, no tmux, no port, no disk. The queue's polls run one after another, the kept hold
// aged past HOLD_RECHECK_MS between them, as the 400 ms poll finds it about 3.4 s later.
//
//   1  FINDING: a pane whose hint under the box shows work only while /exit is in the box,
//      and that changes in nothing else: every re-read types /exit and its C-u again.
//   2  GUARD: on that pane no Enter and no prompt, the only key after a look that shows work
//      is a C-u on a box holding exactly the /exit its attempt typed; and an /exit a person
//      typed by hand gets no key at all, poll after poll.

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
const NO_WORK = '  ⏵⏵ auto mode on (shift+tab to cycle) · ← for agents';
const HOLD_RECHECK_MS = 3000;
const POLLS = 10;   // about 34 s of a held restart; the queue keeps one for up to 10 minutes

/**
 * A stand-in Claude Code with background work running. `shows(s, escapes)` says whether the
 * hint under the box shows that work on a look (else it counts nothing); `text` starts in the
 * box. An Enter on /exit draws the exit prompt (the work runs), where any key but Esc stops it.
 */
function world({ shows = (s) => s.text.trim() === '/exit', text = '' } = {}) {
  const base = load('statusline-background-80.txt');
  let caret = -1;
  let hint = -1;
  base.forEach((l, i) => {
    const t = pane.stripAnsi(l);
    if (t.startsWith('❯')) caret = i;
    if (/^\s*⏵⏵/.test(t)) hint = i;
  });
  assert.ok(caret >= 0 && hint > caret, 'the box row and the hint row');
  const asks = load('exit-background-work-80.txt');
  const s = { text, prompt: false, asked: 0, keys: [], onWork: [], atClear: [], last: null, seen: null };
  const screen = (escapes) => {
    if (s.prompt) return asks.slice();
    const out = base.slice();
    out[caret] = base[caret] + s.text;
    if (!shows(s, escapes)) out[hint] = NO_WORK;
    return out;
  };
  const run = async (cmd, args) => {
    if (args[0] !== 'send-keys') return { err: null, stdout: '/tmp\n', stderr: '' };
    const k = args.slice(3);
    const key = k[k.length - 1];
    s.keys.push(key);
    const h = s.last ? pane.parseBackgroundHint(s.last) : null;
    if (h && h.total > 0) s.onWork.push(key);
    if (s.prompt) {
      if (key === 'Escape') s.prompt = false;
    } else if (k[0] === '-l' && key === '/exit') {
      s.text += '/exit';
    } else if (key === 'Enter' && s.text.trim() === '/exit') {
      s.text = '';
      s.prompt = true;
      s.asked += 1;
    } else if (key === 'C-u') {
      s.atClear.push(s.seen);
      s.text = '';
    }
    return { err: null, stdout: '', stderr: '' };
  };
  const capturePaneLines = async (name, { escapes = false } = {}) => {
    const now = screen(escapes);
    s.last = now;
    s.seen = { text: s.text, prompt: s.prompt };
    return escapes ? now : now.map((l) => pane.stripAnsi(l));
  };
  const checkGates = async (name) => {
    const lines = await capturePaneLines(name, { escapes: true });
    return {
      sessionState: { state: 'idle' }, idle: true, noTurnYet: false, lines,
      paneWhy: typing.paneReadyForInput(lines).why, composerHolds: typing.composerText(lines, { dropGhost: true }),
    };
  };
  const { fns } = lift(['cycleSession', 'restartHold', 'backgroundCount', 'quitClaude', 'submitExit', 'awaitQuit',
    'backOutOfExitDialog', 'enterAfterLook'], {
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
    relaunchInPane: async () => { throw new Error('relaunched: the quit went on'); },
    RESTART_RETRY_MS: 10,
    capturePaneLines, run, exitDialog: pane.exitDialog,
    sleep: (ms) => new Promise((r) => setTimeout(r, Math.min(ms, 10))),
    pidLive: () => true,   // Claude stays
    signalClaude: async () => { s.keys.push('SIGTERM'); return { ok: true }; },
    log: () => {},
    QUIT_WAIT_MS: 400, QUIT_LOOK_MS: 50, SUBMIT_BEAT_MS: 0,
  });
  const rec = { phase: 'queued', since: Date.now(), force: false, by: 'route', early: false, blockedBy: null, oldGen: null, lastHold: null, exitDialogAt: null, onDone: null };
  // The queue's polls: each one HOLD_RECHECK_MS + 400 ms after the last, so the kept word is read again.
  const hold = async (polls = POLLS) => {
    const per = [];
    for (let i = 0; i < polls; i++) {
      const before = s.keys.length;
      const r = await fns.cycleSession('tk', rec);
      per.push({ ok: r.ok, held: r.held ? r.held.blockedBy : null, keys: s.keys.slice(before) });
      if (rec.lastHold) rec.lastHold.at -= HOLD_RECHECK_MS + 400;
    }
    return per;
  };
  return { s, rec, hold };
}

test('FINDING 1 (repeats): a pane whose hint under the box shows work only while /exit is in the box, unchanged but for the daemon\'s own keys: a held restart types /exit and its C-u at most once, not again on every re-read', async () => {
  const { s, hold } = world();
  const per = await hold();
  const said = JSON.stringify(per);
  assert.ok(per.every((p) => p.ok && p.held === 'background'), `every poll holds as background: ${said}`);
  assert.deepStrictEqual(s.keys, ['/exit', 'C-u'], `${POLLS} polls (about ${Math.round(POLLS * 3.4)} s of a held restart that the queue keeps up to 10 minutes) typed ${s.keys.length} keys on a pane that changed only by them: ${said}`);
});

test('GUARD 2 (attack 2): on that pane no Enter and no prompt, the only key after a look that shows work is a C-u on exactly the /exit its attempt typed, nothing left in the box; an /exit typed by hand gets no key at all', async () => {
  const a = world();
  const per = await a.hold();
  const said = JSON.stringify(per);
  assert.ok(!a.s.keys.includes('Enter'), `no Enter: ${said}`);
  assert.equal(a.s.asked, 0, 'no prompt drawn');
  assert.ok(a.s.onWork.every((k) => k === 'C-u'), `keys right after a look that showed work: ${JSON.stringify(a.s.onWork)}`);
  assert.ok(a.s.atClear.every((c) => c && c.text === '/exit' && !c.prompt), `each clear on a box holding exactly /exit, no prompt: ${JSON.stringify(a.s.atClear)}`);
  a.s.keys.forEach((k, i) => assert.equal(k, i % 2 ? 'C-u' : '/exit', `each C-u takes the /exit its own attempt typed: ${JSON.stringify(a.s.keys)}`));
  assert.equal(a.s.text, '', 'no /exit left in the box');
  assert.strictEqual(a.rec.exitDialogAt, null, 'no prompt, so none is remembered');
  // A person's own /exit in the box, the work shown only on the look right before an Enter (the plain capture):
  // the quit does not type it and does not clear it, on any poll.
  const b = world({ text: '/exit', shows: (s, escapes) => !escapes });
  const perB = await b.hold();
  assert.deepStrictEqual(b.s.keys, [], `keys on a hand-typed /exit: ${JSON.stringify(perB)}`);
  assert.equal(b.s.text, '/exit', 'the person\'s /exit stays');
  assert.equal(b.s.asked, 0, 'no prompt drawn');
  assert.ok(perB.every((p) => p.ok && p.held === 'background'), `every poll holds as background: ${JSON.stringify(perB)}`);
});

// 3  GUARD (L4f, restated L4g): the hold a look leaves lets go once the work has ended and 30 s have passed.
test('GUARD 3 (L4f, L4g): work that is real and then ends: while it runs the restart types nothing more, before and after the look\'s 30 s, and once it has ended and the 30 s have passed the restart goes on with one /exit and its Enter', async () => {
  let ended = false;
  // The work starts as the quit types its /exit and runs on with the box cleared, until it ends.
  const w = world({ shows: (s) => !ended && s.keys.includes('/exit') });
  const running = await w.hold(4);
  // The look's 30 s (10 x HOLD_RECHECK_MS) pass while the work runs: the hint read with the box empty shows it.
  w.rec.lookHold.at -= 10 * HOLD_RECHECK_MS;
  running.push(...await w.hold(2));
  assert.ok(running.every((p) => p.ok && p.held === 'background'), `held as background while the work runs: ${JSON.stringify(running)}`);
  assert.deepStrictEqual(w.s.keys, ['/exit', 'C-u'], `keys while the work runs: ${JSON.stringify(running)}`);
  ended = true;
  const [after] = await w.hold(1);
  // The stand-in Claude never leaves and answers any Enter on /exit with its prompt (backed out
  // of with Esc), so the proof is the keys: one /exit, then its Enter.
  assert.deepStrictEqual(after.keys.slice(0, 2), ['/exit', 'Enter'], `keys once the work ended: ${JSON.stringify(after)}`);
  assert.equal(after.keys.filter((k) => k === '/exit').length, 1, `one /exit: ${JSON.stringify(after)}`);
  assert.equal(w.s.asked, 1, 'the Enter went in once');
});
