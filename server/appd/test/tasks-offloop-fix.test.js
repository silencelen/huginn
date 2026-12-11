'use strict';
// The off-loop tasks scan, after its hostile check (tasks-offloop-check.test.js):
// the directory read inside the scans' bound on the pool, a failed scan said once,
// and a restart somebody asked for, held on a count nobody could read, saying so.
// Lifted pieces and the real lib/tasks, fed by promises the test settles itself:
// no daemon, no tmux, no port, no disk, no timing.

const { test } = require('node:test');
const assert = require('node:assert');
require('./no-owner-contact');
require('./tmux-cleanup');
const { lift } = require('./appd-lift');
const tasksLib = require('../lib/tasks');
const runtimeLib = require('../lib/runtime');

const turn = () => new Promise((r) => setImmediate(r));
const dirent = (name, link) => ({ name, isSymbolicLink: () => link });

test('the tasks directory read is inside the scans\' bound: twenty sessions on a disk that holds every read keep four reads out, not twenty', async () => {
  const hung = [];
  let released = false;
  let reads = 0;
  const listing = () => [dirent('a1.output', true)];
  const now = () => ({ mtimeMs: Date.now(), birthtimeMs: Date.now(), ctimeMs: Date.now() });
  const disk = {
    readdirSync: () => [], readlinkSync: () => '',
    promises: {
      readdir: () => {
        reads += 1;
        return released ? Promise.resolve(listing()) : new Promise((ok) => hung.push(() => ok(listing())));
      },
      stat: async () => now(),
    },
  };
  // The daemon's backgroundWork over the real lib/tasks, every read on that disk (its own read too, where it has one).
  const { fns } = lift(['backgroundWork'], {
    fs: disk,
    process: { getuid: () => 0 },
    readSessionState: (name) => ({ transcript: `/scratch/${name}/t.jsonl`, sessionId: name }),
    taskDirFor: (transcript) => transcript.replace(/t\.jsonl$/, 'tasks'),
    scanTasks: Object.assign((...a) => tasksLib.scanTasks(...a), {
      offLoop: (d, procs, pid, at, o) => tasksLib.scanTasksOffLoop(d, procs, pid, at, { ...o, fsImpl: disk }),
    }),
    psSnapshot: async () => new Map(),
    knownBackgroundIdsAsync: async () => new Set(),
  });
  const scans = [];
  let out;
  try {
    for (let i = 0; i < 20; i++) scans.push(fns.backgroundWork(`s${i}`, 4000 + i));
    for (let i = 0; i < 20; i++) await turn();
    out = reads;
  } finally {
    released = true;   // the held reads return, and any later one at once: the module's queue is free again
    for (const go of hung) go();
  }
  const all = await Promise.all(scans);
  assert.equal(out, tasksLib.SCAN_STATS_AT_ONCE, `reads out while the disk held them: ${out} (the pool has sixteen threads)`);
  assert.equal(reads, 20, 'each session read once, the rest as places freed');
  assert.ok(all.every((r) => r.agents === 1 && r.shells.length === 0), `every session counted: ${JSON.stringify(all)}`);
});

test('a scan that fails is said once until a scan of the session reads again, and its asker reads stale', async () => {
  const calls = [];
  const logs = [];
  const { fns } = lift(['backgroundWorkBounded', 'startBackgroundScan'], {
    backgroundWork: () => new Promise((ok, no) => calls.push({ ok, no })),
    log: (m) => logs.push(String(m)),
    stateFileLib: { RETRY_AFTER_MS: 5000 },
    // The bound never fires here: every scan returns or fails first.
    setTimeout: () => ({ unref() { return this; } }),
    clearTimeout: () => {},
  }, { constants: ['BG_SCAN_STUCK_MS', 'bgScans'], extra: 'let bgScanSeq = 0;', exports: ['bgScans'] });
  const said = () => logs.filter((l) => /tk: the tasks directory scan failed/.test(l));
  const ask = async (settle) => {
    const r = fns.backgroundWorkBounded('tk', 4242);
    await turn();
    settle(calls[calls.length - 1]);
    return r;
  };
  for (let i = 0; i < 3; i++) {
    const r = await ask((c) => c.no(new Error('EIO: i/o error, scandir')));
    assert.equal(r.stale, true, 'a failed scan is no count');
  }
  assert.equal(calls.length, 3, 'each ask after a failure begins a scan of its own');
  assert.equal(said().length, 1, `three failures in a row, said once: ${logs.join(' | ')}`);
  assert.match(said()[0], /EIO/, 'with its error');
  const read = await ask((c) => c.ok({ shells: [], agents: 0 }));
  assert.equal(read.stale, undefined, 'a scan that reads answers');
  assert.equal(fns.bgScans.has('tk'), false, 'read, no work, no failure to remember: nothing kept');
  assert.equal((await ask((c) => c.no(new Error('EIO')))).stale, true);
  assert.equal(said().length, 2, 'a failure after a read is said again');
});

test('a restart somebody asked for, held on a count nobody could read, says background-unread, and force does not pass it', async () => {
  let count = { total: 0, stale: true };
  const logs = [];
  const jobs = [];
  const { fns } = lift(['queueRestart', 'restartHold'], {
    HOLD_RECHECK_MS: 3000, EXIT_DIALOG_HOLD_MS: 60_000,
    // Everything but the background count says go; a terminal is attached, which force passes.
    checkGates: async () => ({ sessionState: { state: 'idle' }, lines: null, paneWhy: null, composerHolds: '', idle: true, noTurnYet: false }),
    typing: { paneBlocks: () => false, jobHold: () => false },
    attachedCount: async () => 1,
    runtimeLib, cycleBusy: null, loadLull: () => true,
    backgroundCount: async () => ({
      shells: [], agents: count.total, monitors: 0, counts: { shells: 0, agents: count.total, monitors: 0 }, total: count.total,
      ...(count.stale ? { stale: true } : {}),
    }),
    restarts: new Map(), restartGaveUp: new Map(), restartBackoff: new Map(), SWEEP_QUEUE_WAIT_MS: 60_000,
    log: (m) => logs.push(String(m)),
    enqueueJob: (name, job, opts) => { jobs.push({ name, opts }); return Promise.resolve(); },
  });
  const r = await fns.queueRestart('tk', { force: true, by: 'route', panePid: 4242 });
  assert.equal(r.blockedBy, 'background-unread', 'the forced restart waits, and says why');
  assert.equal(jobs.length, 1, 'queued, to wait');
  assert.ok(logs.some((l) => l.includes('restart: tk: queued (route, forced; waiting: background-unread)')), logs.join(' | '));
  // The same session, word by word: unread without force; work counted, or reported by Claude
  // Code's own exit prompt, is `background`; a fresh count of no work lets force pass.
  assert.equal(await fns.restartHold('tk', { panePid: 4242 }), 'background-unread');
  assert.equal(await fns.restartHold('tk', { panePid: 4242, rec: { lastHold: null, exitDialogAt: Date.now() } }), 'background');
  count = { total: 1, stale: false };
  assert.equal(await fns.restartHold('tk', { force: true, panePid: 4242 }), 'background');
  count = { total: 0, stale: false };
  assert.equal(await fns.restartHold('tk', { force: true, panePid: 4242 }), null);
  assert.equal(await fns.restartHold('tk', { panePid: 4242 }), 'attached');
});
