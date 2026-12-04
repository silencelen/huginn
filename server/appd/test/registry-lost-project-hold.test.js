'use strict';
// No untrue archive a week later: an open project keeps its lost sessions.
//
// ⚠ THE HOLE. The project hold for a lead lost with its server ended,
// silently, on day 7: the registry dropped the lost row after LOST_KEEP_S
// ("never counted as a session that ended"), from then on probeSessionEnded
// found no row and fell back to the old rule, and the NEW server's "can't find
// session" — a server the lead never lived in — confirmed the lead gone. The
// project was archived (terminal), logged as "the lead session is gone". The
// 2026-11-29 harm, a week late.
//
// The rule: a lost row whose session is the lead or a member of a project
// that is not archived does NOT expire; only other lost rows go after 7 days.
// The project stays held until a person restores, reopens or ends it.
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
const DAY_MS = 24 * 60 * 60 * 1000;
const PRELUDE = 'let tmuxServerSeen = null;\nlet tmuxServerKept = null;\nlet tmuxKeepFailSaid = null;';
const NO_PROC = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-noproc-'));
after(() => fs.rmSync(NO_PROC, { recursive: true, force: true }));

const LEAD = 'p-lead';
const MEMBER = 'p-docs';
const projectRecord = () => ({
  id: '5d1c0f00-0000-4000-8000-000000000001', slug: 'p', status: 'active',
  lead: { role: 'lead', name: LEAD, sessionId: null },
  members: [{ role: 'docs', name: MEMBER, sessionId: null }],
});

function world({ listProjects } = {}) {
  const w = { server: null, sessions: new Map(), clock: 1_796_000_000_000, logs: [], project: projectRecord() };
  const noServer = () => ({ err: new Error('exit 1'), stdout: '', stderr: 'no server running on /tmp/tmux-0/default\n' });
  w.run = async (cmd, args) => {
    if (args[0] === 'list-sessions') {
      if (!w.server) return noServer();
      const out = [...w.sessions].map(([n, c]) => `${n}\t${c}\t${w.server.pid}\t${w.server.start}`).join('\n');
      return { err: null, stdout: out ? `${out}\n` : '', stderr: '' };
    }
    if (args.join(' ') === 'set-option -g exit-empty off') return { err: null, stdout: '', stderr: '' };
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
  const copy = () => JSON.parse(JSON.stringify(w.project));
  w.box = lift(['reconcileSessionRegistryPass', 'probeSessionEnded', 'sawTmuxServer', 'tmuxServerRuns', 'reconcileProjectsPass'], {
    // lost-restore's loss watch rides the same pass; these tests judge rows only.
    watchServerLoss: async () => {},
    currentBootId: () => null,   // a lost mark says its boot (lostBoot): no boot id here
    run: (...a) => w.run(...a),
    sessreg, tmuxSockLib, fs, path,
    projectsLib: projects,
    CGROUP_PROC: NO_PROC,
    TMUX_SOCKET: '',
    listProjects: listProjects || (() => [copy()]),
    runtimeLib: { assignGen: () => null },
    currentRuntime: () => null,
    loadRegistry: () => JSON.parse(JSON.stringify(reg)),
    saveRegistry: (s) => { reg = JSON.parse(JSON.stringify(s)); },
    readSessionState: () => null,
    rememberBorn: () => {},
    underRestart: () => false,
    registryAbsence: absenceLedger(WINDOW_MS),
    recentEnds: sessreg.endMemory(),   // the daemon's memory of proved ends: its own per daemon
    // reconcileProjectsPass's world: the session list is the listing's names.
    listSessions: async () => (w.server ? [...w.sessions.keys()].map((name) => ({ name, claudeSessionId: null })) : null),
    withRestartingPresent: (rows) => rows,
    loadProject: () => copy(),
    detectManifest: (p) => p,
    updateProject: (id, mutate) => { const p = copy(); mutate(p); w.project = p; return p; },
    projectAbsence: absenceLedger(WINDOW_MS),
    ABSENT_CONFIRM_MS: WINDOW_MS,
    log: (l) => w.logs.push(l),
    Date: { now: () => w.clock },
    // The soft budgets' looks start at the end of every pass, on its listing
    // (G5 step 3): a stub here, so the call itself is part of what runs.
    checkBudgets: (live) => { w.budgetLooks.push(live); },
  }, PRELUDE);
  w.budgetLooks = [];
  w.pass = () => w.box.reconcileSessionRegistryPass();
  w.projectsPass = () => w.box.reconcileProjectsPass();
  /** The 11-29 shape: the lead and its member live in X; the server dies; a NEW one answers with a session of its own. */
  w.loseToNewServer = async () => {
    w.server = { pid: 4100, start: 1_795_990_000 };
    w.sessions = new Map([[LEAD, 1_795_990_001], [MEMBER, 1_795_990_002]]);
    await w.pass();
    w.server = { pid: 5200, start: 1_796_000_100 };
    w.sessions = new Map([['other', 1_796_000_100]]);
    w.clock += 1000;
    await w.pass();
    w.clock += WINDOW_MS + 1000;
    await w.pass();
    assert.ok(sessreg.isLost(w.reg()[LEAD]) && sessreg.isLost(w.reg()[MEMBER]), 'both are marked lost');
  };
  return w;
}

test('a lead lost with its server: held for the week, and after it — never archived on the word of a server it never lived in', async () => {
  const w = world();
  await w.loseToNewServer();

  const ledger = absenceLedger(WINDOW_MS);
  const live = [{ name: 'other' }];
  const project = projectRecord();
  const plan = projects.reconcilePlan(project, live);
  const confirm = () => projects.confirmPlan(project, plan, {
    ledger, now: w.clock, windowMs: WINDOW_MS, probe: (n) => w.box.probeSessionEnded(n),
  });
  await confirm();                      // 'new'
  w.clock += WINDOW_MS + 1000;
  const held = await confirm();         // 'due', probed: held for restore
  assert.strictEqual(held.endProject, false, 'held while the row is lost');

  // A week goes by; nobody restored it. Its project is still open: the row stays.
  w.clock += 7 * DAY_MS;
  await w.pass();
  assert.ok(sessreg.isLost(w.reg()[LEAD]), 'the lost lead row is kept past the week: an open project counts it');
  assert.ok(sessreg.isLost(w.reg()[MEMBER]), 'and so is its member\'s');
  assert.ok(!w.logs.some((l) => /never came back/.test(l)), w.logs.join('\n'));

  w.clock += 60_000;
  const later = await confirm();        // the next projects pass
  assert.strictEqual(later.endProject, false,
    'not archived (terminal) because a server the lead never lived in said "can\'t find session"');
  assert.deepStrictEqual(later.drop, []);
});

test('the real projects reconcile over the week: nothing says "the lead session is gone", the project stays active with its member', async () => {
  const w = world();
  await w.loseToNewServer();
  await w.projectsPass();               // 'new'
  w.clock += WINDOW_MS + 1000;
  await w.projectsPass();               // 'due': held
  for (const day of [1, 3, 6, 7, 8, 30]) {
    w.clock = 1_796_000_000_000 + day * DAY_MS + 10 * WINDOW_MS;
    await w.pass();
    await w.projectsPass();
    await w.projectsPass();
  }
  assert.ok(!w.logs.some((l) => /the lead session is gone|: archived|: dropped|session registry: dropped|never came back/.test(l)),
    w.logs.join('\n'));
  assert.strictEqual(w.project.status, 'active');
  assert.deepStrictEqual(w.project.members.map((m) => m.name), [MEMBER]);
  assert.ok(sessreg.isLost(w.reg()[LEAD]) && sessreg.isLost(w.reg()[MEMBER]), 'both still kept for restore');
  assert.ok(w.logs.some((l) => /project p: the lead \(p-lead\) has been missing .* — kept for restore\) — holding/.test(l)),
    'the hold is said, with the reason');
  // Every pass that had a listing ended by starting the budget looks on it, and nothing said they failed to.
  assert.equal(w.budgetLooks.length, 14, 'one start of the budget looks per pass');
  for (const live of w.budgetLooks) assert.deepEqual(live.map((s) => s.name), ['other']);
  assert.ok(!w.logs.some((l) => /budget/.test(l)), w.logs.join('\n'));
});

test('a lost row no open project counts still goes after 7 days, on its own line; a 6-day one stays', async () => {
  const w = world();
  const now = Math.floor(w.clock / 1000);
  const lost = (name, days) => ({ name, createdAt: 1, claudeSessionId: null, cwd: null, serverPid: 4100, serverStart: 1,
    updatedAt: now - days * 86_400, lostAt: now - days * 86_400, lostServer: { pid: 4100, start: 1 } });
  w.seed({ solo8: lost('solo8', 8), solo6: lost('solo6', 6), [LEAD]: lost(LEAD, 8), [MEMBER]: lost(MEMBER, 8) });
  w.server = { pid: 5200, start: 1_796_000_100 };
  w.sessions = new Map([['other', 1_796_000_100]]);
  await w.pass();
  assert.strictEqual(w.reg().solo8, undefined, 'dropped');
  assert.ok(w.reg().solo6, 'kept');
  assert.ok(w.reg()[LEAD] && w.reg()[MEMBER], 'the open project\'s lead and member are kept');
  assert.strictEqual(w.logs.filter((l) => /never came back/.test(l)).length, 1, w.logs.join('\n'));
  assert.ok(w.logs.some((l) => /solo8 was lost with its tmux server on .* and never came back \(kept 7 days\) — dropped/.test(l)));
});

test('held until a person ends the project: archived, its lost rows go at the next pass', async () => {
  const w = world();
  const now = Math.floor(w.clock / 1000);
  const lost = (name) => ({ name, createdAt: 1, claudeSessionId: null, cwd: null, serverPid: 4100, serverStart: 1,
    updatedAt: now - 9 * 86_400, lostAt: now - 9 * 86_400, lostServer: { pid: 4100, start: 1 } });
  w.seed({ [LEAD]: lost(LEAD), [MEMBER]: lost(MEMBER) });
  w.server = { pid: 5200, start: 1_796_000_100 };
  w.sessions = new Map([['other', 1_796_000_100]]);
  await w.pass();
  assert.ok(w.reg()[LEAD] && w.reg()[MEMBER], 'held while the project is open');
  w.project.status = 'archived';      // a person ended it
  await w.pass();
  assert.strictEqual(w.reg()[LEAD], undefined);
  assert.strictEqual(w.reg()[MEMBER], undefined);
  assert.strictEqual(w.logs.filter((l) => /never came back/.test(l)).length, 2, w.logs.join('\n'));
});

test('the projects cannot be read: no lost row expires that pass, and the pass still writes', async () => {
  const w = world({ listProjects: () => { throw new Error('EIO'); } });
  const now = Math.floor(w.clock / 1000);
  w.seed({ solo8: { name: 'solo8', createdAt: 1, claudeSessionId: null, cwd: null, serverPid: 4100, serverStart: 1,
    updatedAt: now - 8 * 86_400, lostAt: now - 8 * 86_400, lostServer: { pid: 4100, start: 1 } } });
  w.server = { pid: 5200, start: 1_796_000_100 };
  w.sessions = new Map([['other', 1_796_000_100]]);
  await w.pass();
  assert.ok(w.reg().solo8, 'kept: who counts it could not be read');
  assert.ok(w.reg().other, 'the live session is still recorded');
});
