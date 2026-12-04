'use strict';
// "Lost" only when the old server is really gone.
//
// ⚠ THE HOLE. "Lost with its server" was decided on "another server
// answered", never on "the server it lived in no longer exists". The
// 2026-10-27 shape: the socket was swept and a SECOND server was started on
// the path while the first, holding every session, ran on. The daemon talked
// to the second; every stranded session was marked lost, logged "was in the
// tmux server that stopped (pid …)" — untrue, that pid was alive — and listed
// by lostRows, which restore-after-loss builds on: it would resume each
// conversation a second time while the first still ran.
//
// The rule: before a row is marked lost (the probe's "another server"
// branch), the recorded server pid is looked at. A process with tmux's own
// title, `tmux: server`, still running, means that server runs on: the row is
// HELD (`gone: null`, "the tmux server it was in (pid N) still runs but is not
// the one answering"), not marked lost, and one log line says so. Gone, a
// zombie, or another program on that pid: lost, as before.
//
// ⚠ WHERE THE TITLE IS. tmux 3.6b built without libbsd titles its server
// with prctl(PR_SET_NAME): `/proc/<pid>/comm` and `stat`'s second field
// read `tmux: server`, while `cmdline` keeps the argv it was started with
// (`tmux new-session …`) — checked on a private socket, and pinned by the REAL
// test at the end. Built with libbsd's setproctitle the title is written over
// the argv, and `cmdline` starts with it. Both count.
//
// The real reconcileSessionRegistryPass, probeSessionEnded and tmuxServerRuns,
// lifted, over a scratch /proc whose entries a test writes; `run` prints what
// tmux 3.6b prints. No daemon; the one real tmux is a private socket.

const { test, after } = require('node:test');
// Its private tmux server (the real-title case) is swept by the shared cleanup.
require('./tmux-cleanup');
const assert = require('node:assert');
const { execFileSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const sessreg = require('../lib/session-registry');
const projects = require('../lib/projects');
const tmuxSockLib = require('../lib/tmux-socket');
const { absenceLedger } = require('../lib/absence');
const { lift } = require('./lift-appd');
const { REAL_TMUX } = require('./tmux-shim');

const WINDOW_MS = 60_000;
const PRELUDE = 'let tmuxServerSeen = null;\nlet tmuxServerKept = null;\nlet tmuxKeepFailSaid = null;';
const ROOT = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-stranded-'));
after(() => fs.rmSync(ROOT, { recursive: true, force: true }));
let procs = 0;

/** A scratch /proc. `put(pid, comm, state, cmdline)` writes one process; `drop(pid)` ends it. */
function scratchProc() {
  const dir = path.join(ROOT, `proc-${++procs}`);
  fs.mkdirSync(dir);
  return {
    dir,
    put(pid, comm, { state = 'S', cmdline = 'tmux\0new-session\0-d\0' } = {}) {
      fs.mkdirSync(path.join(dir, String(pid)), { recursive: true });
      fs.writeFileSync(path.join(dir, String(pid), 'stat'), `${pid} (${comm}) ${state} 1 ${pid} ${pid} 0 -1 4194368 374 0 0 0\n`);
      fs.writeFileSync(path.join(dir, String(pid), 'cmdline'), cmdline);
    },
    drop(pid) { fs.rmSync(path.join(dir, String(pid)), { recursive: true, force: true }); },
  };
}

const X = { pid: 4100, start: 1_795_996_400 };       // the server the sessions live in
const Y = { pid: 4101, start: 1_796_000_000 };       // a SECOND server, started on the same socket path

function world(proc) {
  const w = { server: null, sessions: new Map(), clock: 1_796_000_000_000, logs: [] };
  w.run = async (cmd, args) => {
    if (args[0] === 'list-sessions') {
      const out = [...w.sessions].map(([n, c]) => `${n}\t${c}\t${w.server.pid}\t${w.server.start}`).join('\n');
      return { err: null, stdout: out ? `${out}\n` : '', stderr: '' };
    }
    if (args.join(' ') === 'set-option -g exit-empty off') return { err: null, stdout: '', stderr: '' };
    if (args[0] === 'display-message' && args.includes('has-session')) {
      const name = String(args[args.length - 1]).replace(/^=/, '');
      const stdout = `${w.server.pid}\t${w.server.start}\n`;
      if (!w.sessions.size) return { err: new Error('exit 1'), stdout, stderr: 'no current target\n' };
      if (w.sessions.has(name)) return { err: null, stdout, stderr: '' };
      return { err: new Error('exit 1'), stdout, stderr: `can't find session: ${name}\n` };
    }
    throw new Error(`unexpected tmux call: ${args.join(' ')}`);
  };
  let reg = {};
  w.reg = () => reg;
  w.box = lift(['reconcileSessionRegistryPass', 'probeSessionEnded', 'sawTmuxServer', 'tmuxServerRuns'], {
    // lost-restore's loss watch rides the same pass; these tests judge rows only.
    watchServerLoss: async () => {},
    currentBootId: () => null,   // a lost mark says its boot (lostBoot): no boot id here
    run: (...a) => w.run(...a), sessreg, tmuxSockLib, fs, path,
    projectsLib: projects, listProjects: () => [],
    CGROUP_PROC: proc.dir, TMUX_SOCKET: '',
    runtimeLib: { assignGen: () => null }, currentRuntime: () => null,
    loadRegistry: () => JSON.parse(JSON.stringify(reg)),
    saveRegistry: (s) => { reg = JSON.parse(JSON.stringify(s)); },
    readSessionState: () => null, rememberBorn: () => {}, underRestart: () => false,
    registryAbsence: absenceLedger(WINDOW_MS), log: (l) => w.logs.push(l), Date: { now: () => w.clock },
    recentEnds: sessreg.endMemory(),   // the daemon's memory of proved ends: its own per daemon
  }, PRELUDE);
  w.pass = () => w.box.reconcileSessionRegistryPass();
  /** `a` lives in X; the socket is swept and Y is started on its path; the daemon talks to Y from then on. */
  w.strand = async () => {
    w.server = X;
    w.sessions.set('a', X.start + 1);
    await w.pass();
    w.server = Y;
    w.sessions = new Map([['b', Y.start + 1]]);
    w.clock += 1000;
    await w.pass();
    w.clock += WINDOW_MS + 1000;
    await w.pass();
  };
  return w;
}

const STRANDED = `the tmux server it was in (pid ${X.pid}) still runs but is not the one answering`;

test('a server that still runs (stranded behind a second one) is not "the tmux server that stopped"', async () => {
  const proc = scratchProc();
  proc.put(X.pid, 'tmux: server');        // X runs on, with `a` in it, unreachable
  const w = world(proc);
  await w.strand();
  for (let i = 0; i < 3; i++) { w.clock += 30_000; await w.pass(); }

  assert.deepStrictEqual(w.logs.filter((l) => /tmux server that stopped/.test(l)), [],
    'logged as "the tmux server that stopped" while that server\'s pid runs');
  assert.deepStrictEqual(sessreg.lostRows(w.reg()).map((r) => r.name), [],
    'a session still running in its (stranded) server is not handed to restore-after-loss');
  assert.ok(w.reg().a && !sessreg.isLost(w.reg().a), 'kept, unmarked');
  assert.deepStrictEqual(sessreg.serverOf(w.reg().a), X, 'still recorded in X');
  assert.strictEqual(w.logs.filter((l) => l.includes(STRANDED)).length, 1, `said once:\n${w.logs.join('\n')}`);
  assert.ok(w.logs.some((l) => /session registry: a has been missing .* but tmux would not confirm it is gone \(the tmux server it was in \(pid 4100\) still runs but is not the one answering\) — kept/.test(l)));
});

test('the stranded server exits later: the next probe finds it gone, and the row is marked lost then', async () => {
  const proc = scratchProc();
  proc.put(X.pid, 'tmux: server');
  const w = world(proc);
  await w.strand();
  assert.ok(!sessreg.isLost(w.reg().a));
  proc.drop(X.pid);
  w.clock += 30_000;
  await w.pass();
  assert.ok(sessreg.isLost(w.reg().a), 'lost with X, now that X is gone');
  assert.deepStrictEqual(w.reg().a.lostServer, X);
  assert.strictEqual(w.logs.filter((l) => /a was in the tmux server that stopped \(pid 4100,/.test(l)).length, 1, w.logs.join('\n'));
});

test('gone, a zombie, a tmux CLIENT or another program on that pid: lost, as before', async () => {
  const cases = {
    'no process': (p) => p,
    'a zombie still named tmux: server': (p) => { p.put(X.pid, 'tmux: server', { state: 'Z', cmdline: '' }); return p; },
    'a dead task (X)': (p) => { p.put(X.pid, 'tmux: server', { state: 'X', cmdline: '' }); return p; },
    'a tmux client': (p) => { p.put(X.pid, 'tmux: client'); return p; },
    'another program on the reused pid': (p) => { p.put(X.pid, 'node', { cmdline: 'node\0server.js\0' }); return p; },
  };
  for (const [what, make] of Object.entries(cases)) {
    const w = world(make(scratchProc()));
    await w.strand();
    assert.ok(sessreg.isLost(w.reg().a), `${what}: lost`);
    assert.strictEqual(w.logs.filter((l) => /a was in the tmux server that stopped/.test(l)).length, 1, `${what}: said once`);
    assert.ok(!w.logs.some((l) => l.includes('still runs')), `${what}: not called running`);
  }
});

test('a libbsd-built tmux: the title over the argv (cmdline "tmux: server (…)") also counts', async () => {
  const proc = scratchProc();
  proc.put(X.pid, 'tmux', { cmdline: 'tmux: server (/tmp/tmux-0/default)\0\0\0\0' });
  const w = world(proc);
  await w.strand();
  assert.ok(!sessreg.isLost(w.reg().a));
  assert.ok(w.logs.some((l) => l.includes(STRANDED)));
});

test('the projects reconcile reads the same hold: gone null with the reason, no drop, no archive', async () => {
  const proc = scratchProc();
  proc.put(X.pid, 'tmux: server');
  const w = world(proc);
  w.server = X;
  w.sessions = new Map([['p-lead', X.start + 1], ['p-docs', X.start + 2]]);
  await w.pass();
  w.server = Y;
  w.sessions = new Map([['b', Y.start + 1]]);
  const p = {
    id: 'p1', slug: 'web', status: 'active',
    lead: { role: 'lead', name: 'p-lead', sessionId: null },
    members: [{ role: 'docs', name: 'p-docs', sessionId: null }],
  };
  const ledger = absenceLedger(WINDOW_MS);
  const plan = projects.reconcilePlan(p, [{ name: 'b' }]);
  const T0 = w.clock;
  const probe = (n) => w.box.probeSessionEnded(n);
  await projects.confirmPlan(p, plan, { ledger, now: T0, windowMs: WINDOW_MS, probe });
  const due = await projects.confirmPlan(p, plan, { ledger, now: T0 + WINDOW_MS, windowMs: WINDOW_MS, probe });
  assert.deepStrictEqual(due.drop, []);
  assert.strictEqual(due.endProject, false);
  assert.strictEqual(due.notes.filter((n) => n.includes(`would not confirm it is gone (${STRANDED}) — holding`)).length, 2,
    due.notes.join('\n'));
  const v = await w.box.probeSessionEnded('p-lead');
  assert.strictEqual(v.gone, null);
  assert.notStrictEqual(v.lost, true, 'not a "lost" verdict: nothing marks it');
});

// ---- the pure halves ---------------------------------------------------------

test('runningServerProc: tmux\'s title on a live process, in stat or over the argv; never a zombie', () => {
  const stat = (comm, state = 'S') => `4100 (${comm}) ${state} 1 4100 4100 0 -1 4194368 374 0 0\n`;
  const yes = [
    [stat('tmux: server'), 'tmux\0-L\0x\0new-session\0'],
    [stat('tmux: server', 'R'), ''],
    [stat('tmux: server', 'D'), null],
    [stat('tmux'), 'tmux: server (/tmp/tmux-0/default)\0'],
  ];
  for (const [s, c] of yes) assert.strictEqual(tmuxSockLib.runningServerProc(s, c), true, JSON.stringify([s, c]));
  const no = [
    [stat('tmux: server', 'Z'), ''],
    [stat('tmux: server', 'X'), ''],
    [stat('tmux: client'), 'tmux\0attach\0'],
    [stat('node'), 'node\0server.js\0'],
    [stat('tmux'), 'tmux\0new-session\0'],
    [stat('a) (tmux: server'), ''],
    [null, 'tmux: server (/tmp/tmux-0/default)'],
    ['', ''],
    ['garbage', 'tmux: server'],
    [undefined, undefined],
  ];
  for (const [s, c] of no) assert.strictEqual(tmuxSockLib.runningServerProc(s, c), false, JSON.stringify([s, c]));
});

test('endedVerdict: another server answering, the recorded one still running — held, not lost; the same server is never asked about', () => {
  const row = { name: 'a', createdAt: 1, serverPid: X.pid, serverStart: X.start, updatedAt: 1_796_000_000 };
  const GONE = { gone: true, why: "can't find session: a" };
  const asked = [];
  const runs = (pid) => { asked.push(pid); return pid === X.pid; };
  assert.deepStrictEqual({ ...sessreg.endedVerdict(GONE, Y, row, runs) }, { gone: null, why: STRANDED });
  assert.deepStrictEqual(asked, [X.pid]);
  const lost = sessreg.endedVerdict(GONE, Y, row, () => false);
  assert.strictEqual(lost.lost, true, 'gone: lost, as before');
  assert.match(lost.why, /^it was in a tmux server that is gone \(last seen \d{4}-\d\d-\d\d \d\d:\d\d:\d\d\) — kept for restore$/);
  asked.length = 0;
  assert.deepStrictEqual(sessreg.endedVerdict(GONE, X, row, runs), GONE, 'the same server: an end is an end');
  assert.deepStrictEqual(asked, [], 'and its pid is not looked at');
  assert.strictEqual(sessreg.endedVerdict(GONE, Y, row).lost, true, 'no look given: lost, as before');
  // The ANSWERING server holds the recorded pid (reused, with a new start
  // time): one pid is one process, so the recorded server cannot run there —
  // its title is the new server's, and the row is lost, never held for good.
  asked.length = 0;
  const reused = sessreg.endedVerdict(GONE, { pid: X.pid, start: X.start + 600 }, row, runs);
  assert.strictEqual(reused.lost, true);
  assert.deepStrictEqual(asked, [], 'its pid is not looked at');
});

// ---- the real thing ----------------------------------------------------------

test('REAL: a running private tmux server reads as running, this process does not, and the server reads as gone once killed', async () => {
  const sock = `huginn-stranded-${process.pid}`;
  const tmux = (args) => execFileSync(REAL_TMUX, ['-f', '/dev/null', '-L', sock, ...args], { encoding: 'utf8' });
  const box = lift(['tmuxServerRuns'], { fs, path, tmuxSockLib, CGROUP_PROC: '/proc' });
  try {
    tmux(['new-session', '-d', '-s', 'probe', 'cat >/dev/null']);
    const pid = Number(tmux(['display-message', '-p', '#{pid}']).trim());
    assert.ok(pid > 1, 'the private server named its pid');
    assert.strictEqual(box.tmuxServerRuns(pid), true, `/proc/${pid} is tmux's server, by its own title`);
    assert.strictEqual(box.tmuxServerRuns(process.pid), false, 'a node process is not a tmux server');
    assert.strictEqual(box.tmuxServerRuns(1), false, 'pid 1 never is');
    assert.strictEqual(box.tmuxServerRuns('x'), false);
    tmux(['kill-server']);
    const deadline = Date.now() + 5000;
    while (box.tmuxServerRuns(pid) && Date.now() < deadline) await new Promise((r) => setTimeout(r, 50));
    assert.strictEqual(box.tmuxServerRuns(pid), false, 'gone once it has exited');
  } finally {
    try { tmux(['kill-server']); } catch { /* already gone */ }
  }
});
