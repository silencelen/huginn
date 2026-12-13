'use strict';
// A PROJECT MEMBER'S DISPLAY NAME (`label`): text the apps show, never a name.
//
// A member is reached by names fixed at launch: its tmux session
// `<slug>-<role>`, its peer address `<slug>/<role>`, its `claudeName`. The lead
// and the other members use those, so they never change. The label is a
// separate field beside them:
//   * set (trimmed) and cleared ("" or null) by PATCH /v1/projects/<id>/members/<role>
//     {label}, for EVERY member: the lead, one that is not running, one
//     winding down;
//   * carried as `label` (text or null) on every member row the daemon serves:
//     the PATCH answer, the record's members, the live rows, the dashboard;
//   * refused when it is not text, is longer than 40 characters, or holds a
//     control, bidi, zero-width, separator or tag character, and when it comes
//     with a description in the same request;
//   * kept across a daemon restart;
//   * NEVER typed into a session, written into a name, or written to the log.
//
// SAFETY: never touches a real session and never starts a real `claude`. Every
// pane is `sleep` on a PRIVATE tmux socket named for this pid (stopped in
// after() and by tmux-cleanup); state, data and the Claude dir are scratch.

const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');
require('./no-owner-contact');
require('./tmux-cleanup');
require('./retry-fetch');

// This file's port block: 15536 + pid%12 -> 15536-15547 (port-blocks.test.js).
let PORT = 15536 + (process.pid % 12);
let BASE = `http://127.0.0.1:${PORT}`;
const { freePortInBlock, ownDaemon } = require('./daemon-port');   // the start moves PORT to a free port of its block
const TMUX_SOCK = `huginn-plbl-${process.pid}`;
const SLUG = `lbl${process.pid % 100000}`;
const nameOf = (role) => `${SLUG}-${role}`;

let tmp, stateDir, dataDir, claudeDir, token, daemon, projectId;

function tmux(args) {
  return execFileSync('tmux', ['-L', TMUX_SOCK, ...args], { encoding: 'utf8' });
}
function liveNames() {
  try { return tmux(['ls', '-F', '#S']).split('\n').filter(Boolean).sort(); } catch { return []; }
}
const wait = (ms) => new Promise((r) => setTimeout(r, ms));

async function api(pathname, init = {}) {
  const res = await fetch(BASE + pathname, {
    ...init,
    headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json', ...(init.headers || {}) },
  });
  let body = null;
  try { body = await res.json(); } catch { /* no body */ }
  return { status: res.status, body };
}

const patchMember = (role, body) => api(`/v1/projects/${projectId}/members/${role}`, {
  method: 'PATCH', body: JSON.stringify(body),
});
const stored = () => JSON.parse(fs.readFileSync(path.join(dataDir, 'projects', `${projectId}.json`), 'utf8'));
const storedMember = (role) => {
  const p = stored();
  return role === 'lead' ? p.lead : p.members.find((m) => m.role === role);
};

/** The project as GET /v1/projects/<id> answers it: {project, row, live}. */
async function projectNow() {
  const got = await api(`/v1/projects/${projectId}`);
  assert.strictEqual(got.status, 200, JSON.stringify(got.body));
  return got.body;
}

/** One role's `label` in a list of member rows; the row must be there. */
function labelIn(rows, role) {
  const row = (rows || []).find((x) => x.role === role);
  assert.ok(row, `no ${role} row in ${JSON.stringify(rows)}`);
  return row.label;
}

/** Every row carries the field, as text or null. */
function everyRowCarriesLabel(rows, where) {
  assert.ok(Array.isArray(rows) && rows.length > 0, `${where}: no rows`);
  for (const row of rows) {
    assert.ok(Object.prototype.hasOwnProperty.call(row, 'label'), `${where}: ${row.role} has no label field`);
    assert.ok(row.label === null || typeof row.label === 'string', `${where}: ${row.role} label ${row.label}`);
  }
}

/** An inert pane under a member's real session name, and the state file the title hook would write. */
function startPane(role) {
  tmux(['new-session', '-d', '-s', nameOf(role), '-c', tmp, 'sleep 600']);
  fs.writeFileSync(path.join(stateDir, nameOf(role)), JSON.stringify({
    state: 'idle', sessionId: crypto.randomUUID(), transcript: null, cwd: tmp, ts: Date.now(),
  }));
}

/** A record written straight into the store: a lead and three members, nothing spawned. */
function seedProject() {
  const id = crypto.randomUUID();
  const now = Math.floor(Date.now() / 1000);
  const member = (role, extra = {}) => ({
    role, name: nameOf(role), claudeName: `${SLUG}/${role}`, sessionId: null, cwd: tmp,
    model: null, effort: null, mode: null, firstPrompt: `the ${role} task`,
    spawnedAt: now - 3600, endedAt: null, ...extra,
  });
  fs.mkdirSync(path.join(dataDir, 'projects'), { recursive: true });
  fs.writeFileSync(path.join(dataDir, 'projects', `${id}.json`), JSON.stringify({
    id,
    name: 'Label bench',
    slug: SLUG,
    kind: 'hardware',
    status: 'active',
    brief: 'a seeded record; nothing here is spawned',
    cwd: tmp,
    lead: {
      role: 'lead', name: nameOf('lead'), claudeName: `${SLUG}/lead`,
      sessionId: null, spawnedAt: now - 3600, endedAt: null,
    },
    // fw runs; docs is not running; old was asked to wrap up and is winding down.
    members: [member('fw'), member('docs'), member('old', { endedAt: now - 60 })],
    manifest: {
      tag: 'seeded-tag-lbl', rev: 1, receivedAt: now, type: 'cluster', scope: '',
      summary: null, sessions: [], untaggedSeen: false, spawnedRev: 1,
    },
    endedReason: null, endedAt: null, createdAt: now, updatedAt: now, rev: 1,
  }));
  return id;
}

/** Files under `dir` whose bytes hold `text`. */
function filesHolding(dir, text) {
  const out = [];
  const walk = (d) => {
    let names = [];
    try { names = fs.readdirSync(d, { withFileTypes: true }); } catch { return; }
    for (const e of names) {
      const p = path.join(d, e.name);
      if (e.isDirectory()) walk(p);
      else if (e.isFile()) { try { if (fs.readFileSync(p, 'utf8').includes(text)) out.push(p); } catch { /* gone */ } }
    }
  };
  walk(dir);
  return out;
}

async function startDaemon() {
  const logFd = fs.openSync(path.join(tmp, 'daemon.log'), 'a');
  PORT = await freePortInBlock(15536, PORT, 12);   // another run of this file may hold the block's pick
  BASE = `http://127.0.0.1:${PORT}`;
  const saidFrom = fs.fstatSync(logFd).size;   // this daemon's lines start here in its log
  daemon = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
    env: {
      ...process.env,
      HOME: tmp,
      HUGINN_APPD_PORT: String(PORT),
      HUGINN_APPD_BIND: '127.0.0.1',
      HUGINN_USAGE_CCUSAGE: '0',
      HUGINN_APPD_DATA: dataDir,
      HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
      HUGINN_APPD_STATE_DIR: stateDir,
      HUGINN_APPD_CLAUDE_DIR: claudeDir,
      HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
      HUGINN_APPD_WORKDIR: tmp,
    },
    stdio: ['ignore', logFd, logFd],
  });
  fs.closeSync(logFd);
  daemon.on('error', (e) => { throw e; });
  for (let i = 0; i < 300; i++) {
    try { if ((await api('/v1/ping')).status === 200) break; } catch { /* not up */ }
    await wait(100);
  }
  await ownDaemon(daemon, () => fs.readFileSync(path.join(tmp, 'daemon.log')).subarray(saidFrom).toString(), PORT);   // what answered is this daemon, or the error says what it printed
  const own = await api('/v1/projects');
  if (own.status === 401) {
    throw new Error(`port ${PORT} is held by another huginn-appd, probably one leaked by an earlier `
      + `test run: it refuses our token. Find it with: ss -ltnp | grep ${PORT}`);
  }
}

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

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-plbl-'));
  stateDir = path.join(tmp, 'state');
  dataDir = path.join(tmp, 'data');
  claudeDir = path.join(tmp, 'claude');
  for (const d of [stateDir, dataDir, claudeDir]) fs.mkdirSync(d);
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  projectId = seedProject();
  for (const role of ['lead', 'fw', 'old']) startPane(role);
  await startDaemon();
});

after(async () => {
  for (const name of liveNames()) {
    try { tmux(['kill-session', '-t', `=${name}`]); } catch { /* gone */ }
  }
  try { tmux(['kill-server']); } catch { /* no server */ }
  if (daemon) await reap(daemon);
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('a label is set, trimmed, and read back from every member row the daemon serves', async () => {
  const r = await patchMember('fw', { label: '  Firmware bench  ' });
  assert.strictEqual(r.status, 200, JSON.stringify(r.body));
  assert.strictEqual(r.body.ok, true);
  assert.strictEqual(r.body.member.role, 'fw');
  assert.strictEqual(r.body.member.label, 'Firmware bench');
  // The real names are untouched.
  assert.strictEqual(r.body.member.name, nameOf('fw'));
  assert.strictEqual(r.body.member.claudeName, `${SLUG}/fw`);
  assert.strictEqual(labelIn(r.body.project.members, 'fw'), 'Firmware bench');
  assert.strictEqual(labelIn(r.body.project.members, 'docs'), null);
  everyRowCarriesLabel(r.body.project.members, 'answer project.members');
  assert.strictEqual(r.body.project.lead.label, null);
  assert.ok(!('tag' in r.body.project.manifest), 'the answer is still the public projection');

  const rec = storedMember('fw');
  assert.strictEqual(rec.label, 'Firmware bench');
  assert.strictEqual(rec.name, nameOf('fw'));
  assert.strictEqual(rec.claudeName, `${SLUG}/fw`);

  const got = await projectNow();
  assert.strictEqual(labelIn(got.project.members, 'fw'), 'Firmware bench');
  everyRowCarriesLabel(got.project.members, 'project.members');
  assert.strictEqual(labelIn(got.live, 'fw'), 'Firmware bench');
  assert.strictEqual(labelIn(got.live, 'docs'), null);
  assert.strictEqual(labelIn(got.live, 'lead'), null);
  everyRowCarriesLabel(got.live, 'live');

  const dash = await api(`/v1/projects/${projectId}/dashboard`);
  assert.strictEqual(dash.status, 200, JSON.stringify(dash.body));
  assert.strictEqual(labelIn(dash.body.members, 'fw'), 'Firmware bench');
  everyRowCarriesLabel(dash.body.members, 'dashboard');
});

test('an empty, blank or null label clears it, and the field leaves the record', async () => {
  for (const clear of ['', '   ', null]) {
    assert.strictEqual((await patchMember('fw', { label: 'To clear' })).status, 200);
    assert.strictEqual(storedMember('fw').label, 'To clear');
    const r = await patchMember('fw', { label: clear });
    assert.strictEqual(r.status, 200, `${JSON.stringify(clear)}: ${JSON.stringify(r.body)}`);
    assert.strictEqual(r.body.member.label, null);
    assert.ok(!('label' in storedMember('fw')), `${JSON.stringify(clear)}: the field goes from the record`);
    assert.strictEqual(labelIn((await projectNow()).live, 'fw'), null);
  }
});

test('the lead, a member that is not running, and one winding down can each be labelled', async () => {
  assert.ok(!liveNames().includes(nameOf('docs')), 'docs has no session');
  for (const [role, label] of [['lead', 'Coordinator'], ['docs', 'Docs writer'], ['old', 'Old bench']]) {
    const r = await patchMember(role, { label });
    assert.strictEqual(r.status, 200, `${role}: ${JSON.stringify(r.body)}`);
    assert.strictEqual(r.body.member.role, role);
    assert.strictEqual(r.body.member.label, label);
    assert.strictEqual(storedMember(role).label, label);
  }
  const got = await projectNow();
  assert.strictEqual(got.project.lead.label, 'Coordinator');
  assert.strictEqual(labelIn(got.live, 'lead'), 'Coordinator');
  assert.strictEqual(labelIn(got.live, 'docs'), 'Docs writer');
  assert.ok(storedMember('old').endedAt, 'old is still winding down');
  assert.strictEqual(storedMember('lead').name, nameOf('lead'));
});

test('a label is at most 40 characters after trimming; 41 is refused and changes nothing', async () => {
  const forty = 'x'.repeat(40);
  let r = await patchMember('fw', { label: `  ${forty}  ` });
  assert.strictEqual(r.status, 200, JSON.stringify(r.body));
  assert.strictEqual(storedMember('fw').label, forty);
  r = await patchMember('fw', { label: 'y'.repeat(41) });
  assert.strictEqual(r.status, 400, JSON.stringify(r.body));
  assert.match(r.body.error, /40 characters/);
  assert.strictEqual(storedMember('fw').label, forty, 'a refusal leaves the record as it was');
});

test('a label that is not text, or holds a control, bidi, zero-width, separator or tag character, is refused', async () => {
  const kept = storedMember('fw').label;
  for (const bad of [42, 0, true, {}, ['x']]) {
    const r = await patchMember('fw', { label: bad });
    assert.strictEqual(r.status, 400, `${JSON.stringify(bad)}: ${JSON.stringify(r.body)}`);
    assert.match(r.body.error, /label/, JSON.stringify(bad));
  }
  const raw = [0x00, 0x07, 0x09, 0x0a, 0x0d, 0x1b, 0x7f, 0x85, 0x9b, 0x061c, 0x180e, 0x200b, 0x200d,
    0x200e, 0x202a, 0x202e, 0x2066, 0x2069, 0x2028, 0x2029, 0x2060, 0xfeff, 0xe0001, 0xe0041, 0xe007f];
  for (const cp of raw) {
    const r = await patchMember('fw', { label: `ab${String.fromCodePoint(cp)}cd` });
    assert.strictEqual(r.status, 400, `U+${cp.toString(16)}: ${JSON.stringify(r.body)}`);
    assert.match(r.body.error, /character/, `U+${cp.toString(16)}`);
  }
  // At the ends too: trimming does not launder one.
  for (const cp of [0x0a, 0x2028, 0xfeff]) {
    const r = await patchMember('fw', { label: `${String.fromCodePoint(cp)}abc${String.fromCodePoint(cp)}` });
    assert.strictEqual(r.status, 400, `edge U+${cp.toString(16)}: ${JSON.stringify(r.body)}`);
  }
  assert.strictEqual(storedMember('fw').label, kept, 'no refusal changed the record');
});

test('a label and a description in one request are refused, and nothing changes', async () => {
  const before0 = storedMember('fw');
  for (const body of [{ label: 'Both', description: 'a new task' }, { label: null, description: 'a new task' }]) {
    const r = await patchMember('fw', body);
    assert.strictEqual(r.status, 400, `${JSON.stringify(body)}: ${JSON.stringify(r.body)}`);
    assert.strictEqual(r.body.error, 'send a label or a description, not both');
  }
  const after0 = storedMember('fw');
  assert.strictEqual(after0.firstPrompt, before0.firstPrompt);
  assert.strictEqual(after0.label, before0.label);
});

// A GUARD (green before the label existed too): the unknown-role answer is the existing one.
test('an unknown role is the existing 404', async () => {
  const r = await patchMember('ghost', { label: 'Nobody' });
  assert.strictEqual(r.status, 404, JSON.stringify(r.body));
  assert.strictEqual(r.body.error, 'this project has no ghost session');
});

test('a label survives a daemon restart', async () => {
  assert.strictEqual((await patchMember('docs', { label: 'Kept across a restart' })).status, 200);
  await reap(daemon);
  daemon = null;
  await startDaemon();
  const got = await projectNow();
  assert.strictEqual(labelIn(got.project.members, 'docs'), 'Kept across a restart');
  assert.strictEqual(labelIn(got.live, 'docs'), 'Kept across a restart');
});

test('nothing about a label reaches tmux, a session, a name, or the log', async () => {
  const sentinel = `Sentinel${process.pid}Label`;
  const namesBefore = liveNames();
  const r = await patchMember('fw', { label: sentinel });
  assert.strictEqual(r.status, 200, JSON.stringify(r.body));
  await wait(1500);
  const got = await projectNow();
  assert.strictEqual(got.live.find((x) => x.role === 'fw').pendingSends, 0, 'no frame queued for the member');
  for (const row of got.live) {
    assert.ok(!String(row.name).includes(sentinel) && !String(row.claudeName).includes(sentinel), row.role);
  }
  assert.deepStrictEqual(liveNames(), namesBefore, 'no tmux session made or renamed');
  for (const n of liveNames()) {
    assert.ok(!tmux(['capture-pane', '-p', '-t', `=${n}:`]).includes(sentinel), `${n}: the label was typed`);
  }
  const log = fs.readFileSync(path.join(tmp, 'daemon.log'), 'utf8');
  assert.ok(log.includes(` labelled ${nameOf('fw')}`), 'the change is logged');
  assert.ok(!log.includes(sentinel), 'the log line does not carry the text');
  for (const dir of [stateDir, claudeDir]) assert.deepStrictEqual(filesHolding(dir, sentinel), [], dir);

  // The control: this check does see a frame. A re-role (a description) to the same member shows up.
  const task = `Task${process.pid}Control`;
  const rr = await patchMember('fw', { description: task });
  assert.strictEqual(rr.status, 200, JSON.stringify(rr.body));
  let seen = false;
  for (let i = 0; i < 40 && !seen; i++) {
    const row = (await projectNow()).live.find((x) => x.role === 'fw');
    seen = row.pendingSends > 0 || tmux(['capture-pane', '-p', '-t', `=${nameOf('fw')}:`]).includes(task);
    if (!seen) await wait(200);
  }
  assert.ok(seen, 'control: a re-role frame is visible to this check');
});
