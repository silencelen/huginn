'use strict';

// A PROJECT MEMBER ASKED TO WRAP UP LEAVES THE ROSTER WHEN ITS SESSION DOES.
//
// Three members were asked to wrap up (`DELETE …/members/:role?end=1`) five
// seconds apart; their sessions exited about a minute later, and their rows
// stayed on the roster, reading "ended", for about three minutes more: the
// reconcile drops a missing member only after the absence window (55 s) and on
// its own clock. A tap on one of those rows opened a session that no longer
// existed. A member that was ASKED to end has nothing left to wait for once its
// session is gone; a member that was not asked keeps the whole window, because
// a session that vanishes for a moment (a restart, a resume) must never cost
// its place.
//
// Real daemon, scratch tmux socket, stand-in `claude` panes. The absence window
// is left at its default, so "within 5 s" can only come from the asked-to-end
// path.

const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');

require('./no-owner-contact'); // before any daemon is spawned
require('./tmux-cleanup');

// PORT ALLOCATION — see the table in routes-lifecycle.test.js; this file owns
// 16920 + pid%10 -> 16920-16929.
let PORT = 16920 + (process.pid % 10);
let BASE = `http://127.0.0.1:${PORT}`;
const { freePortInBlock, ownDaemon } = require('./daemon-port');   // the start moves PORT to a free port of its block
require('./retry-fetch');
const PFX = `endrow-${process.pid}`;
const TMUX_SOCK = `huginn-endrow-${process.pid}`;

const FAKE = path.join(__dirname, 'fixtures', 'fake-claude.js');
const typing = require('../lib/typing');

let tmp, stateDir, dataDir, token, daemon;
const madeSessions = new Set();
const wait = (ms) => new Promise((r) => setTimeout(r, ms));

function sh(cmd, args) {
  if (cmd === 'tmux') args = ['-L', TMUX_SOCK, ...args];
  return execFileSync(cmd, args, { encoding: 'utf8' });
}
function capture(name) {
  try { return sh('tmux', ['capture-pane', '-p', '-t', `=${name}:`]); } catch { return ''; }
}
function tmuxHas(name) {
  try { sh('tmux', ['has-session', '-t', `=${name}`]); return true; } catch { return false; }
}
function killPane(name) {
  try { sh('tmux', ['kill-session', '-t', `=${name}`]); } catch { /* gone */ }
}

async function api(pathname, init = {}) {
  const res = await fetch(BASE + pathname, {
    ...init,
    headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json', ...(init.headers || {}) },
  });
  let body = null;
  try { body = await res.json(); } catch { /* no body */ }
  return { status: res.status, body };
}

/** A stand-in `claude` at its composer. */
async function startPane(suffix) {
  const name = `${PFX}-${suffix}`;
  madeSessions.add(name);
  const out = path.join(tmp, `${name}.submitted`);
  sh('tmux', ['new-session', '-d', '-s', name, '-c', tmp, '-x', '100', '-y', '30',
    `env HG_FAKE_CLAUDE_OUT=${out} HG_FAKE_CLAUDE_TRUST=0 HG_FAKE_CLAUDE_BOOT_MS=300 `
    + `HG_FAKE_CLAUDE_BANNER_MS=150 ${process.execPath} ${FAKE}`]);
  for (let i = 0; i < 80; i++) {
    if (typing.composerText(capture(name).replace(/\n$/, '').split('\n')) !== null) break;
    await wait(100);
  }
  return name;
}

/** A project record written straight into the store; every row has a conversation id. */
function seedProject(slug, leadName, members) {
  const id = crypto.randomUUID();
  const now = Math.floor(Date.now() / 1000);
  const project = {
    id,
    name: `Seeded ${slug}`,
    slug,
    kind: 'infra',
    status: 'active',
    brief: 'a seeded record',
    cwd: tmp,
    lead: {
      role: 'lead', name: leadName, claudeName: `${slug}/lead`,
      sessionId: crypto.randomUUID(), spawnedAt: now, endedAt: null,
    },
    members: members.map(({ role, name }) => ({
      role, name, claudeName: `${slug}/${role}`,
      sessionId: crypto.randomUUID(), cwd: tmp, model: null, effort: null, mode: null,
      firstPrompt: null, spawnedAt: now, endedAt: null,
    })),
    manifest: {
      tag: 'seeded', rev: 1, receivedAt: now, type: 'cluster', scope: '',
      summary: null, sessions: [], untaggedSeen: false, spawnedRev: 1,
    },
    endedReason: null, endedAt: null, createdAt: now, updatedAt: now, rev: 1,
  };
  fs.mkdirSync(path.join(dataDir, 'projects'), { recursive: true });
  fs.writeFileSync(path.join(dataDir, 'projects', `${id}.json`), JSON.stringify(project));
  return project;
}

function record(id) {
  return JSON.parse(fs.readFileSync(path.join(dataDir, 'projects', `${id}.json`), 'utf8'));
}

async function askToEnd(id, role) {
  const r = await api(`/v1/projects/${id}/members/${role}?end=1`, { method: 'DELETE', body: '{}' });
  assert.strictEqual(r.status, 200, `wrap-up of ${role}: ${JSON.stringify(r.body)}`);
}

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-endrow-'));
  stateDir = path.join(tmp, 'state');
  dataDir = path.join(tmp, 'data');
  fs.mkdirSync(stateDir);
  fs.mkdirSync(dataDir);
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  const logFd = fs.openSync(path.join(tmp, 'daemon.log'), 'a');
  PORT = await freePortInBlock(16920, PORT, 10);   // another run of this file may hold the block's pick
  BASE = `http://127.0.0.1:${PORT}`;
  const saidFrom = fs.fstatSync(logFd).size;   // this daemon's lines start here in its log
  daemon = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
    env: {
      ...process.env,
      HUGINN_APPD_PORT: String(PORT),
      HUGINN_APPD_BIND: '127.0.0.1',
      HUGINN_APPD_CLAUDE_DIR: path.join(tmp, 'claude'),
      HUGINN_USAGE_CCUSAGE: '0',
      HUGINN_APPD_DATA: dataDir,
      HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
      HUGINN_APPD_STATE_DIR: stateDir,
      HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
      HUGINN_APPD_WORKDIR: tmp,
      HUGINN_APPD_STARTUP_GRACE_MS: '0',
    },
    stdio: ['ignore', logFd, logFd],
  });
  daemon.on('error', (e) => { throw e; });
  for (let i = 0; i < 300; i++) {
    try { if ((await api('/v1/ping')).status === 200) break; } catch { /* not up */ }
    await wait(100);
  }
  await ownDaemon(daemon, () => fs.readFileSync(path.join(tmp, 'daemon.log')).subarray(saidFrom).toString(), PORT);   // what answered is this daemon, or the error says what it printed
  const own = await api('/v1/projects');
  if (own.status === 401) throw new Error(`port ${PORT} is held by another huginn-appd`);
});

function reap(child, ms = 10_000) {
  if (child.exitCode !== null || child.signalCode) return Promise.resolve();
  return new Promise((resolve) => {
    const hard = setTimeout(() => { try { child.kill('SIGKILL'); } catch { /* gone */ } }, 3_000);
    const giveUp = setTimeout(resolve, ms);
    const done = () => { clearTimeout(hard); clearTimeout(giveUp); resolve(); };
    child.once('exit', done);
    try { child.kill('SIGTERM'); } catch { done(); }
  });
}

after(async () => {
  for (const name of madeSessions) killPane(name);
  try { sh('tmux', ['kill-server']); } catch { /* no server */ }
  if (daemon) await reap(daemon);
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('three members asked to wrap up leave within 5 s of their sessions; the lead and an unasked member stay', async () => {
  const lead = await startPane('lead');
  const names = {};
  for (const role of ['alpha', 'bravo', 'charlie', 'delta']) names[role] = await startPane(role);
  const seeded = seedProject('endrow', lead, Object.entries(names).map(([role, name]) => ({ role, name })));
  const id = seeded.id;
  const conv = Object.fromEntries(seeded.members.map((m) => [m.role, m.sessionId]));

  // Within 10 s of each other, as on the night.
  for (const role of ['alpha', 'bravo', 'charlie']) await askToEnd(id, role);
  for (const role of ['alpha', 'bravo', 'charlie']) {
    assert.ok(record(id).members.find((m) => m.role === role).endedAt, `${role} is stamped ended`);
  }

  // Their sessions exit. So does delta's, which nobody asked to end: a session
  // that vanishes for a moment, as a restart or a resume makes it.
  const t0 = Date.now();
  for (const role of ['alpha', 'bravo', 'charlie', 'delta']) killPane(names[role]);

  let left = null;
  while (Date.now() - t0 < 9_000) {
    const roles = record(id).members.map((m) => m.role);
    if (!roles.includes('alpha') && !roles.includes('bravo') && !roles.includes('charlie')) { left = Date.now() - t0; break; }
    await wait(200);
  }
  assert.ok(left !== null, `the ended rows are still on the roster 9 s after their sessions exited: ${record(id).members.map((m) => m.role)}`);
  assert.ok(left <= 5_000, `the ended rows left ${left} ms after their sessions exited (want <= 5000)`);

  const rec = record(id);
  for (const role of ['alpha', 'bravo', 'charlie']) {
    const row = (rec.formerMembers || []).find((m) => m.role === role);
    assert.ok(row, `${role} is kept in formerMembers`);
    assert.strictEqual(row.reason, 'ended', `${role} left as ended`);
    assert.strictEqual(row.sessionId, conv[role], `${role} keeps its conversation id`);
    assert.ok(row.droppedAt > 0, `${role} has droppedAt`);
  }
  assert.strictEqual(rec.status, 'active', 'the project is untouched');
  assert.strictEqual(rec.lead.name, lead, 'the lead is untouched');
  assert.strictEqual(rec.lead.sessionId, seeded.lead.sessionId, 'the lead keeps its conversation id');
  assert.ok(tmuxHas(lead), 'the lead session still runs');

  // delta was NOT asked: it keeps the absence window, however many passes the
  // ended rows set off.
  const deltaRow = () => record(id).members.find((m) => m.role === 'delta');
  await wait(Math.max(0, 5_500 - (Date.now() - t0)));
  assert.ok(deltaRow(), 'an unasked member whose session vanished is not dropped early');
  assert.ok(!deltaRow().endedAt, 'and it is not stamped ended');
  assert.ok(!(record(id).formerMembers || []).some((m) => m.role === 'delta'), 'nor written to formerMembers');
  // Its session comes back (the restart finishes): still a member, never dropped.
  await startPane('delta');
  await wait(2_500);
  assert.ok(deltaRow(), 'the member whose session came back is still on the roster');
  assert.ok(!(record(id).formerMembers || []).some((m) => m.role === 'delta'), 'and was never dropped');
});

test('a member asked to wrap up whose session is still running stays on the roster, winding down', async () => {
  const lead = await startPane('lead2');
  const winding = await startPane('winding');
  const seeded = seedProject('endrow2', lead, [{ role: 'echo', name: winding }]);
  await askToEnd(seeded.id, 'echo');
  await wait(4_000);
  if (!tmuxHas(winding)) return; // the daemon's own wind-down ended it: nothing to hold
  const row = record(seeded.id).members.find((m) => m.role === 'echo');
  assert.ok(row, 'a winding-down member keeps its row while its session runs');
  assert.ok(row.endedAt, 'stamped ended');
  const live = await api(`/v1/projects/${seeded.id}`);
  assert.strictEqual(live.status, 200);
  const shown = JSON.stringify(live.body);
  assert.ok(shown.includes(winding), 'the live view still lists it');
});
