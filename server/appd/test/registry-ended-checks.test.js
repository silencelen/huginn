'use strict';
// The hostile checks of the "recently ended" memory (sessreg.endMemory,
// recentEnds) behind a project's lead: a note never outlives a sighting of the
// name, the keep is on a monotonic clock, the daemon's own kill counts only
// from the server the row named, and a row a launch rewrote mid-pass is kept.
//
// The real reconcileSessionRegistryPass, probeSessionEnded, reconcileProjectsPass,
// registryAdd, registryRemove and hardEndSession, lifted; the real lib/projects.
// tmux is a model with any number of servers, one of them answering on the
// socket path (`w.at`). No tmux, no daemon, no /proc.
//
// `memory: false` runs the same code with a memory that never recalls: what the
// code did before the memory (endedVerdict's `ended` is then always null), so a
// test can say whether the memory is what changed the outcome.

require('./no-owner-contact');
const { test } = require('node:test');
const assert = require('node:assert');
const sessreg = require('../lib/session-registry');
const projects = require('../lib/projects');
const tmuxSockLib = require('../lib/tmux-socket');
const { absenceLedger } = require('../lib/absence');
const { lift } = require('./lift-appd');

const WINDOW_MS = 60_000;
const PRELUDE = 'let tmuxServerSeen = null;\nlet tmuxServerKept = null;\nlet tmuxKeepFailSaid = null;';
const LEAD = 'p-lead';
const MEMBER = 'p-docs';
const server = (pid, start) => ({ pid, start, sessions: new Map(), alive: true });
const NEVER = { ask: () => 0, note: () => false, recall: () => null, forget: () => {}, size: 0 };

function world({ withMember = false, memory = true, projectsListingForgets = false } = {}) {
  // `hooks`: the world changes between a listing and a probe's question;
  // `after`: it changes after tmux answered a probe, before the daemon reads the answer.
  const w = { clock: 1_796_000_000_000, logs: [], hooks: [], after: [], servers: [], registryListFails: false, slowProbe: false };
  w.X = server(4100, 1_795_990_000);
  w.Y = server(5200, 1_796_000_100);
  w.servers.push(w.X, w.Y);
  w.Y.alive = false;
  w.at = w.X;
  w.project = {
    id: '5d1c0f00-0000-4000-8000-0000000000e9', slug: 'p', status: 'active',
    lead: { role: 'lead', name: LEAD, sessionId: null },
    members: withMember ? [{ role: 'docs', name: MEMBER, sessionId: null }] : [],
  };
  const answering = () => (w.at && w.at.alive ? w.at : null);
  const noServer = () => ({ err: new Error('exit 1'), stdout: '', stderr: 'no server running on /tmp/tmux-0/default\n' });
  const timedOut = (stdout) => ({ err: Object.assign(new Error('killed'), { killed: true, signal: 'SIGTERM' }), stdout, stderr: '' });
  w.run = async (cmd, args) => {
    assert.strictEqual(cmd, 'tmux');
    const name = String(args[args.length - 1]).replace(/^=/, '');
    if (args[0] === 'list-sessions') {
      if (w.registryListFails) return timedOut('');
      const s = answering();
      if (!s) return noServer();
      const out = [...s.sessions].map(([n, c]) => `${n}\t${c}\t${s.pid}\t${s.start}`).join('\n');
      return { err: null, stdout: out ? `${out}\n` : '', stderr: '' };
    }
    if (args[0] === 'display-message' && args.includes('has-session')) {
      const hook = w.hooks.shift();
      if (hook) await hook(name);   // the world changes between the listing and this probe
      const s = answering();
      if (!s) return noServer();
      const stdout = `${s.pid}\t${s.start}\n`;
      if (w.slowProbe) return timedOut(stdout);
      const answer = !s.sessions.size ? { err: new Error('exit 1'), stdout, stderr: 'no current target\n' }
        : s.sessions.has(name) ? { err: null, stdout, stderr: '' }
          : { err: new Error('exit 1'), stdout, stderr: `can't find session: ${name}\n` };
      const later = w.after.shift();
      if (later) await later(name);   // tmux has answered; the world moves before the daemon reads it
      return answer;
    }
    if (args[0] === 'display-message' && args.includes('kill-session')) {
      // The kill and the identity of the server it ran in, in one invocation.
      const s = answering();
      if (!s) return noServer();
      const stdout = `${s.pid}\t${s.start}\n`;
      if (s.sessions.delete(name)) return { err: null, stdout, stderr: '' };
      return { err: new Error('exit 1'), stdout, stderr: s.sessions.size ? `can't find session: ${name}\n` : 'no current target\n' };
    }
    if (args[0] === 'kill-session') {
      const s = answering();
      if (!s) return noServer();
      if (s.sessions.delete(name)) return { err: null, stdout: '', stderr: '' };
      return { err: new Error('exit 1'), stdout: '', stderr: s.sessions.size ? `can't find session: ${name}\n` : 'no current target\n' };
    }
    throw new Error(`unexpected tmux call: ${args.join(' ')}`);
  };
  let reg = {};
  w.reg = () => reg;
  const copy = () => JSON.parse(JSON.stringify(w.project));
  w.ends = memory ? sessreg.endMemory() : NEVER;
  w.box = lift(['reconcileSessionRegistryPass', 'probeSessionEnded', 'sawTmuxServer', 'reconcileProjectsPass',
    'registryAdd', 'registryRemove', 'hardEndSession'], {
    watchServerLoss: async () => {},
    currentBootId: () => null,
    run: (...a) => w.run(...a),
    sessreg, tmuxSockLib,
    projectsLib: projects,
    TMUX_SOCKET: 'scratch',   // sawTmuxServer notes the server and sets no option
    tmuxServerRuns: (pid) => w.servers.some((s) => s.alive && s.pid === Number(pid)),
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
    listSessions: async () => {
      const s = answering();
      const rows = s ? [...s.sessions.keys()].map((n) => ({ name: n, claudeSessionId: null })) : null;
      // The fix proposed for A1b, simulated here (no product change): every name a listing shows is forgotten.
      if (rows && projectsListingForgets) for (const r of rows) w.ends.forget(r.name);
      return rows;
    },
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
    // hardEndSession's world: a kill tmux could not explain is a failure; "can't find session" is absent.
    tmuxProvesAbsent: async (stderr) => /can't find session/.test(String(stderr)),
    clearSessionState: () => {},
    releaseSize: async () => {},
    softEnds: new Map(), launchingAt: new Map(), archiveIntents: new Map(),
    log: (l) => w.logs.push(l),
    Date: { now: () => w.clock },
  }, PRELUDE);
  w.pass = () => w.box.reconcileSessionRegistryPass();
  w.projectsPass = () => w.box.reconcileProjectsPass();
  w.tick = async () => { await w.pass(); await w.projectsPass(); };
  w.now = () => Math.floor(w.clock / 1000);
  w.wait = (ms) => { w.clock += ms; };
  /** The lead (and member) run in X; both reconciles see them; they end and leave X empty; the registry confirms and prunes. */
  w.endedInEmptyX = async () => {
    w.X.sessions.set(LEAD, w.X.start + 1);
    if (withMember) w.X.sessions.set(MEMBER, w.X.start + 2);
    await w.tick();
    w.X.sessions.clear();
    w.wait(1000);
    await w.tick();
    w.wait(WINDOW_MS + 1000);
    await w.pass();
    assert.strictEqual(w.reg()[LEAD], undefined, 'pruned: X itself confirmed the end');
  };
  return w;
}
const why = (w) => w.logs.join('\n');

// ---- attack 1: a live lead archived ------------------------------------------

test('A1a: p-lead made again in X (by cc) after the projects listing, before its probe: kept', async () => {
  const w = world();
  await w.endedInEmptyX();
  assert.ok(w.ends.recall(LEAD, w.now()), 'the end of the first p-lead is remembered with X');
  w.hooks.push(async () => { w.X.sessions.set(LEAD, w.X.start + 900); });
  await w.projectsPass();
  assert.strictEqual(w.project.status, 'active', why(w));
  for (let i = 0; i < 3; i++) { w.wait(WINDOW_MS + 1000); await w.tick(); }
  assert.strictEqual(w.project.status, 'active', why(w));
});

/**
 * The first p-lead ends in X (proved, noted, pruned). X's socket is swept and a
 * second server Y answers on the path; p-lead is made again in Y (cc). The
 * projects reconcile lists it there; the registry reconcile does not (its
 * listing timed out, or it was busy on a long probe), so no row and no forget.
 * Then Y's socket goes too and X (the unit's server) recreates its own on
 * SIGUSR1: X answers again, empty, while p-lead runs on in Y.
 */
async function movedToY(w) {
  await w.endedInEmptyX();
  w.Y.alive = true;
  w.at = w.Y;
  w.Y.sessions.set(LEAD, w.Y.start + 5);
  w.wait(1000);
  w.registryListFails = true;
  await w.tick();
  w.registryListFails = false;
  assert.strictEqual(w.project.status, 'active');
  assert.ok(w.logs.some((l) => /the lead \(p-lead\) is back in the session list/.test(l)), why(w));
  w.at = w.X;
  w.wait(1000);
  await w.tick();
  w.wait(WINDOW_MS + 1000);
  await w.tick();
}

test('A1b: p-lead runs on in Y, X answers empty inside the 10 minutes — never archived', async () => {
  const w = world();
  await movedToY(w);
  assert.ok(w.Y.sessions.has(LEAD), 'p-lead is running');
  assert.strictEqual(w.project.status, 'active', `archived while p-lead runs in Y:\n${why(w)}`);
});

test('A1b control: the same sequence with no memory (the code before f8a86250) holds', async () => {
  const w = world({ memory: false });
  await movedToY(w);
  assert.strictEqual(w.project.status, 'active', why(w));
});

test('A1b with the proposed fix simulated (the projects listing forgets what it lists): held, and the defect test\'s first end still archives', async () => {
  const w = world({ projectsListingForgets: true });
  await movedToY(w);
  assert.strictEqual(w.project.status, 'active', why(w));
  const v = world({ projectsListingForgets: true });
  await v.endedInEmptyX();
  await v.projectsPass();
  assert.strictEqual(v.project.status, 'archived', why(v));
});

test('A1c: X dies after the note; a new server takes the socket path (pid reused, or a new pid), empty — held', async () => {
  for (const pid of [4100, 6300]) {
    const w = world();
    await w.endedInEmptyX();
    w.X.alive = false;
    w.Y = server(pid, w.X.start + 50);
    w.servers.push(w.Y);
    w.at = w.Y;
    for (let i = 0; i < 4; i++) { await w.projectsPass(); w.wait(30_000); }
    assert.strictEqual(w.project.status, 'active', why(w));
  }
});

test('A1c: X dies after the note; the new server has other sessions — the outcome is the same with and without the memory', async () => {
  const out = [];
  for (const memory of [true, false]) {
    const w = world({ memory });
    await w.endedInEmptyX();
    w.X.alive = false;
    w.Y.alive = true;
    w.Y.sessions.set('other', w.Y.start + 1);
    w.at = w.Y;
    for (let i = 0; i < 4; i++) { await w.projectsPass(); w.wait(30_000); }
    out.push(w.project.status);
  }
  assert.deepStrictEqual(out, [out[1], out[1]], 'the memory changed the outcome');
});

// ---- attack 2: only a same-server proof writes a note ------------------------

test('A2: a timed-out probe, a failed listing, a stranded row and a lost row write no note', async () => {
  const w = world();
  w.X.sessions.set(LEAD, w.X.start + 1);
  await w.tick();
  w.X.sessions.clear();
  w.wait(1000);
  await w.tick();
  w.wait(WINDOW_MS + 1000);
  w.slowProbe = true;                      // tmux slow: the probe times out after printing X
  await w.tick();
  w.slowProbe = false;
  assert.strictEqual(w.ends.size, 0, 'a timeout proves nothing');
  assert.ok(w.reg()[LEAD], 'kept');
  w.registryListFails = true;              // the listing fails: no probe at all
  w.wait(WINDOW_MS);
  await w.pass();
  w.registryListFails = false;
  assert.strictEqual(w.ends.size, 0);
  w.Y.alive = true;                        // X's socket swept, Y answers, X still runs: stranded
  w.at = w.Y;
  w.wait(WINDOW_MS);
  await w.tick();
  assert.strictEqual(w.ends.size, 0, 'another server proves nothing');
  assert.ok(w.reg()[LEAD] && !sessreg.isLost(w.reg()[LEAD]), 'held, unmarked');
  w.X.alive = false;                       // X really dies: lost
  w.wait(WINDOW_MS);
  await w.tick();
  w.wait(WINDOW_MS);
  await w.tick();
  assert.ok(sessreg.isLost(w.reg()[LEAD]), why(w));
  assert.strictEqual(w.ends.size, 0, 'a lost row proves nothing');
  assert.strictEqual(w.project.status, 'active');
});

test('A2/A1: the memory never says "gone" where the row it replaces would not have', () => {
  const X = { pid: 4100, start: 1_795_990_000 };
  const at = 1_796_000_000;
  const row = { name: LEAD, createdAt: 1, serverPid: X.pid, serverStart: X.start, updatedAt: at - 60 };
  const heres = [null, X, { pid: X.pid, start: X.start + 7 }, { pid: 5200, start: X.start }, { pid: 5200, start: X.start + 9 }];
  const verdicts = [{ gone: null, why: 'no current target' }, { gone: true, why: "can't find session: p-lead" },
    { gone: false, why: 'tmux has it' }, { gone: null, why: 'timed out (SIGTERM)' },
    { gone: null, why: 'no server running on /tmp/tmux-0/default' }, null];
  let fired = 0;
  for (const here of heres) {
    for (const v of verdicts) {
      for (const runs of [() => false, () => true]) {
        for (const dt of [-1, 0, 1, sessreg.ENDED_KEEP_S, sessreg.ENDED_KEEP_S + 1]) {
          const m = sessreg.endMemory();
          m.note(LEAD, X, at);
          const withMem = sessreg.endedVerdict(v, here, null, runs, m.recall(LEAD, at + dt));
          const without = sessreg.endedVerdict(v, here, null, runs, null);
          const byRow = sessreg.endedVerdict(v, here, row, runs);
          if (withMem.gone === true && without.gone !== true) {
            fired++;
            assert.strictEqual(byRow.gone, true, JSON.stringify({ here, v, dt }));
          }
          if (withMem.gone !== true) assert.deepStrictEqual(withMem, without, JSON.stringify({ here, v, dt }));
        }
      }
    }
  }
  assert.ok(fired > 0, 'the memory did fire somewhere');
});

// ---- attack 3: windows and clocks --------------------------------------------

test('A3a: a clock that steps BACK after the note does not keep the note past ENDED_KEEP_S of real time', () => {
  const m = sessreg.endMemory();
  const at = 1_796_000_000;
  m.note(LEAD, { pid: 4100, start: 1_795_990_000 }, at);
  let wall = at - 3600;                    // the clock steps back an hour
  let real = 0;
  assert.strictEqual(m.recall(LEAD, wall), null, 'not recent');
  while (real <= 3600 + 300) { wall += 60; real += 60; m.recall(LEAD, wall); }
  // 65 minutes of real time after the proof:
  assert.strictEqual(m.recall(LEAD, wall), null, `believed ${real} s after the proof (keep ${sessreg.ENDED_KEEP_S} s)`);
});

test('A3b: a note that expires between the lead\'s probe and a member\'s in one pass leaves nothing half-written', async () => {
  const w = world({ withMember: true });
  // The member's row first, so the registry probes it first; its probe is slow (20 s).
  w.X.sessions.set(MEMBER, w.X.start + 2);
  w.X.sessions.set(LEAD, w.X.start + 1);
  await w.tick();
  w.X.sessions.clear();
  w.wait(1000);
  await w.tick();
  w.wait(WINDOW_MS + 1000);
  w.hooks.push(async () => {}, async () => { w.wait(20_000); });
  await w.pass();
  const lead = w.ends.recall(LEAD, w.now());
  const member = w.ends.recall(MEMBER, w.now());
  assert.ok(lead && member && lead.at > member.at, JSON.stringify({ lead, member }));
  // The projects reconcile asks next only when the member's note has just expired and the lead's has not.
  w.clock = (member.at + sessreg.ENDED_KEEP_S + 1) * 1000;
  await w.projectsPass();
  const p = w.project;
  const half = p.status === 'archived' && p.members.some((m) => m.role === 'docs');
  assert.ok(!half, `archived with the member still on its roster:\n${JSON.stringify(p)}\n${why(w)}`);
});

// ---- attack 4: the daemon's own kill --------------------------------------------

test('A4: the lead, its server\'s last session, ended through DELETE (hardEndSession) — the project is archived', async () => {
  const w = world();
  w.X.sessions.set(LEAD, w.X.start + 1);
  await w.tick();
  const r = await w.box.hardEndSession(LEAD);
  assert.strictEqual(r.err, null);
  assert.strictEqual(w.reg()[LEAD], undefined, 'registryRemove');
  // The kill ran in X, said so in the same tmux call, and X was the row's server: noted.
  const n = w.ends.recall(LEAD, w.now());
  assert.ok(n && n.pid === w.X.pid && n.start === w.X.start, `the kill noted ${JSON.stringify(n)}`);
  for (let i = 0; i < 6; i++) { w.wait(WINDOW_MS + 1000); await w.tick(); }
  assert.strictEqual(w.project.status, 'archived', `still ${w.project.status}:\n${why(w)}`);
});

test('A4 guards: a kill notes nothing from another server, from "can\'t find session", or with no server on the row', async () => {
  // The socket swept and Y answering while X runs on with the lead: the kill
  // finds a same-named session in Y and ends that one. Not the row's server.
  const a = world();
  a.X.sessions.set(LEAD, a.X.start + 1);
  await a.tick();
  a.Y.alive = true;
  a.Y.sessions.set(LEAD, a.Y.start + 1);
  a.at = a.Y;
  assert.strictEqual((await a.box.hardEndSession(LEAD)).err, null);
  assert.strictEqual(a.ends.size, 0, 'a kill in Y proves nothing about the lead the row put in X');
  a.at = a.X;   // X answers again: it still has the lead
  for (let i = 0; i < 4; i++) { a.wait(WINDOW_MS + 1000); await a.tick(); }
  assert.strictEqual(a.project.status, 'active', why(a));
  // "can't find session": the absent branch (the new-server case) never notes.
  const b = world();
  b.X.sessions.set(LEAD, b.X.start + 1);
  await b.tick();
  b.X.sessions.delete(LEAD);
  b.X.sessions.set('other', b.X.start + 2);
  const rb = await b.box.hardEndSession(LEAD);
  assert.strictEqual(rb.err, null);
  assert.strictEqual(rb.absent, true);
  assert.strictEqual(b.ends.size, 0, 'an absent session was not ended by this kill');
  // A row with no server (an older daemon's), or no row at all: nothing to compare with.
  for (const seed of [{ [LEAD]: { name: LEAD, createdAt: 1, updatedAt: 1 } }, {}]) {
    const c = world();
    c.X.sessions.set(LEAD, c.X.start + 1);
    c.box.saveRegistry(seed);
    assert.strictEqual((await c.box.hardEndSession(LEAD)).err, null);
    assert.strictEqual(c.ends.size, 0, JSON.stringify(seed));
  }
});

// ---- a note never outlives a sighting ----------------------------------------

test('S1: a launch (registryAdd) and tmux saying it has the name both forget the note', async () => {
  const w = world();
  await w.endedInEmptyX();
  assert.ok(w.ends.recall(LEAD, w.now()));
  w.box.registryAdd(LEAD, { cwd: '/w' });
  assert.strictEqual(w.ends.recall(LEAD, w.now()), null, 'a launch is a sighting');
  const v = world();
  await v.endedInEmptyX();
  v.X.sessions.set(LEAD, v.X.start + 900);   // made again, not yet listed
  assert.strictEqual((await v.box.probeSessionEnded(LEAD)).gone, false);
  assert.strictEqual(v.ends.recall(LEAD, v.now()), null, 'tmux has it: a sighting');
});

test('S2: every session listing forgets the names it shows (rememberBorn)', () => {
  const ends = sessreg.endMemory();
  const box = lift(['rememberBorn'], { sessionBorn: new Map(), recentEnds: ends });
  ends.note(LEAD, { pid: 4100, start: 1_795_990_000 }, 1_796_000_000);
  box.rememberBorn(LEAD, '1795990900');
  assert.strictEqual(ends.recall(LEAD, 1_796_000_000), null);
});

test('S3 and the older race: a launch while the registry\'s probe awaits — no note from that probe, and the row the launch wrote is kept', async () => {
  const w = world();
  w.X.sessions.set(LEAD, w.X.start + 1);
  await w.tick();
  w.X.sessions.clear();
  w.wait(1000);
  await w.tick();
  w.wait(WINDOW_MS + 1000);
  // X answers "no current target"; then, before the daemon reads it, the lead is launched again in X.
  w.after.push(async () => { w.X.sessions.set(LEAD, w.X.start + 70); w.box.registryAdd(LEAD, { cwd: '/w' }); });
  await w.pass();
  assert.strictEqual(w.ends.recall(LEAD, w.now()), null, `a note written after the sighting:\n${why(w)}`);
  assert.ok(w.reg()[LEAD] && w.reg()[LEAD].cwd === '/w', `the launch's row was dropped:\n${why(w)}`);
  for (let i = 0; i < 3; i++) { w.wait(WINDOW_MS + 1000); await w.tick(); }
  assert.strictEqual(w.project.status, 'active', why(w));
});

// ---- the keep's clock ---------------------------------------------------------

test('A3c: the keep is monotonic — a wall clock that stands still (or comes back to the note) does not stretch it', () => {
  let mono = 50_000;
  const X = { pid: 4100, start: 1_795_990_000 };
  const at = 1_796_000_000;
  const m = sessreg.endMemory(sessreg.ENDED_KEEP_S, () => mono);
  m.note(LEAD, X, at);
  mono += sessreg.ENDED_KEEP_S;
  assert.ok(m.recall(LEAD, at), 'the last second of the keep');
  mono += 1;
  assert.strictEqual(m.recall(LEAD, at), null, 'past the keep on the monotonic clock, whatever the wall says');
  // A wall clock that jumps ahead is not time that passed: the keep is the monotonic one.
  const f = sessreg.endMemory(sessreg.ENDED_KEEP_S, () => mono);
  f.note(LEAD, X, at);
  assert.deepStrictEqual(f.recall(LEAD, at + 3600), { pid: X.pid, start: X.start, at });
  mono += sessreg.ENDED_KEEP_S + 1;
  assert.strictEqual(f.recall(LEAD, at + 3600), null);
  // A note that sleeps never wakes: once the wall clock read before it, it is gone.
  const b = sessreg.endMemory(sessreg.ENDED_KEEP_S, () => mono);
  b.note(LEAD, X, at);
  assert.strictEqual(b.recall(LEAD, at - 1), null);
  assert.strictEqual(b.recall(LEAD, at), null, 'dropped, not asleep');
});
