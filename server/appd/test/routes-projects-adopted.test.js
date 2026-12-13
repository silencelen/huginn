'use strict';
// A LEAD'S PROPOSAL NEVER SPAWNS A DUPLICATE OF A MEMBER ALREADY RUNNING — the
// daemon half (the pure half is projects-duplicates.test.js).
//
// The reported sequence: a project is created, three RUNNING sessions are
// adopted into it as members, and the lead — told the roster is complete —
// still writes a tagged block whose roles are named after those sessions. The
// project was still `drafting`, so the block was read as a FIRST SPAWN and the
// card's Spawn made three new sessions duplicating lanes that were members.
//
// THE PROMISES UNDER TEST:
//   * adopting a member into a drafting or proposed project makes it `active`;
//     a later block is a ROSTER CHANGE against the running members, never a
//     first spawn, and a first-spawn proposal pending at that moment is
//     discarded with the reason told to the lead
//   * a proposed role that names a running member is refused for that role
//     and the change says which member it duplicates; a new role beside it
//     still spawns; when every role clashes there is nothing to approve
//   * a project nobody was adopted into spawns its first proposal as before
//   * a card drawn before an adoption cannot spawn after it
//
// SAFETY: no real `claude` — test/fixtures/fake-claude.js is shadowed onto the
// daemon's PATH. Every tmux session lives on a PRIVATE `-L` socket and is killed
// in after(). State, data and the claude dir are scratch directories.

require('./no-owner-contact'); // before any daemon is spawned
require('./tmux-cleanup');

const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');

// PORT ALLOCATION — see the table in routes-lifecycle.test.js; this file owns
// 15400 + pid%25 -> 15400-15424.
let PORT = 15400 + (process.pid % 25);
let BASE = `http://127.0.0.1:${PORT}`;
const { freePortInBlock, ownDaemon } = require('./daemon-port');   // the start moves PORT to a free port of its block
require('./retry-fetch');
const { stopDaemon } = require('./stop-daemon');

const TMUX_SOCK = `huginn-padopt-${process.pid}`;

let tmp, stateDir, dataDir, home, claudeDir, token, daemon, binDir, cwd, projectsHome;
const madeSessions = new Set();
/** lead tmux name -> {sessionId, transcript}: what the heartbeat stamps idle. */
const leads = new Map();
let heartbeat = null;

function sh(cmd, args) {
  if (cmd === 'tmux') args = ['-L', TMUX_SOCK, ...args];
  return execFileSync(cmd, args, { encoding: 'utf8' });
}
function liveNames() {
  try { return sh('tmux', ['ls', '-F', '#S']).split('\n').filter(Boolean); } catch { return []; }
}
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
const now = () => Math.floor(Date.now() / 1000);
const outFor = (name) => path.join(tmp, `${name}.submitted`);
const readOr = (f, fallback = '') => { try { return fs.readFileSync(f, 'utf8'); } catch { return fallback; } };

async function api(pathname, init = {}) {
  const res = await fetch(BASE + pathname, {
    ...init,
    headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json', ...(init.headers || {}) },
  });
  let body = null;
  try { body = await res.json(); } catch { /* no body */ }
  return { status: res.status, body };
}
const post = (pathname, body) => api(pathname, { method: 'POST', body: JSON.stringify(body) });

function writeState(name, state, { sessionId, transcript = null, dir = cwd, ts = now() } = {}) {
  fs.writeFileSync(path.join(stateDir, name), JSON.stringify({ state, sessionId, transcript, cwd: dir, ts }));
}

function writeTranscript(id, text) {
  const dir = path.join(tmp, 'transcripts');
  fs.mkdirSync(dir, { recursive: true });
  const file = path.join(dir, `${id}.jsonl`);
  const stamp = new Date().toISOString();
  fs.writeFileSync(file, [
    JSON.stringify({ type: 'user', message: { content: 'go on' }, origin: { kind: 'human' }, promptSource: 'typed', timestamp: stamp, cwd }),
    JSON.stringify({ type: 'assistant', message: { model: 'claude-opus-4-5', content: [{ type: 'text', text }] }, timestamp: stamp, cwd }),
  ].join('\n') + '\n');
  return file;
}

/** A lead's turn stands in for its title hook: idle, re-stamped every 400 ms. */
function beatLeads() {
  for (const [name, st] of leads) writeState(name, 'idle', { ...st, ts: now() });
}

/** The tag, from the ONE place it is allowed to be: the lead's persona. */
function tagOf(id) {
  const persona = readOr(path.join(dataDir, 'projects', 'render', `${id}.lead.md`));
  const m = /THIS PROJECT'S TAG: (\S+)/.exec(persona);
  return m ? m[1] : null;
}
function storedProject(id) {
  return JSON.parse(readOr(path.join(dataDir, 'projects', `${id}.json`), '{}'));
}

/** The lead "writes" a tagged block: a fresh transcript, pointed at by its state file. */
function leadWrites(project, sessions, summary) {
  const id = crypto.randomUUID();
  const block = ['```huginn-project ' + tagOf(project.id),
    JSON.stringify({ type: 'software', scope: 'the cluster', summary, sessions }), '```'].join('\n');
  leads.set(project.lead.name, { sessionId: id, transcript: writeTranscript(id, `Here is the roster.\n\n${block}`) });
  beatLeads();
}
const S = (role, firstPrompt) => ({ role, firstPrompt, cwd: null });

async function detail(id) { return (await api(`/v1/projects/${id}`)).body; }

async function projectUntil(id, ok, ms = 15_000) {
  const until = Date.now() + ms;
  for (;;) {
    const r = await api(`/v1/projects/${id}`);
    if (r.status === 200 && r.body && ok(r.body)) return r.body;
    if (Date.now() > until) throw new Error(`project ${id} never reached the wanted state: ${JSON.stringify(r.body && r.body.row)}`);
    await wait(200);
  }
}

async function fileUntil(file, re, ms = 25_000) {
  const until = Date.now() + ms;
  for (;;) {
    const s = readOr(file);
    if (re.test(s) || Date.now() > until) return s;
    await wait(200);
  }
}

/** A running session that is not a project's: what gets adopted. */
function runningSession(name) {
  sh('tmux', ['new-session', '-d', '-s', name, '-c', tmp, 'sleep 600']);
  madeSessions.add(name);
}

async function createProject(name, brief) {
  const r = await post('/v1/projects', { name, kind: 'software', brief, cwd });
  assert.equal(201, r.status, JSON.stringify(r.body));
  madeSessions.add(r.body.lead.name);
  return r.body;
}

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-padopt-'));
  stateDir = path.join(tmp, 'state');
  dataDir = path.join(tmp, 'data');
  home = path.join(tmp, 'home');
  claudeDir = path.join(tmp, 'claude');
  cwd = path.join(tmp, 'trusted');
  projectsHome = path.join(tmp, 'projects');
  for (const d of [stateDir, dataDir, home, claudeDir, cwd, projectsHome]) fs.mkdirSync(d, { recursive: true });
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  fs.writeFileSync(path.join(tmp, 'claude.json'), JSON.stringify({
    oauthAccount: { emailAddress: 'user@example.com' },
    projects: { [cwd]: { hasTrustDialogAccepted: true, allowedTools: [] } },
  }, null, 2));

  binDir = path.join(tmp, 'bin');
  fs.mkdirSync(binDir);
  const fake = path.join(__dirname, 'fixtures', 'fake-claude.js');
  fs.writeFileSync(path.join(binDir, 'claude'),
    '#!/bin/sh\n'
    + 'name=$(tmux display-message -p "#S" 2>/dev/null)\n'
    + `export HG_FAKE_CLAUDE_OUT="${tmp}/$name.submitted"\n`
    + `exec ${process.execPath} ${fake}\n`, { mode: 0o755 });
  process.env.PATH = `${binDir}:${process.env.PATH}`;

  const logFd = fs.openSync(path.join(tmp, 'daemon.log'), 'a');
  PORT = await freePortInBlock(15400, PORT, 25);   // another run of this file may hold the block's pick
  BASE = `http://127.0.0.1:${PORT}`;
  const saidFrom = fs.fstatSync(logFd).size;   // this daemon's lines start here in its log
  daemon = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
    env: {
      ...process.env,
      HOME: home,
      HUGINN_APPD_PORT: String(PORT),
      HUGINN_APPD_BIND: '127.0.0.1',
      HUGINN_USAGE_CCUSAGE: '0',
      HUGINN_APPD_DATA: dataDir,
      HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
      HUGINN_APPD_STATE_DIR: stateDir,
      HUGINN_APPD_CLAUDE_DIR: claudeDir,
      HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
      HUGINN_APPD_WORKDIR: tmp,
      HUGINN_APPD_PROJECTS_DIR: projectsHome,
      HG_FAKE_CLAUDE_BOOT_MS: '900',
      HG_FAKE_CLAUDE_BANNER_MS: '400',
    },
    stdio: ['ignore', logFd, logFd],
  });
  daemon.on('error', (e) => { throw e; });
  for (let i = 0; i < 300; i++) {
    try { if ((await api('/v1/ping')).status === 200) break; } catch { /* not up */ }
    await wait(100);
  }
  await ownDaemon(daemon, () => fs.readFileSync(path.join(tmp, 'daemon.log')).subarray(saidFrom).toString(), PORT);   // what answered is this daemon, or the error says what it printed
  if ((await api('/v1/projects')).status === 401) {
    throw new Error(`port ${PORT} is held by another huginn-appd — it refuses our token. Find it with: ss -ltnp | grep ${PORT}`);
  }
  heartbeat = setInterval(beatLeads, 400);
});

after(async () => {
  if (heartbeat) clearInterval(heartbeat);
  await stopDaemon(daemon);
  for (const name of [...madeSessions, ...liveNames()]) {
    try { sh('tmux', ['kill-session', '-t', `=${name}`]); } catch { /* gone */ }
  }
  try { sh('tmux', ['kill-server']); } catch { /* no server */ }
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

const DUPES = ['adopt-one-appstores', 'adopt-one-appstores2', 'adopt-one-andvari-release'];
let adoptOne = null;

test('adopting into a DRAFTING project makes it active: the roster is no longer a draft', async () => {
  adoptOne = await createProject('Adopt One', 'Three running lanes join this project.');
  for (const n of ['appstores', 'appstores2', 'andvari-release']) runningSession(n);
  for (const [name, role] of [['appstores', 'iphone-merge'], ['appstores2', 'hunt-wording'], ['andvari-release', 'release']]) {
    const r = await post(`/v1/projects/${adoptOne.id}/members`, { name, role });
    assert.equal(201, r.status, JSON.stringify(r.body));
  }
  assert.equal(storedProject(adoptOne.id).status, 'active');
});

test('the reported block: no first-spawn card, no spawn; a roster change whose clashing roles are refused', async () => {
  leadWrites(adoptOne, [
    S('appstores', 'Keep merging the iPhone lane'),
    S('appstores2', 'Hunt the wording'),
    S('andvari-release', 'Cut the release'),
  ], 'the release cluster');
  const b = await projectUntil(adoptOne.id, (x) => x.row.pendingChange != null || x.project.status === 'proposed');
  assert.equal(b.project.status, 'active', 'never read as a first spawn');
  const pc = b.row.pendingChange;
  assert.deepEqual(pc.added, []);
  assert.deepEqual(pc.removed, [], 'the adopted members are not asked to wrap up either');
  assert.deepEqual(pc.duplicates.map((d) => [d.role, d.name]),
    [['appstores', 'appstores'], ['appstores2', 'appstores2'], ['andvari-release', 'andvari-release']]);
  for (const d of pc.duplicates) assert.match(d.reason, new RegExp(d.name));
  assert.ok(pc.problem, 'nothing to approve, and the change says so');

  const sp = await post(`/v1/projects/${adoptOne.id}/spawn`, { approve: true, manifestRev: Number(b.project.manifest.rev) || 0 });
  assert.equal(409, sp.status, JSON.stringify(sp.body));
  const ap = await post(`/v1/projects/${adoptOne.id}/approve-change`, { rev: pc.rev, token: pc.token });
  assert.equal(409, ap.status, JSON.stringify(ap.body));
  await wait(500);
  for (const n of DUPES) assert.ok(!liveNames().includes(n), `${n} was spawned`);
  assert.equal(storedProject(adoptOne.id).members.filter((m) => !m.endedAt).length, 3);
});

test('a genuinely new role beside clashing ones is the only one spawned', async () => {
  leadWrites(adoptOne, [
    S('appstores', 'Keep merging the iPhone lane'),
    S('appstores2', 'Hunt the wording'),
    S('andvari-release', 'Cut the release'),
    S('docs', 'Write the user guide for the vault'),
  ], 'plus a writer');
  const b = await projectUntil(adoptOne.id, (x) => !!(x.row.pendingChange && x.row.pendingChange.added.length));
  const pc = b.row.pendingChange;
  assert.deepEqual(pc.added.map((a) => a.role), ['docs']);
  assert.deepEqual(pc.duplicates.map((d) => d.role), ['appstores', 'appstores2', 'andvari-release']);
  assert.deepEqual(pc.removed, []);
  assert.equal(pc.problem, null);
  const ap = await post(`/v1/projects/${adoptOne.id}/approve-change`, { rev: pc.rev, token: pc.token });
  assert.equal(200, ap.status, JSON.stringify(ap.body));
  for (const s of ap.body.spawned || []) madeSessions.add(s.name);
  assert.deepEqual(ap.body.spawned.map((s) => s.role), ['docs']);
  assert.ok(liveNames().includes('adopt-one-docs'));
  for (const n of DUPES) assert.ok(!liveNames().includes(n), `${n} was spawned`);
});

test('GUARD (cannot be red first): a project nobody was adopted into spawns its first proposal as before', async () => {
  const p = await createProject('Fresh Two', 'One web session.');
  leadWrites(p, [S('web', 'build the dashboard')], 'one web session');
  const b = await projectUntil(p.id, (x) => x.project.status === 'proposed');
  const r = await post(`/v1/projects/${p.id}/spawn`, { approve: true, manifestRev: b.project.manifest.rev });
  assert.equal(200, r.status, JSON.stringify(r.body));
  for (const s of r.body.spawned || []) madeSessions.add(s.name);
  assert.deepEqual(r.body.spawned.map((s) => s.role), ['web']);
  assert.equal(r.body.project.status, 'active');
});

let stale = null;

test('a first-spawn card drawn BEFORE an adoption cannot spawn after it; the lead is told why', async () => {
  stale = await createProject('Stale Three', 'A builder.');
  leadWrites(stale, [S('builder', 'build the vault')], 'one builder');
  const b = await projectUntil(stale.id, (x) => x.project.status === 'proposed');
  const rev = b.project.manifest.rev;
  runningSession('lane-c');
  const a = await post(`/v1/projects/${stale.id}/members`, { name: 'lane-c', role: 'merge' });
  assert.equal(201, a.status, JSON.stringify(a.body));
  assert.equal(a.body.project.status, 'active');
  const sp = await post(`/v1/projects/${stale.id}/spawn`, { approve: true, manifestRev: rev });
  assert.equal(409, sp.status, JSON.stringify(sp.body));
  await wait(300);
  assert.ok(!liveNames().includes('stale-three-builder'), 'the stale card spawned');
  assert.match(await fileUntil(outFor(stale.lead.name), /discarded/), /discarded/);
  assert.equal((await detail(stale.id)).row.pendingChange, null, 'the discarded block does not come back as a change');
});

test('a roster-change card drawn BEFORE an adoption cannot spawn the role the adoption made a duplicate', async () => {
  leadWrites(stale, [S('merge', 'keep merging'), S('ship', 'finish the shipit work')], 'add a shipper');
  const b = await projectUntil(stale.id, (x) => !!(x.row.pendingChange && x.row.pendingChange.added.length));
  const drawn = b.row.pendingChange;
  assert.deepEqual(drawn.added.map((x) => x.role), ['ship']);
  // A running session NAMED like the role (a description that only mentions a
  // member is a note, never a refusal — see projects-duplicates.test.js).
  runningSession('ship');
  const a = await post(`/v1/projects/${stale.id}/members`, { name: 'ship', role: 'rel' });
  assert.equal(201, a.status, JSON.stringify(a.body));
  const ap = await post(`/v1/projects/${stale.id}/approve-change`, { rev: drawn.rev, token: drawn.token });
  assert.equal(409, ap.status, JSON.stringify(ap.body));
  await wait(300);
  assert.ok(!liveNames().includes('stale-three-ship'), 'the stale card spawned a duplicate of ship');
  const pc = (await detail(stale.id)).row.pendingChange;
  assert.deepEqual(pc.added, []);
  assert.deepEqual(pc.duplicates.map((d) => [d.role, d.name]), [['ship', 'ship']]);
  assert.deepEqual(pc.removed, [], 'the member the refused role names is not a removal');
});
