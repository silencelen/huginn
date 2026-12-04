'use strict';
// A project whose lead was its tmux server's LAST session is archived when the lead ends.
//
// ⚠ THE HOLE. A server outlives its last session (exit-empty off) and then
// answers every name with "no current target". From the server a session
// lived in, that is an end (sessreg endedVerdict), and the registry reconcile
// pruned the lead's row on it. The projects reconcile asked about the lead
// next, found no row to compare servers with, and held: the project read
// "active" with a dead lead for as long as the empty server ran.
//
// The rule: an end the probe proved from the server the row named is
// remembered in memory for sessreg.ENDED_KEEP_S (that server and the time),
// and a name with no row is read against it: only that same server, still
// empty, confirms the end. A crash, a swept socket or a new server never
// writes one and is never believed, a name live again is forgotten, and a
// restart forgets everything.
//
// The real reconcileSessionRegistryPass, probeSessionEnded and
// reconcileProjectsPass, lifted, and the real lib/projects; `run` prints what
// tmux 3.6b prints. No tmux, no daemon, no /proc (a scratch folder stands in).

const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const sessreg = require('../lib/session-registry');
const projects = require('../lib/projects');
const tmuxSockLib = require('../lib/tmux-socket');
const { absenceLedger } = require('../lib/absence');
const { lift } = require('./lift-appd');

const WINDOW_MS = 60_000;
const PRELUDE = 'let tmuxServerSeen = null;\nlet tmuxServerKept = null;\nlet tmuxKeepFailSaid = null;';
const NO_PROC = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-noproc-'));
after(() => fs.rmSync(NO_PROC, { recursive: true, force: true }));

const X = { pid: 4100, start: 1_795_990_000 };   // the server the lead lives in: it outlives its last session
const Y = { pid: 5200, start: 1_796_000_100 };   // a NEW server on the same socket path
const LEAD = 'p-lead';
const MEMBER = 'p-docs';
const EMPTY = { gone: null, why: 'no current target' };
const GONE = { gone: true, why: "can't find session: p-lead" };
const HAS = { gone: false, why: 'tmux has it' };
const SLOW = { gone: null, why: 'timed out (SIGTERM)' };
const NO_SERVER = { gone: null, why: 'no server running on /tmp/tmux-0/default' };
const HOLDING_EMPTY = /project p: the lead \(p-lead\) has been missing .* \(no current target\) — holding/;

function projectRecord(withMember) {
  return {
    id: '5d1c0f00-0000-4000-8000-000000000002', slug: 'p', status: 'active',
    lead: { role: 'lead', name: LEAD, sessionId: null },
    members: withMember ? [{ role: 'docs', name: MEMBER, sessionId: null }] : [],
  };
}

/**
 * One host: tmux (`server`, `sessions`), the registry and the project on disk,
 * and a daemon over them. `start()` is the daemon starting: its end memory and
 * its absence ledgers are its own, so a restart is a new one over the same
 * disk and the same tmux. `emptyHost`: with no server answering, the session
 * list reads [] (tmux's no-server words and no unit pid), not unknown.
 */
function world({ withMember = false, emptyHost = false } = {}) {
  const w = { server: null, sessions: new Map(), clock: 1_796_000_000_000, logs: [], project: projectRecord(withMember) };
  const noServer = () => ({ err: new Error('exit 1'), stdout: '', stderr: 'no server running on /tmp/tmux-0/default\n' });
  w.run = async (cmd, args) => {
    assert.strictEqual(cmd, 'tmux');
    if (args[0] === 'list-sessions') {
      if (!w.server) return noServer();
      const out = [...w.sessions].map(([n, c]) => `${n}\t${c}\t${w.server.pid}\t${w.server.start}`).join('\n');
      return { err: null, stdout: out ? `${out}\n` : '', stderr: '' };
    }
    if (args.join(' ') === 'set-option -g exit-empty off') {
      return w.server ? { err: null, stdout: '', stderr: '' } : noServer();
    }
    if (args[0] === 'display-message' && args.includes('has-session')) {
      if (!w.server) return noServer();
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
  w.seed = (rows) => { reg = JSON.parse(JSON.stringify(rows)); };
  /** A row removed with no end proved by tmux (what a kill through the daemon does, registryRemove). */
  w.unrecord = (name) => { delete reg[name]; };
  const copy = () => JSON.parse(JSON.stringify(w.project));
  w.start = () => {
    // The keep's monotonic clock is this world's time, which only moves forward.
    w.ends = sessreg.endMemory(sessreg.ENDED_KEEP_S, () => w.clock / 1000);
    w.box = lift(['reconcileSessionRegistryPass', 'probeSessionEnded', 'sawTmuxServer', 'tmuxServerRuns', 'reconcileProjectsPass'], {
      // lost-restore's loss watch rides the same pass; these tests judge rows only.
      watchServerLoss: async () => {},
      currentBootId: () => null,
      run: (...a) => w.run(...a),
      sessreg, tmuxSockLib, fs, path,
      projectsLib: projects,
      CGROUP_PROC: NO_PROC,
      TMUX_SOCKET: '',
      listProjects: () => [copy()],
      runtimeLib: { assignGen: () => null },
      currentRuntime: () => null,
      loadRegistry: () => JSON.parse(JSON.stringify(reg)),
      saveRegistry: (s) => { reg = JSON.parse(JSON.stringify(s)); },
      readSessionState: () => null,
      rememberBorn: () => {},
      underRestart: () => false,
      registryAbsence: absenceLedger(WINDOW_MS),
      recentEnds: w.ends,
      // reconcileProjectsPass's world: the session list is the listing's names.
      listSessions: async () => (w.server ? [...w.sessions.keys()].map((name) => ({ name, claudeSessionId: null }))
        : (emptyHost ? [] : null)),
      withRestartingPresent: (rows) => rows,
      loadProject: () => copy(),
      detectManifest: (p) => p,
      updateProject: (id, mutate) => { const p = copy(); mutate(p); w.project = p; return p; },
      projectAbsence: absenceLedger(WINDOW_MS),
      ABSENT_CONFIRM_MS: WINDOW_MS,
      watchProject: () => {},
      forgetWatch: () => {},
      addLeadNotices: () => {},
      reportsLib: { endedNotice: () => ({}) },
      checkBudgets: () => {},
      log: (l) => w.logs.push(l),
      Date: { now: () => w.clock },
    }, PRELUDE);
  };
  w.start();
  w.pass = () => w.box.reconcileSessionRegistryPass();
  w.projectsPass = () => w.box.reconcileProjectsPass();
  w.tick = async () => { await w.pass(); await w.projectsPass(); };
  w.now = () => Math.floor(w.clock / 1000);
  /** The lead (and its member) run in X and both reconciles see them; then they end, X stays up empty, and both note it. */
  w.endInEmptyServer = async () => {
    w.server = { ...X };
    w.sessions = new Map([[LEAD, X.start + 1]]);
    if (withMember) w.sessions.set(MEMBER, X.start + 2);
    await w.tick();
    w.sessions = new Map();
    w.clock += 1000;
    await w.tick();
  };
  return w;
}

// ---- 1. the defect: the lead was the server's last session --------------------

test('the lead was its server\'s last session and ended: the registry prunes it first, and the project is still archived after the window', async () => {
  const w = world();
  await w.endInEmptyServer();
  assert.strictEqual(w.project.status, 'active', 'not on one look');
  w.clock += WINDOW_MS + 1000;
  await w.pass();
  assert.strictEqual(w.reg()[LEAD], undefined, 'the registry pruned the row: X itself confirmed the end');
  await w.projectsPass();
  assert.strictEqual(w.project.status, 'archived', w.logs.join('\n'));
  assert.strictEqual(w.project.endedReason, 'the lead session is gone');
  assert.ok(w.logs.some((l) => /^project p: archived — the lead session is gone/.test(l)), w.logs.join('\n'));
});

test('the lead and its member end together and leave the server empty: the member is dropped and the project archived', async () => {
  const w = world({ withMember: true });
  await w.endInEmptyServer();
  w.clock += WINDOW_MS + 1000;
  await w.tick();
  assert.strictEqual(w.reg()[LEAD], undefined);
  assert.strictEqual(w.reg()[MEMBER], undefined);
  assert.strictEqual(w.project.status, 'archived', w.logs.join('\n'));
  assert.deepStrictEqual(w.project.members, []);
  assert.ok(w.logs.some((l) => /^project p: dropped docs \(session gone/.test(l)), w.logs.join('\n'));
});

test('control: the same end with the projects reconcile asking before the registry prunes — archived, as before', async () => {
  const w = world();
  await w.endInEmptyServer();
  w.clock += WINDOW_MS + 1000;
  await w.projectsPass();
  assert.strictEqual(w.project.status, 'archived', w.logs.join('\n'));
  await w.pass();
  assert.strictEqual(w.reg()[LEAD], undefined);
});

test('control: a lead that ends beside another session is archived after the window ("can\'t find session")', async () => {
  const w = world();
  w.server = { ...X };
  w.sessions = new Map([[LEAD, X.start + 1], ['other', X.start + 2]]);
  await w.tick();
  w.sessions.delete(LEAD);
  w.clock += 1000;
  await w.tick();
  assert.strictEqual(w.project.status, 'active');
  w.clock += WINDOW_MS + 1000;
  await w.tick();
  assert.strictEqual(w.project.status, 'archived', w.logs.join('\n'));
});

// ---- 2. the server dies with the lead in it -----------------------------------

test('guard: the server DIES with the lead in it and nothing answers — held for restore, never archived, no end remembered', async () => {
  const w = world({ emptyHost: true });
  w.server = { ...X };
  w.sessions = new Map([[LEAD, X.start + 1]]);
  await w.tick();
  w.server = null;                         // X is killed with the lead in it
  w.sessions = new Map();
  for (let i = 0; i < 5; i++) { w.clock += WINDOW_MS + 1000; await w.tick(); }
  assert.strictEqual(w.project.status, 'active', w.logs.join('\n'));
  assert.ok(w.reg()[LEAD], 'its row is kept for the restore');
  assert.strictEqual(w.ends.size, 0, 'nothing confirmed an end, so none is remembered');
  assert.ok(w.logs.some((l) => /the lead \(p-lead\) has been missing .* \(no server running/.test(l)), w.logs.join('\n'));
  // A new server comes up for another session: to it the lead is "can't find session".
  w.server = { ...Y };
  w.sessions = new Map([['other', Y.start + 1]]);
  for (let i = 0; i < 5; i++) { w.clock += WINDOW_MS + 1000; await w.tick(); }
  assert.strictEqual(w.project.status, 'active', w.logs.join('\n'));
  assert.ok(sessreg.isLost(w.reg()[LEAD]), 'marked lost with X, kept for restore');
  assert.strictEqual(w.ends.size, 0);
});

// ---- 3. a new server answers "no current target" for everything ---------------

test('guard: the lead\'s server dies and a NEW empty server answers "no current target" to everything — held, never archived', async () => {
  const w = world();
  w.server = { ...X };
  w.sessions = new Map([[LEAD, X.start + 1]]);
  await w.tick();
  w.server = { ...Y };                     // X died with the lead; Y started on the socket path, empty
  w.sessions = new Map();
  for (let i = 0; i < 6; i++) { w.clock += WINDOW_MS + 1000; await w.tick(); }
  assert.strictEqual(w.project.status, 'active', w.logs.join('\n'));
  assert.ok(sessreg.isLost(w.reg()[LEAD]), 'kept for restore, lost with X');
  assert.strictEqual(w.ends.size, 0, 'Y never held the lead: no end is remembered');
});

test('guard: an end proved in X is not believed from a NEW empty server (X stopped before the projects reconcile asked)', async () => {
  const w = world();
  await w.endInEmptyServer();
  w.clock += WINDOW_MS + 1000;
  await w.pass();                          // X confirms the end: pruned, and remembered with X
  assert.strictEqual(w.reg()[LEAD], undefined);
  const noted = w.ends.recall(LEAD, w.now());
  assert.deepStrictEqual(noted && { pid: noted.pid, start: noted.start }, X, 'remembered with the server that confirmed it');
  w.server = { ...Y };                     // X stops; Y starts on the socket path, empty
  for (let i = 0; i < 4; i++) { await w.projectsPass(); w.clock += 30_000; await w.pass(); }
  assert.strictEqual(w.project.status, 'active', w.logs.join('\n'));
  assert.ok(w.logs.some((l) => HOLDING_EMPTY.test(l)), w.logs.join('\n'));
});

// ---- 4. the memory is short, and only for the session that ended ---------------

test('guard: the memory expires — a projects reconcile that asks only after ENDED_KEEP_S holds, as before', async () => {
  const w = world();
  await w.endInEmptyServer();
  w.clock += WINDOW_MS + 1000;
  await w.pass();                          // pruned, and remembered
  w.clock += (sessreg.ENDED_KEEP_S + 1) * 1000;   // the projects reconcile was busy all this while
  assert.strictEqual(w.ends.recall(LEAD, w.now()), null, 'forgotten');
  await w.projectsPass();
  w.clock += WINDOW_MS + 1000;
  await w.tick();
  assert.strictEqual(w.project.status, 'active', w.logs.join('\n'));
  assert.ok(w.logs.some((l) => HOLDING_EMPTY.test(l)), w.logs.join('\n'));
});

test('guard: a lead made again under the same name is not judged by the end of the one before it', async () => {
  const w = world();
  await w.endInEmptyServer();
  w.clock += WINDOW_MS + 1000;
  await w.pass();                          // the first p-lead: pruned, remembered with X
  w.sessions.set(LEAD, X.start + 500);     // p-lead made again, in X
  w.clock += 1000;
  await w.pass();
  assert.ok(w.reg()[LEAD], 'the new session is recorded');
  assert.strictEqual(w.ends.recall(LEAD, w.now()), null, 'live again: the earlier end is forgotten');
  // The new one goes with no end proved by tmux (its row removed, as a kill through the daemon does), and X is empty again.
  w.sessions.delete(LEAD);
  w.unrecord(LEAD);
  const v = await w.box.probeSessionEnded(LEAD);
  assert.deepStrictEqual({ ...v }, EMPTY, 'held, as before: not judged by the end of the session that had the name before');
});

test('guard: only an end the row\'s own server proved is remembered — not a rowless answer, an older daemon\'s row, or the memory\'s own verdict', async () => {
  const w = world();
  w.server = { ...X };
  w.sessions = new Map([['other', X.start + 1]]);
  // No row at all: X's "can't find session" is an end on the old rule, and proves nothing about a server.
  const rowless = await w.box.probeSessionEnded('never-recorded');
  assert.strictEqual(rowless.gone, true);
  // A row an older daemon wrote (no server recorded): pruned on the old rule, never remembered.
  w.seed({ old: { name: 'old', createdAt: 1, claudeSessionId: null, cwd: null, updatedAt: w.now() } });
  assert.strictEqual((await w.box.probeSessionEnded('old')).gone, true);
  assert.strictEqual(w.ends.size, 0, 'neither was proved from the server a row named');
  // A real end, remembered once; the verdict the memory gives does not renew it.
  w.seed({});
  w.sessions = new Map([[LEAD, X.start + 2]]);
  await w.pass();
  w.sessions = new Map();
  w.clock += 1000;
  await w.pass();
  w.clock += WINDOW_MS + 1000;
  await w.pass();
  const first = w.ends.recall(LEAD, w.now());
  assert.ok(first, 'X confirmed the end of its row');
  w.clock += 5 * 60_000;
  assert.strictEqual((await w.box.probeSessionEnded(LEAD)).gone, true, 'X, still empty, confirms it from memory');
  assert.strictEqual(w.ends.recall(LEAD, w.now()).at, first.at, 'not renewed: the memory never outlives ENDED_KEEP_S from the proof');
});

// ---- 5. a restart between the end and the probe ------------------------------

test('guard: the daemon restarts between the end and the probe — no archive from a memory that did not survive, and no crash', async () => {
  const w = world();
  await w.endInEmptyServer();
  w.clock += WINDOW_MS + 1000;
  await w.pass();                          // pruned, and remembered — in this daemon's memory only
  assert.strictEqual(w.reg()[LEAD], undefined);
  w.start();                               // the daemon restarts: the same registry, project and tmux
  assert.strictEqual(w.ends.size, 0, 'the new daemon remembers nothing');
  for (let i = 0; i < 4; i++) { await w.tick(); w.clock += WINDOW_MS + 1000; }
  assert.strictEqual(w.project.status, 'active', w.logs.join('\n'));
  assert.ok(w.logs.some((l) => HOLDING_EMPTY.test(l)), w.logs.join('\n'));
});

// ---- the pure halves ----------------------------------------------------------

test('endMemory: an end is recalled with its server and time inside ENDED_KEEP_S and not a second after; forget drops it', () => {
  let mono = 1000;   // the keep's monotonic clock, moved here with the wall clock
  const m = sessreg.endMemory(sessreg.ENDED_KEEP_S, () => mono);
  const t = 1_796_000_000;
  assert.strictEqual(m.note('a', X, t), true);
  assert.deepStrictEqual(m.recall('a', t), { pid: X.pid, start: X.start, at: t });
  mono += sessreg.ENDED_KEEP_S;
  assert.deepStrictEqual(m.recall('a', t + sessreg.ENDED_KEEP_S), { pid: X.pid, start: X.start, at: t }, 'the last second of the window');
  mono += 1;
  assert.strictEqual(m.recall('a', t + sessreg.ENDED_KEEP_S + 1), null, 'past it');
  m.note('a', X, t);
  assert.strictEqual(m.recall('a', t - 1), null, 'a clock that went back is not "recent"');
  assert.strictEqual(m.recall('a', t), null, 'and the note is gone: it does not wake when the clock comes back');
  m.note('a', X, t);
  assert.strictEqual(m.recall('a', 'later'), null);
  m.note('a', X, t);
  assert.strictEqual(m.recall('b', t), null, 'another name');
  m.forget('a');
  assert.strictEqual(m.recall('a', t), null);
  m.note('a', X, t);
  m.recall('a', t).pid = 1;
  assert.strictEqual(m.recall('a', t).pid, X.pid, 'a recall is a copy');
  assert.ok(sessreg.ENDED_KEEP_S > 0 && sessreg.ENDED_KEEP_S <= 15 * 60, 'short');
});

test('endMemory: only a name, a whole server and a time are remembered; a stale note goes when the next is made', () => {
  let mono = 1000;
  const m = sessreg.endMemory(60, () => mono);
  const t = 1_796_000_000;
  const bad = [['', X, t], [null, X, t], ['a', null, t], ['a', { pid: X.pid }, t], ['a', { pid: 0, start: 1 }, t],
    ['a', 'X', t], ['a', X, 0], ['a', X, 'soon'], ['a', X, NaN], ['a', X, -5]];
  for (const [name, server, now] of bad) {
    assert.strictEqual(m.note(name, server, now), false, JSON.stringify([name, server, String(now)]));
  }
  assert.strictEqual(m.size, 0);
  m.note('old', X, t);
  mono += 61;
  m.note('new', Y, t + 61);
  assert.strictEqual(m.size, 1, 'the stale note went');
  assert.strictEqual(m.recall('new', t + 61).pid, Y.pid);
});

test('endedVerdict with a remembered end: a name with NO row is an end only when the SAME server, still empty, answers', () => {
  const ended = { pid: X.pid, start: X.start, at: 1_796_000_000 };
  const v = sessreg.endedVerdict(EMPTY, { ...X }, null, null, ended);
  assert.strictEqual(v.gone, true);
  assert.match(v.why, /no sessions left/);
  // Every other answer is what it was without the memory.
  assert.deepStrictEqual(sessreg.endedVerdict(EMPTY, { ...Y }, null, null, ended), EMPTY, 'a new empty server says this to every name');
  assert.deepStrictEqual(sessreg.endedVerdict(EMPTY, { pid: X.pid, start: X.start + 600 }, null, null, ended), EMPTY,
    'a reused pid is another server');
  assert.deepStrictEqual(sessreg.endedVerdict(EMPTY, null, null, null, ended), EMPTY, 'the answering server unknown');
  assert.deepStrictEqual(sessreg.endedVerdict(SLOW, { ...X }, null, null, ended), SLOW, 'a timeout stays a hold');
  assert.deepStrictEqual(sessreg.endedVerdict(NO_SERVER, null, null, null, ended), NO_SERVER, 'no server: no end');
  assert.deepStrictEqual(sessreg.endedVerdict(HAS, { ...X }, null, null, ended), HAS, 'tmux has it: it runs');
  assert.deepStrictEqual(sessreg.endedVerdict(GONE, { ...Y }, null, null, ended), GONE,
    '"can\'t find session" with no row was an end before, and is');
  assert.deepStrictEqual(sessreg.endedVerdict(EMPTY, { ...X }, null), EMPTY, 'nothing remembered: held, as before');
  for (const weird of [{}, { pid: X.pid }, { pid: 'x', start: X.start }, 'X', 7, true]) {
    assert.deepStrictEqual(sessreg.endedVerdict(EMPTY, { ...X }, null, null, weird), EMPTY, JSON.stringify(weird));
  }
});

test('endedVerdict: a remembered end never overrides a row', () => {
  const ended = { pid: X.pid, start: X.start, at: 1_796_000_000 };
  const row = (over = {}) => ({ name: LEAD, createdAt: 1, claudeSessionId: null, cwd: null,
    serverPid: Y.pid, serverStart: Y.start, updatedAt: 1_796_000_000, ...over });
  // The row says it lives in Y; X answers empty: lost with Y, never an end.
  const v = sessreg.endedVerdict(EMPTY, { ...X }, row(), () => false, ended);
  assert.strictEqual(v.gone, null);
  assert.strictEqual(v.lost, true);
  // An older daemon's row (no server recorded): the verdict as it was.
  assert.deepStrictEqual(sessreg.endedVerdict(EMPTY, { ...X }, row({ serverPid: null, serverStart: null }), null, ended), EMPTY);
  // A lost row: held for restore, whatever is remembered.
  const lost = row({ lostAt: 1_796_000_000, lostServer: { ...Y } });
  assert.strictEqual(sessreg.endedVerdict(EMPTY, { ...X }, lost, null, ended).lost, true);
});
