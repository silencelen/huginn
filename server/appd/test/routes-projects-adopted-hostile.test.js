'use strict';
// HOSTILE CHECK of "a proposal never spawns a duplicate of a running member" —
// the daemon half (the pure half is projects-duplicates-hostile.test.js).
//
// Races and leftovers around the adoption that ends a draft: a member adopted
// while a roster change waits, two adoptions at once, a member that dies before
// or while a change waits, and the lock-screen Spawn left behind by a discard.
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
// 15600 + pid%25 -> 15600-15624.
let PORT = 15600 + (process.pid % 25);
let BASE = `http://127.0.0.1:${PORT}`;
const { freePortInBlock, ownDaemon } = require('./daemon-port');   // the start moves PORT to a free port of its block
require('./retry-fetch');
const { stopDaemon } = require('./stop-daemon');

const TMUX_SOCK = `huginn-padopth-${process.pid}`;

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

function beatLeads() {
  for (const [name, st] of leads) writeState(name, 'idle', { ...st, ts: now() });
}

function tagOf(id) {
  const persona = readOr(path.join(dataDir, 'projects', 'render', `${id}.lead.md`));
  const m = /THIS PROJECT'S TAG: (\S+)/.exec(persona);
  return m ? m[1] : null;
}
function storedProject(id) {
  return JSON.parse(readOr(path.join(dataDir, 'projects', `${id}.json`), '{}'));
}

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

/** Until the member of `role` is off the live roster (dropped, or `endedAt`), or the time is up (then false). */
async function memberEnded(id, role, ms = 30_000) {
  const until = Date.now() + ms;
  for (;;) {
    await api(`/v1/projects/${id}`);
    const m = (storedProject(id).members || []).find((x) => x.role === role);
    if (!m || m.endedAt) return true;
    if (Date.now() > until) return false;
    await wait(300);
  }
}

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

async function adopt(project, name, role) {
  const r = await post(`/v1/projects/${project.id}/members`, { name, role });
  assert.equal(201, r.status, JSON.stringify(r.body));
  return r.body;
}

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-padopth-'));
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
  PORT = await freePortInBlock(15600, PORT, 25);   // another run of this file may hold the block's pick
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
      // A member whose session dies is dropped within seconds, not a minute.
      HUGINN_APPD_RECONCILE_MS: '1500',
      HUGINN_APPD_ABSENT_CONFIRM_MS: '2000',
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

test('REDRAW AT ADOPT: a member adopted while a roster change waits is not made a removal on that card', async () => {
  const p = await createProject('Wait Four', 'A merger, then a shipper.');
  runningSession('wf-a');
  await adopt(p, 'wf-a', 'merge');
  leadWrites(p, [S('merge', 'keep merging'), S('ship', 'finish the packaging')], 'add a shipper');
  await projectUntil(p.id, (x) => !!(x.row.pendingChange && x.row.pendingChange.added.length));
  // The person adopts another running lane while that card waits. The lead's
  // block was written before it existed and never said to end it.
  runningSession('wf-helper');
  await adopt(p, 'wf-helper', 'helper');
  const pc = (await detail(p.id)).row.pendingChange;
  const removed = (pc.removed || []).map((r) => r.role);
  const ap = await post(`/v1/projects/${p.id}/approve-change`, { rev: pc.rev, token: pc.token });
  for (const s of (ap.body && ap.body.spawned) || []) madeSessions.add(s.name);
  const helper = (storedProject(p.id).members || []).find((m) => m.role === 'helper');
  assert.deepEqual({ removed, helperAskedToEnd: !!(helper && helper.endedAt) }, { removed: [], helperAskedToEnd: false },
    `the card redrawn at the adoption lists the newcomer as a removal; approving it (${ap.status}) winds the newcomer down`);
});

let twin = null;
let twinRev = null;

test('GUARD: two adoptions at once into a proposed project tell the lead once and spawn nothing', async () => {
  twin = await createProject('Twin Five', 'One builder.');
  leadWrites(twin, [S('builder', 'build the vault')], 'one builder');
  const b = await projectUntil(twin.id, (x) => x.project.status === 'proposed');
  twinRev = b.project.manifest.rev;
  runningSession('tf-a');
  runningSession('tf-b');
  const [a1, a2] = await Promise.all([
    post(`/v1/projects/${twin.id}/members`, { name: 'tf-a', role: 'one' }),
    post(`/v1/projects/${twin.id}/members`, { name: 'tf-b', role: 'two' }),
  ]);
  assert.deepEqual([a1.status, a2.status], [201, 201], JSON.stringify([a1.body, a2.body]));
  await fileUntil(outFor(twin.lead.name), /discarded/);
  await wait(2500);
  const told = (readOr(outFor(twin.lead.name)).match(/was discarded/g) || []).length;
  assert.equal(told, 1, 'the lead is told exactly once');
  assert.equal(storedProject(twin.id).status, 'active');
  assert.ok(!liveNames().includes('twin-five-builder'), 'the discarded proposal was spawned');
});

test('STALE LOCK-SCREEN SPAWN after the discard: a 409 that says why, and still no session', async () => {
  // The proposal notification drawn at rev `twinRev` is still on the lock screen.
  const sp = await post(`/v1/projects/${twin.id}/spawn`, { approve: true, manifestRev: twinRev });
  assert.equal(409, sp.status, JSON.stringify(sp.body));
  await wait(300);
  assert.ok(!liveNames().includes('twin-five-builder'), 'the stale notification spawned');
  assert.match(String(sp.body && sp.body.error), /member|running|discarded|joined/,
    `the person reads only: ${JSON.stringify(sp.body && sp.body.error)}`);
});

test('GUARD: an adopted member that died before the lead\'s block does not block its replacement', async () => {
  const p = await createProject('Dead Seven', 'A merger that died.');
  runningSession('ds-lane');
  await adopt(p, 'ds-lane', 'merge');
  sh('tmux', ['kill-session', '-t', '=ds-lane']);
  assert.ok(await memberEnded(p.id, 'merge'), 'the dead member was never dropped from the roster');
  leadWrites(p, [S('merge', 'take over the merges'), S('docs', 'write the docs')], 'replace the merger');
  const b = await projectUntil(p.id, (x) => !!(x.row.pendingChange && x.row.pendingChange.added.length));
  const pc = b.row.pendingChange;
  assert.deepEqual(pc.added.map((a) => a.role).sort(), ['docs', 'merge']);
  assert.deepEqual(pc.duplicates || [], []);
  const ap = await post(`/v1/projects/${p.id}/approve-change`, { rev: pc.rev, token: pc.token });
  assert.equal(200, ap.status, JSON.stringify(ap.body));
  for (const s of ap.body.spawned || []) madeSessions.add(s.name);
  assert.deepEqual(ap.body.spawned.map((s) => s.role).sort(), ['docs', 'merge']);
});

test('A MEMBER ENDING WHILE A CHANGE WAITS: the card stops refusing its replacement as a duplicate', async () => {
  const p = await createProject('End Six', 'A tester and a writer.');
  runningSession('es-lane');
  await adopt(p, 'es-lane', 'qa');
  leadWrites(p, [S('qa', 'keep testing'), S('es-lane', 'continue the lane'), S('docs', 'write the docs')], 'a writer');
  const drawn = (await projectUntil(p.id, (x) => !!(x.row.pendingChange && (x.row.pendingChange.duplicates || []).length))).row.pendingChange;
  assert.deepEqual(drawn.duplicates.map((d) => d.role), ['es-lane']);
  sh('tmux', ['kill-session', '-t', '=es-lane']);
  assert.ok(await memberEnded(p.id, 'qa'), 'the dead member was never dropped from the roster');
  const pc = (await detail(p.id)).row.pendingChange;
  const stale = (pc && pc.duplicates || []).filter((d) => d.name === 'es-lane');
  const ap = pc ? await post(`/v1/projects/${p.id}/approve-change`, { rev: pc.rev, token: pc.token }) : null;
  for (const s of (ap && ap.body && ap.body.spawned) || []) madeSessions.add(s.name);
  assert.deepEqual(stale, [],
    `es-lane has ended, yet the card still refuses its role as "already running"; approving (${ap && ap.status}) spawned `
    + `${JSON.stringify(((ap && ap.body && ap.body.spawned) || []).map((s) => s.role))} and the lead's es-lane role is never offered again`);
});
