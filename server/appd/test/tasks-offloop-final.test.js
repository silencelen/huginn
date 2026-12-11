'use strict';
// The off-loop tasks scan's fix round, checked once more: what a restart's go read on a
// count that missed a shell leads to, a count nobody could read at the job itself, and the
// scans' places after failures. Lifted pieces of huginn-appd.js over the real lib/pane,
// lib/typing, lib/runtime and lib/tasks, fed by the test: no daemon, no tmux, no port, no disk.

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
const tasksLib = require('../lib/tasks');

const DIR = path.join(__dirname, 'fixtures', 'prompts');
const load = (name) => fs.readFileSync(path.join(DIR, name), 'utf8').split('\n');
const turn = () => new Promise((r) => setImmediate(r));
const gateSaysIdle = async () => ({ sessionState: { state: 'idle' }, lines: null, paneWhy: null, composerHolds: '', idle: true, noTurnYet: false });
const countOf = (c) => async () => ({
  shells: [], agents: c.total, monitors: 0, counts: { shells: 0, agents: c.total, monitors: 0 }, total: c.total,
  ...(c.stale ? { stale: true } : {}),
});

test('a go read on a count that missed a shell begun during its scan: no key at all on that pane, the restart held as background and no prompt; the next hold is background, from the pane\'s hint and not a prompt, forced or not', async () => {
  const idle = load('statusline-background-80.txt');   // the box, empty, "1 shell, 1 monitor" under it
  const asks = load('exit-background-work-80.txt');    // Claude Code's prompt: Enter takes "Exit and stop tasks"
  let caret = -1;
  idle.forEach((l, i) => { if (pane.stripAnsi(l).startsWith('❯')) caret = i; });
  assert.ok(caret >= 0, 'the box row');
  const typed = idle.slice();
  typed[caret] = idle[caret] + '/exit';
  // The pane as Claude Code keeps it: /exit typed, Enter on it brings the prompt (work runs),
  // Esc on the prompt is Stay, Enter or a digit on the prompt stops the work.
  let screen = idle;
  const keys = [];
  const stopped = [];
  const run = async (cmd, args) => {
    const k = args.slice(3);
    const key = k[k.length - 1];
    keys.push(key);
    if (screen === idle && k[0] === '-l' && key === '/exit') screen = typed;
    else if (screen === typed && key === 'Enter') screen = asks;
    else if (screen === asks && key === 'Escape') screen = idle;
    else if (screen === asks) stopped.push(key);
    return { err: null, stdout: '', stderr: '' };
  };
  const signals = [];
  const { fns: quit } = lift(['quitClaude', 'submitExit', 'awaitQuit', 'backOutOfExitDialog', 'enterAfterLook'], {
    capturePaneLines: async (name, { escapes = false } = {}) => (escapes ? screen.slice() : screen.map((l) => pane.stripAnsi(l))),
    typing, exitDialog: pane.exitDialog, parseBackgroundHint: pane.parseBackgroundHint, run,
    sleep: (ms) => new Promise((r) => setTimeout(r, Math.min(ms, 10))),
    pidLive: () => true,   // Claude stays
    signalClaude: async (c) => { signals.push(c.pid); return { ok: true }; },
    log: () => {},
    QUIT_WAIT_MS: 3000, QUIT_LOOK_MS: 50, SUBMIT_BEAT_MS: 0,
  });
  // The go: a fresh count of none (its directory read came before the shell) and the pane read at the ask.
  const { fns: hold } = lift(['restartHold'], {
    HOLD_RECHECK_MS: 3000, EXIT_DIALOG_HOLD_MS: 60_000, checkGates: gateSaysIdle,
    typing: { paneBlocks: () => false, jobHold: () => false }, attachedCount: async () => 0,
    runtimeLib, cycleBusy: null, loadLull: () => true, backgroundCount: countOf({ total: 0 }),
  });
  const rec = { lastHold: null };
  assert.equal(await hold.restartHold('tk', { panePid: 4242, rec }), null, 'the go, on a count that missed the shell');
  const r = await quit.quitClaude('tk', { pid: 4243, start: 1 }, rec);
  assert.deepStrictEqual(keys, [], `keys sent: ${JSON.stringify(keys)}`);
  assert.deepStrictEqual(stopped, [], 'no key reached a prompt');
  assert.deepStrictEqual(signals, [], 'no signal');
  assert.strictEqual(screen, idle, 'no prompt: the box as it was, the work runs on');
  assert.equal(r.ok, false);
  assert.equal(r.held, 'background');
  assert.strictEqual(rec.exitDialogAt, undefined, 'no prompt, so none is remembered');
  // The quit's word, set HOLD_RECHECK_MS ago, is no longer kept, so the hold is read again: the tasks
  // directory still finds none, and the pane's hint under the box (the gate's read of the pane, counted
  // by backgroundCount) counts the shell and the monitor: background, force or not, and no prompt.
  const { fns: seen } = lift(['restartHold', 'backgroundCount'], {
    HOLD_RECHECK_MS: 3000, EXIT_DIALOG_HOLD_MS: 60_000,
    checkGates: async () => ({ ...(await gateSaysIdle()), lines: screen.slice() }),
    typing: { paneBlocks: () => false, jobHold: () => false }, attachedCount: async () => 0,
    runtimeLib, cycleBusy: null, loadLull: () => true,
    backgroundWorkBounded: async () => ({ shells: [], agents: 0 }), parseBackgroundHint: pane.parseBackgroundHint,
  });
  rec.lastHold = { at: Date.now() - 3000, word: r.held };
  assert.equal(await seen.restartHold('tk', { force: true, panePid: 4242, rec }), 'background');
  assert.equal(await seen.restartHold('tk', { panePid: 4242, rec: { ...rec, lastHold: null } }), 'background');
  // The one automatic answerer of a numbered dialog (the consent backstop) does not take this prompt.
  const ex = pane.exitDialog(asks);
  assert.equal(pane.consentRecommended(asks.map((l) => pane.stripAnsi(l)), ex.prompt.options), null);
});

test('a count nobody could read, at the job: a restart somebody asked for waits on background-unread, forced or not, the sweep yields, and /exit is never reached', async () => {
  const count = { total: 0, stale: true };
  const quits = [];
  const { fns } = lift(['cycleSession', 'restartHold'], {
    HOLD_RECHECK_MS: 3000, EXIT_DIALOG_HOLD_MS: 60_000, checkGates: gateSaysIdle,
    typing: { paneBlocks: () => false, jobHold: () => false }, attachedCount: async () => 1,
    runtimeLib, cycleBusy: null, loadLull: () => true,
    backgroundCount: async () => countOf(count)(),
    sessionExists: async (name, seen) => { seen.panePid = 4242; return true; },
    log: () => {},
    readSessionState: () => { throw new Error('past the hold'); },
    quitClaude: async () => { quits.push(1); return { ok: true }; },
  });
  // The sandbox's objects are of its own realm: compared as JSON.
  const waits = JSON.stringify({ ok: true, held: { blockedBy: 'background-unread', job: true } });
  for (const force of [false, true]) {
    const rec = { force, by: 'route', lastHold: null };
    assert.equal(JSON.stringify(await fns.cycleSession('tk', rec)), waits, `force ${force}`);
    assert.equal(JSON.stringify(await fns.cycleSession('tk', rec)), waits, `kept, force ${force}`);
  }
  const sweep = await fns.cycleSession('tk', { by: 'sweep', lastHold: null });
  assert.equal(sweep.ok, false);
  assert.equal(sweep.yield, 'background-unread');
  assert.equal(quits.length, 0, '/exit never reached');
  // The same job on a count read: force passes the attached terminal and the job goes on (the check bites).
  count.stale = false;
  await assert.rejects(fns.cycleSession('tk', { force: true, by: 'route', lastHold: null }), /past the hold/);
});

test('the scans\' places after failures: a read that throws, a listing refused, a prepare that throws and stats that throw all give their places back; one scan holds two, two hold all four', async () => {
  const listing = Array.from({ length: 8 }, (_, i) => ({ name: `a${i}.output`, isSymbolicLink: () => true }));
  let out = 0;
  let most = 0;
  const hung = [];
  const held = () => new Promise((ok) => {
    out++; most = Math.max(most, out);
    hung.push(() => { out--; ok({ mtimeMs: Date.now(), birthtimeMs: Date.now(), ctimeMs: Date.now() }); });
  });
  const disk = (readdir, stat) => ({ readdirSync: () => [], readlinkSync: () => '', promises: { readdir, stat } });
  const scan = (fsImpl, o = {}) => tasksLib.scanTasksOffLoop('/scratch/tasks', new Map(), 4242, Math.floor(Date.now() / 1000), { ...o, fsImpl });
  const none = { shells: [], agents: 0 };
  assert.deepStrictEqual(await scan(disk(() => { throw new Error('EIO'); }, held)), none);
  assert.deepStrictEqual(await scan(disk(() => Promise.reject(new Error('EIO')), held)), none);
  await assert.rejects(scan(disk(async () => listing, held), { prepare: async () => { throw new Error('ps failed'); } }), /ps failed/);
  let n = 0;
  const flaky = () => { n++; if (n % 2) throw new Error('ENOENT'); return Promise.reject(new Error('ENOENT')); };
  assert.deepStrictEqual(await scan(disk(async () => listing, flaky)), none);
  assert.equal(n, listing.length, 'every stat tried');
  const a = scan(disk(async () => listing, held));
  for (let i = 0; i < 10; i++) await turn();
  assert.equal(out, tasksLib.SCAN_STATS_PER_SCAN, 'one scan on a disk that holds: two places');
  const b = scan(disk(async () => listing, held));
  for (let i = 0; i < 10; i++) await turn();
  assert.equal(out, tasksLib.SCAN_STATS_AT_ONCE, 'two scans: all four, so no failure above kept one');
  let readC = false;
  const c = scan(disk(async () => { readC = true; return listing; }, held));
  for (let i = 0; i < 10; i++) await turn();
  assert.equal(readC, false, 'a third scan waits for a place, its directory read too');
  let done = false;
  const all = Promise.all([a, b, c]).then((r) => { done = true; return r; });
  for (let i = 0; i < 5000 && !done; i++) { const go = hung.shift(); if (go) go(); await turn(); }
  assert.ok(done, 'every scan ends once the disk answers');
  assert.ok((await all).every((r) => r.agents === listing.length), 'and counts');
  assert.equal(out, 0);
  assert.equal(most, tasksLib.SCAN_STATS_AT_ONCE);
});
