'use strict';
// A server that exits when empty must not turn a real end into "lost".
//
// ⚠ THE HOLE. tmux's default is `exit-empty on`: a server started by `cc`, by
// a user's terminal, or by a plain `new-session` goes with its last session.
// When the host's last session ended in one, the server went with it, and the
// next server that came up (a new one, for the next session) was not the one
// the session had lived in: its "can't find session" read as "lost with its
// server", and the row of a session its user had ENDED was kept for a restore
// (lostRows listed it, which restore-after-loss builds on) instead of pruned.
//
// The rule: every server the daemon works with on the DEFAULT socket runs with
// `exit-empty off`. The plain start (no systemd) sets it in the same command
// as the unit start always did, and a server the daemon did not start is told
// `set-option -g exit-empty off` once, the first time its identity is seen.
// The host's last session ending is then confirmed by that same server ("no
// current target"). A private test socket (TMUX_SOCKET) is left as it is.
//
// The real reconcileSessionRegistryPass, probeSessionEnded, sawTmuxServer,
// ensureTmuxServer and registryAdd, lifted; `run` is a stand-in printing what
// tmux 3.6b prints for these calls (checked on a private socket), and it keeps
// a server up after its last session only once that server has been told
// `exit-empty off`. No tmux, no daemon, no /proc (a scratch folder stands in).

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
// An empty stand-in for /proc: no recorded server is found running.
const NO_PROC = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-noproc-'));
after(() => fs.rmSync(NO_PROC, { recursive: true, force: true }));

const ok = (stdout = '') => ({ err: null, stdout, stderr: '' });
const noServer = () => ({ err: new Error('exit 1'), stdout: '', stderr: 'no server running on /tmp/tmux-0/default\n' });

function world({ socket = '' } = {}) {
  const w = { server: null, sessions: new Map(), clock: 1_796_000_000_000, told: [], logs: [] };
  w.run = async (cmd, args) => {
    assert.strictEqual(cmd, 'tmux');
    if (args[0] === 'list-sessions') {
      if (!w.server) return noServer();
      const out = [...w.sessions].map(([n, c]) => `${n}\t${c}\t${w.server.pid}\t${w.server.start}`).join('\n');
      return ok(out ? `${out}\n` : '');
    }
    if (args.join(' ') === KEEP_OFF) {
      if (!w.server) return noServer();
      w.server.exitEmpty = false;
      w.told.push(w.server.pid);
      return ok();
    }
    if (args[0] === 'display-message' && args.includes('has-session')) {
      if (!w.server) return noServer();
      const name = String(args[args.length - 1]).replace(/^=/, '');
      const stdout = `${w.server.pid}\t${w.server.start}\n`;
      if (!w.sessions.size) return { err: new Error('exit 1'), stdout, stderr: 'no current target\n' };
      if (w.sessions.has(name)) return ok(stdout);
      return { err: new Error('exit 1'), stdout, stderr: `can't find session: ${name}\n` };
    }
    throw new Error(`unexpected tmux call: ${args.join(' ')}`);
  };
  /** A session ends; a server still on tmux's default (exit-empty on) goes with its last one. */
  w.end = (name) => {
    w.sessions.delete(name);
    if (!w.sessions.size && w.server && w.server.exitEmpty !== false) w.server = null;
  };
  /** A session starts: in the server that runs, or in a fresh one tmux starts for it. */
  w.begin = (name, created, fresh) => {
    if (!w.server) w.server = { ...fresh };
    w.sessions.set(name, created);
  };
  let reg = {};
  w.reg = () => reg;
  w.box = lift(['reconcileSessionRegistryPass', 'probeSessionEnded', 'sawTmuxServer', 'tmuxServerRuns'], {
    // lost-restore's loss watch rides the same pass; these tests judge rows only.
    watchServerLoss: async () => {},
    currentBootId: () => null,   // a lost mark says its boot (lostBoot): no boot id here
    run: (...a) => w.run(...a),
    sessreg, tmuxSockLib, projectsLib, fs, path,
    CGROUP_PROC: NO_PROC,
    TMUX_SOCKET: socket,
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
  return w;
}

test('control: an end in a server that stays up (started with exit-empty off) is pruned', async () => {
  const w = world();
  w.server = { pid: 4100, start: 1_795_990_000, exitEmpty: false };
  w.sessions.set('a', 1_795_990_001);
  await w.pass();
  w.end('a');
  w.clock += 30_000;
  await w.pass();
  w.clock += WINDOW_MS + 1000;
  await w.pass();
  assert.strictEqual(w.reg().a, undefined);
});

test('the last session ends in a server the daemon did not start: told once to outlive it, that server confirms the end — pruned, not "lost"', async () => {
  const w = world();
  const X = { pid: 4100, start: 1_795_990_000 };   // started by `cc` over SSH: tmux's default, exit-empty on
  const Y = { pid: 5200, start: 1_796_000_100 };   // what tmux would start for the next session if X were gone
  w.server = { ...X };
  w.sessions.set('a', 1_795_990_001);
  await w.pass();
  assert.strictEqual(w.reg().a.serverPid, X.pid, 'a recorded in X');
  assert.deepStrictEqual(w.told, [X.pid], 'X is told the first time its identity is seen');

  // The user ends `a`, the host's last session.
  w.end('a');
  assert.ok(w.server && w.server.pid === X.pid, 'X outlives its last session');
  w.clock += 30_000;
  await w.pass();                       // a missing: noted

  // Later a new session is started — in X, which still runs.
  w.begin('b', 1_796_000_100, Y);
  w.clock += 30_000;
  await w.pass();
  w.clock += WINDOW_MS + 1000;
  await w.pass();                       // a due: probed — X itself says "can't find session: a"

  assert.deepStrictEqual(sessreg.lostRows(w.reg()).map((r) => r.name), [],
    'a session its user ended is not kept for restore as "lost with its server"');
  assert.strictEqual(w.reg().a, undefined, 'it is pruned, as an end in the same server is');
  assert.strictEqual(w.reg().b.serverPid, X.pid, 'b went into X');
  assert.deepStrictEqual(w.told, [X.pid], 'told once, not on every pass');
  assert.ok(w.logs.some((l) => /dropped 1 ended session\(s\): a$/.test(l)), w.logs.join('\n'));
  assert.ok(!w.logs.some((l) => /tmux server that stopped/.test(l)), w.logs.join('\n'));
});

test('…and with nothing started after it: the EMPTY server it lived in confirms the end ("no current target")', async () => {
  const w = world();
  w.server = { pid: 4100, start: 1_795_990_000 };
  w.sessions.set('a', 1_795_990_001);
  await w.pass();
  w.end('a');
  w.clock += 30_000;
  await w.pass();
  w.clock += WINDOW_MS + 1000;
  await w.pass();
  assert.strictEqual(w.reg().a, undefined, 'pruned on the word of the server it lived in');
  assert.deepStrictEqual(sessreg.lostRows(w.reg()), []);
});

test('told once per server identity: a new pid, or the same pid with another start time, is told again', async () => {
  const w = world();
  w.server = { pid: 4100, start: 1_795_990_000 };
  w.sessions.set('a', 1_795_990_001);
  for (let i = 0; i < 3; i++) await w.pass();
  assert.deepStrictEqual(w.told, [4100]);
  // X is killed with its sessions; Y comes up with one of its own.
  w.server = { pid: 5200, start: 1_796_000_100 };
  w.sessions = new Map([['b', 1_796_000_101]]);
  await w.pass();
  await w.pass();
  assert.deepStrictEqual(w.told, [4100, 5200]);
  // A reused pid is another server.
  w.server = { pid: 5200, start: 1_796_000_900 };
  await w.pass();
  assert.deepStrictEqual(w.told, [4100, 5200, 5200]);
  assert.strictEqual(w.logs.filter((l) => /outlives its last session/.test(l)).length, 3, w.logs.join('\n'));
});

test('a server first seen by a probe is told too', async () => {
  const w = world();
  w.server = { pid: 4100, start: 1_795_990_000, exitEmpty: false };
  w.sessions = new Map();
  const v = await w.box.probeSessionEnded('nobody');
  assert.strictEqual(v.gone, null, 'no row, an empty server: not proof of anything');
  assert.deepStrictEqual(w.told, [4100]);
});

test('a set-option that fails is said once and tried again on the next sighting', async () => {
  const w = world();
  w.server = { pid: 4100, start: 1_795_990_000 };
  w.sessions.set('a', 1_795_990_001);
  const real = w.run;
  let refuse = true;
  w.run = async (cmd, args) => (refuse && args.join(' ') === KEEP_OFF
    ? { err: Object.assign(new Error('timed out'), { killed: true, signal: 'SIGTERM' }), stdout: '', stderr: '' }
    : real(cmd, args));
  await w.pass();
  await w.pass();
  assert.deepStrictEqual(w.told, []);
  assert.strictEqual(w.logs.filter((l) => /could not set the server \(pid 4100\) to outlive/.test(l)).length, 1, w.logs.join('\n'));
  refuse = false;
  await w.pass();
  assert.deepStrictEqual(w.told, [4100], 'told once it answers');
  await w.pass();
  assert.deepStrictEqual(w.told, [4100]);
});

test('a private test socket is left as it is: never told', async () => {
  const w = world({ socket: 'huginn-test' });
  w.server = { pid: 4100, start: 1_795_990_000 };
  w.sessions.set('a', 1_795_990_001);
  await w.pass();
  await w.pass();
  assert.deepStrictEqual(w.told, []);
});

// ---- the gate's own starts ---------------------------------------------------

const FRESH = { pid: 7300, start: 1_796_000_300 };

/**
 * ensureTmuxServer on a host with NO server, lifted with what the starts need.
 * `start-server` alone exits at once (no session, exit-empty on); with
 * `set-option -g exit-empty off` in the same command the server stays up.
 */
function gate({ socket = '', systemdRun = 'systemd-run', unit = null } = {}) {
  const g = { server: null, calls: [], logs: [], reg: {} };
  g.run = async (cmd, args) => {
    g.calls.push(args.join(' '));
    assert.strictEqual(cmd, 'tmux');
    if (args[0] === 'ls') return g.server ? ok() : noServer();
    if (args[0] === 'start-server') {
      if (args.join(' ') === `start-server ; ${KEEP_OFF}`) g.server = { ...FRESH, exitEmpty: false };
      return ok();
    }
    if (args.join(' ') === IDENTITY) return g.server ? ok(`${g.server.pid}\t${g.server.start}\n`) : noServer();
    if (args.join(' ') === KEEP_OFF) {
      if (!g.server) return noServer();
      g.server.exitEmpty = false;
      return ok();
    }
    throw new Error(`unexpected tmux call: ${args.join(' ')}`);
  };
  g.box = lift(['ensureTmuxServer', 'tmuxServerReady', 'sawTmuxServer', 'noTmuxServer', 'registryAdd'], {
    run: (...a) => g.run(...a),
    sessreg, tmuxSockLib,
    TMUX_SOCKET: socket,
    TMUX_SYSTEMD_RUN: systemdRun,
    process: { env: {} },
    systemdBooted: () => false,
    tmuxServer: {},
    tmuxFailureVerdict: async () => ({ verdict: 'empty', unit: null }),
    tmuxServerUnit: () => 'huginn-tmux.service',
    startTmuxUnit: async () => {
      if (!unit) throw new Error('the unit path was not expected');
      return unit(g);
    },
    learnTmuxServerUnit: async () => {},
    loadRegistry: () => JSON.parse(JSON.stringify(g.reg)),
    saveRegistry: (s) => { g.reg = JSON.parse(JSON.stringify(s)); },
    recentEnds: sessreg.endMemory(),   // a launch forgets the name's end note
    log: (l) => g.logs.push(l),
    Date,
  }, PRELUDE);
  return g;
}

test('the plain start (no systemd) starts the server with exit-empty off in the same command, and does not tell it again', async () => {
  const g = gate();
  const r = await g.box.ensureTmuxServer();
  assert.strictEqual(r.ok, true);
  assert.ok(g.calls.includes(`start-server ; ${KEEP_OFF}`), g.calls.join('\n'));
  assert.ok(!g.calls.includes(KEEP_OFF), 'a server started with the option is not told it again');
  assert.ok(g.server && g.server.exitEmpty === false, 'the server outlives an empty start');
  assert.ok(g.logs.some((l) => /not booted with systemd/.test(l)), 'the one line that says where it runs');
  g.box.registryAdd('s', {});
  assert.deepStrictEqual(sessreg.serverOf(g.reg.s), FRESH, 'the session launched next carries that server');
});

test('a server the unit started is not told again either', async () => {
  const g = gate({
    unit: async (it) => { it.server = { ...FRESH, exitEmpty: false }; return { ok: true }; },
  });
  const r = await g.box.ensureTmuxServer();
  assert.strictEqual(r.ok, true);
  assert.ok(!g.calls.includes(KEEP_OFF), g.calls.join('\n'));
  assert.ok(g.calls.includes(IDENTITY), 'it names itself before the gate says ok');
});

test('a private test socket keeps its plain `start-server` and is never told', async () => {
  const g = gate({ socket: 'huginn-test', systemdRun: '' });
  const r = await g.box.ensureTmuxServer();
  assert.strictEqual(r.ok, true);
  assert.ok(g.calls.includes('start-server'), g.calls.join('\n'));
  assert.ok(!g.calls.some((c) => /exit-empty/.test(c)), g.calls.join('\n'));
});
