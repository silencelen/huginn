'use strict';
// A hostile check of the off-loop tasks scan: lib/tasks scanTasksOffLoop, and in
// huginn-appd.js backgroundWorkBounded, startBackgroundScan and the restart hold
// that types /exit on the count. Lifted pieces and the real lib/tasks, fed by
// promises the test settles itself: no daemon, no tmux, no port, no timing.
//
// FINDING: what should hold and did not when the test was written (it fails there).
// GUARD: what holds, pinned.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { spawn } = require('node:child_process');
require('./no-owner-contact');
require('./tmux-cleanup');
const { lift } = require('./appd-lift');
const tasksLib = require('../lib/tasks');
const runtimeLib = require('../lib/runtime');

const turn = () => new Promise((r) => setImmediate(r));
const dirent = (name, link) => ({ name, isSymbolicLink: () => link });

test('FINDING: the restart hold answers a later ask from a count begun before it: a go is kept HOLD_RECHECK_MS from when the count came back, not from when it was read', async () => {
  let clock = 1_000_000;
  const counts = [];
  const { fns } = lift(['restartHold'], {
    Date: { now: () => clock },
    HOLD_RECHECK_MS: 3000, EXIT_DIALOG_HOLD_MS: 60_000,
    // Everything but the background count says go.
    checkGates: async () => ({ sessionState: { state: 'idle' }, lines: null, paneWhy: null, composerHolds: '', idle: true, noTurnYet: false }),
    typing: { paneBlocks: () => false, jobHold: () => false },
    attachedCount: async () => 0,
    runtimeLib, cycleBusy: null, loadLull: () => true,
    // The count: the scan comes back 4.5 s after it began, inside its 5 s bound, so it is not stale.
    backgroundCount: async (name, panePid, opts) => {
      counts.push({ at: clock, fresh: !!(opts && opts.fresh) });
      clock += 4500;
      return { shells: [], agents: 0, monitors: 0, counts: { shells: 0, agents: 0, monitors: 0 }, total: 0 };
    },
  });
  // A restart somebody asked for: queueRestart's hold, then the job's (cycleSession) with the same record.
  const rec = { lastHold: null, exitDialogAt: null };
  assert.equal(await fns.restartHold('tk', { panePid: 4242, rec }), null, 'no work read: go');
  assert.ok(rec.lastHold && rec.lastHold.at >= 1_000_000 && rec.lastHold.at <= 1_004_500,
    `the hold reads the test's clock (${rec.lastHold && rec.lastHold.at})`);
  // The job runs 2 s after the count came back (a turn that began meanwhile has just ended, and
  // may have left a shell in the background): 6.5 s after that count's directory read.
  clock += 2000;
  const word = await fns.restartHold('tk', { panePid: 4242, rec });
  assert.equal(counts.length, 2,
    `the ask that would type /exit (word ${JSON.stringify(word)}) at ${clock} reads a count of its own, not the one begun at ${counts[0].at}, ` +
    `${(clock - counts[0].at) / 1000} s before it (HOLD_RECHECK_MS 3 s; the go was stamped at ${rec.lastHold.at}, when the count came back)`);
  assert.equal(counts[1].fresh, true, 'and a fresh one');
});

test('GUARD: a fresh ask never takes a scan begun before it, nor a set-aside scan\'s late answer; a failed or stuck scan reads stale', async () => {
  const calls = [];
  const timers = [];
  const logs = [];
  const { fns } = lift(['backgroundWorkBounded', 'startBackgroundScan'], {
    backgroundWork: (name, panePid, known) => new Promise((ok, no) => calls.push({ name, panePid, known, ok, no })),
    log: (m) => logs.push(String(m)),
    stateFileLib: { RETRY_AFTER_MS: 5000 },
    // The bound's timer fires when the test says so.
    setTimeout: (fn) => { const t = { fn, cleared: false, unref: () => t }; timers.push(t); return t; },
    clearTimeout: (t) => { if (t) t.cleared = true; },
  }, { constants: ['BG_SCAN_STUCK_MS', 'bgScans'], extra: 'let bgScanSeq = 0;', exports: ['bgScans'] });
  const work = (id) => ({ shells: [{ id, command: 'make build', forSeconds: 3 }], agents: 0 });

  // 1. The list's scan is out; the restart hold asks; that scan reads no work.
  const list = fns.backgroundWorkBounded('tk', 4242, { sessionId: 's1' });
  let held = null;
  const hold = fns.backgroundWorkBounded('tk', 4242, undefined, { fresh: true }).then((r) => { held = r; return r; });
  await turn();
  assert.equal(calls.length, 1, 'the hold waits on the scan out, none beside it');
  calls[0].ok({ shells: [], agents: 0 });
  assert.equal((await list).shells.length, 0, 'the list takes it');
  await turn();
  assert.equal(held, null, 'the hold does not take a count begun before its ask');
  assert.equal(calls.length, 2, 'it begins one of its own');
  assert.equal(calls[1].known, undefined, 'which reads the session state itself, not the list\'s');
  calls[1].ok(work('b1'));
  const fromHold = await hold;
  assert.equal(fromHold.shells[0].id, 'b1');
  assert.equal(fromHold.stale, undefined);

  // 2. The hold's next scan passes its bound: stale, with the last count; a second ask begins nothing.
  const hold2 = fns.backgroundWorkBounded('tk', 4242, undefined, { fresh: true });
  await turn();
  assert.equal(calls.length, 3);
  timers[2].fn();
  const r2 = await hold2;
  assert.equal(r2.stale, true, 'past its bound: stale');
  assert.equal(r2.shells[0].id, 'b1', 'with the last count read');
  const r3 = await fns.backgroundWorkBounded('tk', 4242, undefined, { fresh: true });
  assert.equal(r3.stale, true, 'the set-aside scan answers nobody');
  assert.equal(calls.length, 3, 'and no scan of the session starts beside it');

  // 3. It comes back late reading no work: the next ask still waits for a scan begun after it.
  calls[2].ok({ shells: [], agents: 0 });
  await turn();
  let r4 = null;
  const hold4 = fns.backgroundWorkBounded('tk', 4242, undefined, { fresh: true }).then((r) => { r4 = r; return r; });
  await turn();
  assert.equal(calls.length, 4, 'a scan begun after the ask');
  assert.equal(r4, null, 'not answered by the late one');
  calls[3].ok(work('b2'));
  assert.equal((await hold4).shells[0].id, 'b2');

  // 4. A scan that fails is no count either.
  const hold5 = fns.backgroundWorkBounded('tk', 4242, undefined, { fresh: true });
  await turn();
  calls[4].no(new Error('EIO'));
  assert.equal((await hold5).stale, true, 'a failed scan reads stale');
  assert.equal(logs.filter((l) => l.includes('has not returned')).length, 1, 'the stuck scan was said once');
  assert.ok(timers.filter((t, i) => i !== 2).every((t) => t.cleared), 'every other bound was cleared when its scan returned');
});

test('GUARD: scanTasksOffLoop answers as scanTasks for one listing: more than four stats, an unreadable link, a directory, entries gone before their stat', async (t) => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'tasks-offloop-check-'));
  const kids = [];
  t.after(() => {
    for (const k of kids) { try { k.kill('SIGKILL'); } catch { /* gone */ } }
    fs.rmSync(dir, { recursive: true, force: true });
  });
  const tasks = path.join(dir, 'tasks');
  fs.mkdirSync(tasks);
  const fresh = path.join(dir, 'fresh.jsonl');
  const aged = path.join(dir, 'aged.jsonl');
  fs.writeFileSync(fresh, '{}\n');
  fs.writeFileSync(aged, '{}\n');
  const hourAgo = new Date(Date.now() - 3_600_000);
  fs.utimesSync(aged, hourAgo, hourAgo);
  for (let i = 0; i < 5; i++) fs.symlinkSync(fresh, path.join(tasks, `agent${i}.output`));
  fs.symlinkSync(aged, path.join(tasks, 'aged.output'));
  fs.symlinkSync(path.join(dir, 'nowhere.jsonl'), path.join(tasks, 'dangling.output'));
  fs.symlinkSync(path.join(tasks, 'loop.output'), path.join(tasks, 'loop.output'));   // ELOOP: no stat reads it
  fs.symlinkSync(fresh, path.join(tasks, 'vanish.output'));                           // gone after the listing
  fs.mkdirSync(path.join(tasks, 'adir.output'));
  fs.writeFileSync(path.join(tasks, 'done.output'), 'x');                             // nobody holds it: finished
  fs.writeFileSync(path.join(tasks, 'notes.txt'), 'x');
  const procs = new Map();
  for (const id of ['held1', 'held2']) {
    const fd = fs.openSync(path.join(tasks, `${id}.output`), 'w');
    const kid = spawn('sleep', ['60'], { stdio: ['ignore', fd, 'ignore'] });
    fs.closeSync(fd);
    kids.push(kid);
    procs.set(kid.pid, { ppid: process.pid, etimes: 9, args: 'sleep 60' });
  }
  const entries = fs.readdirSync(tasks, { withFileTypes: true });
  fs.unlinkSync(path.join(tasks, 'vanish.output'));
  // held2 goes after the plan saw it held and before its stat.
  const gone = path.join(tasks, 'held2.output');
  const enoent = () => Object.assign(new Error(`ENOENT: ${gone}`), { code: 'ENOENT' });
  const syncFs = {
    readdirSync: (p, o) => (p === tasks ? entries : fs.readdirSync(p, o)),
    readlinkSync: fs.readlinkSync,
    statSync: (p) => { if (p === gone) throw enoent(); return fs.statSync(p); },
  };
  const offFs = {
    readdirSync: fs.readdirSync, readlinkSync: fs.readlinkSync,
    promises: {
      readdir: async (p) => { assert.equal(p, tasks); return entries; },
      stat: async (p) => { if (p === gone) throw enoent(); return fs.promises.stat(p); },
    },
  };
  const now = Math.floor(Date.now() / 1000);
  const sync = tasksLib.scanTasks(tasks, procs, process.pid, now, syncFs);
  const handed = await tasksLib.scanTasksOffLoop(tasks, procs, process.pid, now, { entries, fsImpl: offFs });
  const read = await tasksLib.scanTasksOffLoop(tasks, procs, process.pid, now, { fsImpl: offFs });
  assert.deepStrictEqual(handed, sync, 'the listing handed in');
  assert.deepStrictEqual(read, sync, 'the listing read by the scan');
  assert.equal(sync.agents, 5, 'five fresh links; the aged, dangling, looping and vanished ones are over');
  assert.deepStrictEqual(sync.shells.map((s) => s.id).sort(), ['held1', 'held2'], 'the two held shells, nothing finished');
  assert.equal(sync.shells.find((s) => s.id === 'held2').forSeconds, 0, 'a shell whose stat failed has no age');
  assert.equal(sync.shells.find((s) => s.id === 'held1').command, 'sleep 60');
});

test('FINDING: four stats that hang in ONE session\'s tasks directory hold every other session\'s scan', async () => {
  const hung = [];
  let released = false;
  const stats = (now) => ({ mtimeMs: now, birthtimeMs: now, ctimeMs: now });
  const hangFs = {
    promises: {
      stat: () => (released ? Promise.resolve(stats(Date.now()))
        : new Promise((ok) => hung.push(() => ok(stats(Date.now()))))),
    },
  };
  let otherStats = 0;
  const otherFs = { promises: { stat: async () => { otherStats += 1; return stats(Date.now()); } } };
  const now = Math.floor(Date.now() / 1000);
  // One session: four agent links whose stats the disk holds.
  const one = tasksLib.scanTasksOffLoop('/scratch/one/tasks', new Map(), 4242, now, {
    entries: [0, 1, 2, 3].map((i) => dirent(`hang${i}.output`, true)), fsImpl: hangFs,
  });
  // Another session, its one link on a disk that answers at once.
  let answer = null;
  const other = tasksLib.scanTasksOffLoop('/scratch/other/tasks', new Map(), 4343, now, {
    entries: [dirent('live.output', true)], fsImpl: otherFs,
  }).then((r) => { answer = r; return r; });
  let started;
  let answered;
  try {
    for (let i = 0; i < 20; i++) await turn();
    started = otherStats;
    answered = answer;
  } finally {
    released = true;   // the held stats return, and any later one at once: the module's queue is free again
    for (const go of hung) go();
  }
  await Promise.all([one, other]);
  assert.ok(hung.length >= 1, 'the first session\'s stats hung');
  assert.equal(started, 1, `the other session's stat started while the first one's four hung (${started} started)`);
  assert.ok(answered && answered.agents === 1, `the other session's scan answered meanwhile (${JSON.stringify(answered)})`);
});
