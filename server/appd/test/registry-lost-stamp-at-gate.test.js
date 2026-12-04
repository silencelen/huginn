'use strict';
// A restored or new row carries a server identity from the start.
//
// ⚠ THE HOLE. registryAdd stamps a launched session with tmuxServerSeen, the
// server last seen answering, and that was null after a daemon restart, at the
// boot restore, and while a new server was EMPTY (every row lost, so no
// listing line and no probe ever named it). A lost row brought back then came
// out of registryAdd with NO server: its marks and the dead server were
// deleted and nothing replaced them. A row with no server is judged by the old
// rule, so if its server died again before the next listing (the OOM loop a
// mass restore invites) the next server's "can't find session" PRUNED it.
//
// The rule: the gate every session creation passes, ensureTmuxServer, reads
// the identity of the server it has just verified or started (one
// `display-message -p '#{pid}\t#{start_time}'`) and notes it before it returns
// `{ ok: true }`.
//
// The real ensureTmuxServer, registryAdd, reconcileSessionRegistryPass and
// probeSessionEnded, lifted and sharing one tmuxServerSeen; `run` prints what
// tmux 3.6b prints. No tmux, no daemon, no /proc (a scratch folder stands in).

const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const sessreg = require('../lib/session-registry');
const projectsLib = require('../lib/projects');
const tmuxSockLib = require('../lib/tmux-socket');
const { absenceLedger } = require('../lib/absence');
const { lift } = require('./lift-appd');

const WINDOW_MS = 60_000;
const KEEP_OFF = 'set-option -g exit-empty off';
const IDENTITY = 'display-message -p #{pid}\t#{start_time}';
const PRELUDE = 'let tmuxServerSeen = null;\nlet tmuxServerKept = null;\nlet tmuxKeepFailSaid = null;\nlet tmuxNoSystemdSaid = false;';
const NO_PROC = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-noproc-'));
after(() => fs.rmSync(NO_PROC, { recursive: true, force: true }));

const ok = (stdout = '') => ({ err: null, stdout, stderr: '' });
const noServer = () => ({ err: new Error('exit 1'), stdout: '', stderr: 'no server running on /tmp/tmux-0/default\n' });

const X = { pid: 4100, start: 1_795_990_000 };
const lostA = () => ({
  a: { name: 'a', createdAt: 1_795_990_001, claudeSessionId: null, cwd: '/w', restoredAt: null,
    serverPid: X.pid, serverStart: X.start, updatedAt: 1_795_999_000,
    lostAt: 1_795_999_100, lostServer: { pid: X.pid, start: X.start } },
});

function world(initial) {
  const w = { server: null, sessions: new Map(), clock: 1_796_000_000_000, logs: [], identityFails: false };
  w.run = async (cmd, args) => {
    assert.strictEqual(cmd, 'tmux');
    const said = args.join(' ');
    if (args[0] === 'list-sessions' || args[0] === 'ls') {
      if (!w.server) return noServer();
      const out = [...w.sessions].map(([n, c]) => `${n}\t${c}\t${w.server.pid}\t${w.server.start}`).join('\n');
      return ok(out ? `${out}\n` : '');
    }
    if (said === IDENTITY) {
      if (w.identityFails) return { err: new Error('timed out'), stdout: '', stderr: '' };
      return w.server ? ok(`${w.server.pid}\t${w.server.start}\n`) : noServer();
    }
    if (said === KEEP_OFF) return w.server ? ok() : noServer();
    if (args[0] === 'display-message' && args.includes('has-session')) {
      if (!w.server) return noServer();
      const name = String(args[args.length - 1]).replace(/^=/, '');
      const stdout = `${w.server.pid}\t${w.server.start}\n`;
      if (!w.sessions.size) return { err: new Error('exit 1'), stdout, stderr: 'no current target\n' };
      if (w.sessions.has(name)) return ok(stdout);
      return { err: new Error('exit 1'), stdout, stderr: `can't find session: ${name}\n` };
    }
    throw new Error(`unexpected tmux call: ${said}`);
  };
  let reg = JSON.parse(JSON.stringify(initial || {}));
  w.reg = () => reg;
  w.box = lift(['ensureTmuxServer', 'tmuxServerReady', 'sawTmuxServer', 'noTmuxServer', 'tmuxServerRuns',
    'registryAdd', 'reconcileSessionRegistryPass', 'probeSessionEnded'], {
    // lost-restore's loss watch rides the same pass; these tests judge rows only.
    watchServerLoss: async () => {},
    currentBootId: () => null,   // a lost mark says its boot (lostBoot): no boot id here
    run: (...a) => w.run(...a),
    sessreg, tmuxSockLib, projectsLib, fs, path,
    CGROUP_PROC: NO_PROC,
    TMUX_SOCKET: '',
    TMUX_SYSTEMD_RUN: 'systemd-run',
    tmuxServer: {},
    learnTmuxServerUnit: async () => {},
    tmuxFailureVerdict: async () => ({ verdict: w.socketLost ? 'lost' : 'empty', unit: null }),
    tmuxServerUnit: () => 'huginn-tmux.service',
    startTmuxUnit: async () => { w.server = w.next; return { ok: true }; },
    process: { env: {} },
    systemdBooted: () => true,
    listProjects: () => [],
    runtimeLib: { assignGen: () => null },
    currentRuntime: () => null,
    loadRegistry: () => JSON.parse(JSON.stringify(reg)),
    saveRegistry: (s) => { reg = JSON.parse(JSON.stringify(s)); },
    readSessionState: () => null,
    rememberBorn: () => {},
    underRestart: () => false,
    registryAbsence: absenceLedger(WINDOW_MS),
    recentEnds: sessreg.endMemory(),   // the daemon's memory of proved ends: its own per daemon
    log: (l) => w.logs.push(l),
    Date: { now: () => w.clock },
  }, PRELUDE);
  w.pass = () => w.box.reconcileSessionRegistryPass();
  /** What every create and the restore do: the gate, then `tmux new-session`, then registryAdd. */
  w.launch = async (name, created, fields) => {
    const g = await w.box.ensureTmuxServer();
    assert.strictEqual(g.ok, true, 'the gate lets the launch through');
    w.sessions.set(name, created);
    w.box.registryAdd(name, fields);
  };
  return w;
}

test('a lost row restored while no server has been seen gets the server the restore went into', async () => {
  const w = world(lostA());
  // The daemon (just restarted) finds the new server Y alive and EMPTY: no
  // listing line and no probe names it (a lost row is never probed).
  const Y = { pid: 5200, start: 1_796_000_000 };
  w.server = { ...Y };
  await w.pass();
  assert.ok(sessreg.isLost(w.reg().a), 'still lost');

  // A restore brings `a` back into Y.
  await w.launch('a', 1_796_000_050, { restoredAt: 1_796_000_050 });
  assert.deepStrictEqual(sessreg.serverOf(w.reg().a), Y, 'the restored row carries the server it was restored into');
  assert.strictEqual(sessreg.isLost(w.reg().a), false, 'and is no longer lost');
});

test('…and so a second loss keeps it: Y dies before the next listing, Z answers — lost with Y, not pruned', async () => {
  const w = world(lostA());
  const Y = { pid: 5200, start: 1_796_000_000 };
  w.server = { ...Y };
  await w.pass();
  await w.launch('a', 1_796_000_050, { restoredAt: 1_796_000_050 });
  // Y is OOM-killed again within the minute; Z answers with a session of its own.
  w.server = { pid: 6300, start: 1_796_000_040 };
  w.sessions = new Map([['other', 1_796_000_041]]);
  w.clock += 1000;
  await w.pass();
  w.clock += WINDOW_MS + 1000;
  await w.pass();
  assert.ok(w.reg().a, 'the restore record of a session lost twice is kept');
  assert.ok(sessreg.isLost(w.reg().a), 'marked lost');
  assert.deepStrictEqual(w.reg().a.lostServer, Y, 'with the server it was restored into');
  assert.ok(!w.logs.some((l) => /dropped/.test(l)), w.logs.join('\n'));
});

test('a fresh launch on a fresh daemon, into a server it has just started: stamped with that server', async () => {
  const w = world({});
  w.next = { pid: 7300, start: 1_796_000_300 };
  await w.launch('n', 1_796_000_301, {});
  assert.deepStrictEqual(sessreg.serverOf(w.reg().n), w.next);
});

test('a socket brought back (the swept-socket path) names its server before the gate says ok', async () => {
  const w = world({});
  const S = { pid: 4400, start: 1_795_000_000 };
  // The first `ls` says no server (the socket is gone); the server recreates it.
  let first = true;
  const real = w.run;
  w.run = async (cmd, args) => {
    if (first && args[0] === 'ls') { first = false; return noServer(); }
    return real(cmd, args);
  };
  w.socketLost = true;
  w.server = { ...S };
  await w.launch('s', 1_795_000_001, {});
  assert.deepStrictEqual(sessreg.serverOf(w.reg().s), S);
});

test('an identity read that fails never refuses the launch, and leaves the last sighting as it was', async () => {
  const w = world({});
  const Y = { pid: 5200, start: 1_796_000_000 };
  w.server = { ...Y };
  w.sessions.set('seen', 1_796_000_001);
  await w.pass();                               // the listing names Y
  w.identityFails = true;
  await w.launch('b', 1_796_000_002, {});
  assert.deepStrictEqual(sessreg.serverOf(w.reg().b), Y, 'the server last seen, as before');

  const fresh = world({});
  fresh.server = { ...Y };
  fresh.identityFails = true;
  await fresh.launch('c', 1_796_000_003, {});
  assert.strictEqual(sessreg.serverOf(fresh.reg().c), null, 'nothing seen and nothing read: no server made up');
});
