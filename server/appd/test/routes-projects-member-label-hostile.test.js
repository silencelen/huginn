'use strict';
// HOSTILE CHECKS on a project member's display name (`label`), beside
// routes-projects-member-label.test.js. Each test tries to break one promise:
//   * the label never reaches a session: no persona, frame, roster, brief or
//     peer-name builder carries it, nothing typed into a pane holds it, and it
//     is never a name (a message addressed to a label is refused);
//   * it is stored and served right: written through for the lead and the
//     members, kept by racing PATCHes, a re-role and a restart, carried by
//     every member row served (the project list's lead row and the former
//     rows too), and never handed to a member re-added under a role that a
//     labelled member left;
//   * the text rules: 40 code points after the trim (an astral character and a
//     combining mark count one each), every character of the repo's
//     raw-character class refused, at the edges too where a trim could launder
//     it, a label that is not text, a body that is not a JSON object.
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
const P = require('../lib/projects');
const reportsLib = require('../lib/projectreports');

// This file's port block: 17460 + pid%12 -> 17460-17471 (port-blocks.test.js).
let PORT = 17460 + (process.pid % 12);
let BASE = `http://127.0.0.1:${PORT}`;
const { freePortInBlock, ownDaemon } = require('./daemon-port');   // the start moves PORT to a free port of its block
const TMUX_SOCK = `huginn-phlb-${process.pid}`;
const SLUG = `hlb${process.pid % 100000}`;
const nameOf = (role) => `${SLUG}-${role}`;
const ch = (cp) => String.fromCodePoint(cp);
const has = (o, k) => !!o && typeof o === 'object' && Object.prototype.hasOwnProperty.call(o, k);

// Every label this file sets holds MARK, so one search finds any copy of one.
const MARK = `Hx${process.pid}q`;
const L = {
  lead: `${MARK} Lead`, fw: `${MARK} Fw`, docs: `${MARK} Docs`, old: `${MARK} Old`, ad: `${MARK} Adopted`,
};
const ADOPTED_NAME = `adopted-lane-${process.pid}`;

// ------------------------------------------------------------ pure checks

function bench(labels = {}) {
  const now = 1_700_000_000;
  const lab = (role) => (labels[role] ? { label: labels[role] } : {});
  const m = (role, extra = {}) => ({
    role, name: `bench-${role}`, claudeName: `bench/${role}`, sessionId: `s-${role}`, cwd: '/tmp/bench',
    model: null, effort: null, mode: null, firstPrompt: `the ${role} task`, spawnedAt: now, endedAt: null,
    ...lab(role), ...extra,
  });
  return {
    id: '00000000-0000-4000-8000-0000000000b1', name: 'Bench', slug: 'bench', kind: 'hardware', status: 'active',
    brief: 'the brief', cwd: '/tmp/bench',
    lead: { role: 'lead', name: 'bench-lead', claudeName: 'bench/lead', sessionId: 's-lead', spawnedAt: now, endedAt: null, ...lab('lead') },
    members: [m('fw'), m('docs'), m('old', { endedAt: now + 5 })],
    manifest: {
      tag: 'bench-tag', rev: 2, receivedAt: now, type: 'cluster', scope: '', summary: null,
      sessions: [{ role: 'fw', description: 'fw work' }, { role: 'docs', description: 'docs work' }],
      untaggedSeen: false, spawnedRev: 2,
    },
    endedReason: null, endedAt: null, createdAt: now, updatedAt: now, rev: 3,
  };
}

test('no persona, frame, roster or peer-name builder carries a label (the lead and every member labelled)', () => {
  const p = bench(L);
  const fw = p.members[0];
  const roster = P.liveRoster(p);
  const builders = {
    leadPersona: () => P.leadPersona(p),
    memberPersona: () => P.memberPersona(p, fw),
    memberPersonaWithRoster: () => P.memberPersona(p, fw, roster),
    rosterFrame: () => P.rosterFrame(p, fw),
    rosterFrameWithRoster: () => P.rosterFrame(p, fw, roster),
    rosterFrameForTheLead: () => P.rosterFrame(p, p.lead, roster),
    peerNames: () => P.peerNames(p, fw),
    peerNamesForTheLead: () => P.peerNames(p, p.lead, roster),
    workingAgreement: () => P.workingAgreement(p.lead),
    briefFrame: () => P.briefFrame(p),
    firstPromptFrame: () => P.firstPromptFrame(p, 'fw', 'start here'),
    spawnedFrame: () => P.spawnedFrame(p, roster.map((m) => m.claudeName)),
    changeAppliedFrame: () => P.changeAppliedFrame(p, { spawned: ['bench/fw'], reroled: ['bench/docs'], ended: ['bench/old'] }),
    reroleFrame: () => P.reroleFrame(p, 'fw', 'a new task'),
    peerMessageFrame: () => P.peerMessageFrame('bench/lead', 'hello', p),
    proposalDiscardedFrame: () => P.proposalDiscardedFrame(2, 'bench/docs'),
    tmuxNameFor: () => P.tmuxNameFor(p.slug, 'fw'),
    claudeNameFor: () => P.claudeNameFor(p.slug, 'fw'),
    launchAddress: () => P.launchAddress(p, fw),
    digestFrame: () => reportsLib.digestFrame(p, [], [], Date.now()),
  };
  const text = {};
  const threw = [];
  for (const [k, fn] of Object.entries(builders)) {
    try {
      const out = fn();
      text[k] = typeof out === 'string' ? out : (JSON.stringify(out) ?? '');
    } catch (e) { threw.push(`${k}: ${e.message}`); }
  }
  assert.ok(Object.keys(text).length >= 12, `too few builders ran; threw: ${threw.join(' | ')}`);
  const leaked = Object.keys(text).filter((k) => text[k].includes(MARK));
  assert.deepStrictEqual(leaked, [], `a label in: ${leaked.map((k) => `${k} -> ${text[k].slice(0, 200)}`).join(' | ')}`);
});

test('memberList hands out the record\'s own lead and member objects; publicProject hands out copies', () => {
  const p = bench({ lead: 'Lead name', fw: 'Fw name' });
  const list = P.memberList(p);
  assert.strictEqual(list[0], p.lead, 'the lead row is not the record\'s object: a write through it is lost');
  assert.strictEqual(list[1], p.members[0], 'a member row is not the record\'s object: a write through it is lost');
  const pub = P.publicProject(p);
  assert.strictEqual(pub.lead.label, 'Lead name');
  assert.strictEqual(pub.members[1].label, null, 'a member with no label is served null');
  assert.ok(!has(p.members[1], 'label'), 'serving wrote the field into the record');
  pub.lead.label = 'edited';
  pub.members[0].label = 'edited';
  assert.strictEqual(p.lead.label, 'Lead name', 'editing the served project edited the record');
  assert.strictEqual(p.members[0].label, 'Fw name', 'editing the served project edited the record');
});

test('the text rules: 40 code points after the trim, every raw-class character refused (edges too), non-text refused', () => {
  const ok = (v) => assert.strictEqual(P.labelProblem(v), null, `refused: ${JSON.stringify(v)}`);
  const bad = (v) => {
    const why = P.labelProblem(v);
    assert.ok(typeof why === 'string' && why.length > 0, `taken: ${JSON.stringify(v)}`);
  };
  const astral = ch(0x1f600);
  ok(astral.repeat(40));
  bad(astral.repeat(41));
  const combining = `e${ch(0x301)}`; // two code points
  ok('a'.repeat(38) + combining);
  bad('a'.repeat(39) + combining);
  ok(`   ${'x'.repeat(40)}   `);
  assert.strictEqual(P.cleanLabel(`   ${'x'.repeat(40)}   `), 'x'.repeat(40));
  bad(` ${'x'.repeat(41)} `);
  // The repo's raw-character class (rawchar-scan.sh), every code point of it,
  // inside, alone, and at each edge (where a trim could launder it).
  const ranges = [[0x00, 0x08], [0x0b, 0x0c], [0x0e, 0x1f], [0x7f, 0x7f], [0x061c, 0x061c], [0x180e, 0x180e],
    [0x200b, 0x200f], [0x2028, 0x202e], [0x2060, 0x2069], [0xfeff, 0xfeff], [0xe0000, 0xe007f]];
  const taken = [];
  for (const [lo, hi] of ranges) {
    for (let c = lo; c <= hi; c++) {
      for (const v of [`a${ch(c)}b`, `${ch(c)}ab`, `ab${ch(c)}`, ch(c)]) if (P.labelProblem(v) === null) taken.push(c.toString(16));
    }
  }
  // A label is one line: tab, line feed, carriage return and NEL too.
  for (const c of [0x09, 0x0a, 0x0d, 0x85]) {
    for (const v of [`a${ch(c)}b`, `${ch(c)}ab`, `ab${ch(c)}`]) if (P.labelProblem(v) === null) taken.push(c.toString(16));
  }
  assert.deepStrictEqual([...new Set(taken)], [], 'raw characters taken');
  for (const v of [5, 0, true, false, {}, { text: 'x' }, [], ['x'], undefined]) bad(v);
  ok(null);
  ok('');
  ok('   ');
  assert.strictEqual(P.cleanLabel(''), null);
  assert.strictEqual(P.cleanLabel('   '), null);
  assert.strictEqual(P.cleanLabel(null), null);
  // A stored value no PATCH could have written reads as no label.
  for (const v of [5, ['x'], { a: 1 }, '', 'x'.repeat(41), `a${ch(0x202e)}b`]) {
    assert.strictEqual(P.labelOf({ label: v }), null, JSON.stringify(v));
  }
});

test('a label never comes back on a member re-added under a role a labelled member left; reopen keeps a member\'s own', () => {
  const now = 1_700_000_100;
  const fresh = (role) => P.memberRow({
    role, name: `bench-${role}`, claudeName: `bench/${role}`, sessionId: `new-${role}`, cwd: '/tmp/bench',
    model: null, effort: null, mode: null, firstPrompt: `the new ${role} task`, spawnedAt: now + 10, endedAt: null,
  });
  // Removed, then re-added under the same role (the spawn route stores memberRow of the new member).
  const p = bench({ fw: 'Old fw' });
  P.dropMembers(p, (x) => x.role === 'fw', 'removed', now);
  assert.strictEqual(P.formerMembers(p).find((r) => r.role === 'fw').label, 'Old fw', 'the former row keeps its own label');
  p.members.push(fresh('fw'));
  assert.strictEqual(P.publicProject(p).members.find((m) => m.role === 'fw').label, null, 're-added: the old label came back');
  assert.strictEqual(P.reopenPlan(p).members.find((m) => m.role === 'fw').label, null, 're-added, reopened: the old label came back');
  // Spawned over a member winding down ('replaced'), then the replacement's session goes.
  const q = bench({ old: 'Winding down' });
  P.dropMembers(q, (x) => x.role === 'old', 'replaced', now);
  q.members.push(fresh('old'));
  assert.strictEqual(P.reopenPlan(q).members.find((m) => m.role === 'old').label, null, 'replaced, reopened');
  P.dropMembers(q, (x) => x.role === 'old', 'gone', now + 20);
  const back = P.reopenPlan(q).members.find((m) => m.role === 'old');
  assert.ok(back, 'the replacement is not brought back');
  assert.strictEqual(back.sessionId, 'new-old', 'reopen picked the replaced row, not the replacement');
  assert.strictEqual(back.label, null, 'the replaced member\'s label came back on its replacement');
  // A member whose session went is the same member brought back: it keeps its own.
  const r = bench({ docs: 'Docs name' });
  P.dropMembers(r, (x) => x.role === 'docs', 'gone', now);
  assert.strictEqual(P.reopenPlan(r).members.find((m) => m.role === 'docs').label, 'Docs name');
});

test('a former member row written before the field existed is served with label null', () => {
  const p = bench();
  p.formerMembers = [{
    role: 'gone1', name: 'bench-gone1', claudeName: 'bench/gone1', sessionId: 's-gone1', cwd: '/tmp/bench',
    model: null, effort: null, mode: null, firstPrompt: 'x', spawnedAt: 1, endedAt: null, droppedAt: 2, reason: 'gone',
  }];
  const row = (P.publicProject(p).formerMembers || [])[0];
  assert.ok(row, 'no former row served');
  assert.ok(has(row, 'label'), `publicProject serves a former member row without label: ${JSON.stringify(row)}`);
  assert.strictEqual(row.label, null);
});

// ----------------------------------------------------------- the daemon

let tmp, stateDir, dataDir, claudeDir, token, daemon, projectId;

function tmux(args) {
  return execFileSync('tmux', ['-L', TMUX_SOCK, ...args], { encoding: 'utf8' });
}
function liveNames() {
  try { return tmux(['ls', '-F', '#S']).split('\n').filter(Boolean).sort(); } catch { return []; }
}
function panesHolding(text) {
  return liveNames().filter((n) => {
    try { return tmux(['capture-pane', '-p', '-t', `=${n}:`]).includes(text); } catch { return false; }
  });
}
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
async function until(fn, ms = 8000) {
  const end = Date.now() + ms;
  while (Date.now() < end) {
    if (await fn()) return true;
    await wait(200);
  }
  return false;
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
async function rawPatch(role, text) {
  const res = await fetch(`${BASE}/v1/projects/${projectId}/members/${role}`, {
    method: 'PATCH', body: text, headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json' },
  });
  return { status: res.status, text: await res.text() };
}
const patchMember = (role, body) => api(`/v1/projects/${projectId}/members/${role}`, {
  method: 'PATCH', body: JSON.stringify(body),
});
const message = (body) => api(`/v1/projects/${projectId}/message`, { method: 'POST', body: JSON.stringify(body) });
const projectFile = () => path.join(dataDir, 'projects', `${projectId}.json`);
const stored = () => JSON.parse(fs.readFileSync(projectFile(), 'utf8'));
const storedMember = (role) => {
  const p = stored();
  return role === 'lead' ? p.lead : p.members.find((m) => m.role === role);
};
async function projectNow() {
  const got = await api(`/v1/projects/${projectId}`);
  assert.strictEqual(got.status, 200, JSON.stringify(got.body));
  return got.body;
}

function startPane(role) {
  tmux(['new-session', '-d', '-s', nameOf(role), '-c', tmp, 'sleep 600']);
  fs.writeFileSync(path.join(stateDir, nameOf(role)), JSON.stringify({
    state: 'idle', sessionId: crypto.randomUUID(), transcript: null, cwd: tmp, ts: Date.now(),
  }));
}

/** A lead and four members, nothing spawned: fw runs; docs does not; old is winding down; ad was adopted. */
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
    id, name: 'Label hostile bench', slug: SLUG, kind: 'hardware', status: 'active',
    brief: 'a seeded record; nothing here is spawned', cwd: tmp,
    lead: { role: 'lead', name: nameOf('lead'), claudeName: `${SLUG}/lead`, sessionId: null, spawnedAt: now - 3600, endedAt: null },
    members: [
      member('fw'), member('docs'), member('old', { endedAt: now - 60 }),
      member('ad', { name: nameOf('adlane'), claudeName: ADOPTED_NAME, claudeNameNative: true }),
    ],
    manifest: {
      tag: 'seeded-tag-hlb', rev: 1, receivedAt: now, type: 'cluster', scope: '',
      summary: null, sessions: [], untaggedSeen: false, spawnedRev: 1,
    },
    endedReason: null, endedAt: null, createdAt: now, updatedAt: now, rev: 1,
  }));
  return id;
}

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
  PORT = await freePortInBlock(17460, PORT, 12);   // another run of this file may hold the block's pick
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
  if (!child || child.exitCode !== null || child.signalCode) return Promise.resolve();
  return new Promise((resolve) => {
    const hard = setTimeout(() => { try { child.kill('SIGKILL'); } catch { /* gone */ } }, 3_000);
    const giveUp = setTimeout(resolve, ms);
    const done = () => { clearTimeout(hard); clearTimeout(giveUp); resolve(); };
    child.once('exit', done);
    try { child.kill('SIGTERM'); } catch { done(); }
  });
}

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-phlb-'));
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

test('daemon: a record from before the field serves label null on every row and gains no field', async () => {
  const got = await projectNow();
  for (const m of [got.project.lead, ...got.project.members]) assert.strictEqual(m.label, null, `${m.role}: ${m.label}`);
  for (const r of got.live) assert.strictEqual(r.label, null, `${r.role}: ${r.label}`);
  const s = stored();
  assert.ok(![s.lead, ...s.members].some((m) => has(m, 'label')), 'serving wrote the field into the record');
});

test('daemon: racing PATCHes label the lead, a stopped, a winding-down and an adopted member, and lose none', async () => {
  const fwRacers = [1, 2, 3, 4].map((i) => `${L.fw} ${i}`);
  const answers = await Promise.all([
    patchMember('lead', { label: L.lead }), patchMember('docs', { label: L.docs }),
    patchMember('old', { label: L.old }), patchMember('ad', { label: L.ad }),
    ...fwRacers.map((label) => patchMember('fw', { label })),
  ]);
  for (const a of answers) assert.strictEqual(a.status, 200, JSON.stringify(a.body));
  answers.slice(4).forEach((a, i) => assert.strictEqual(a.body.member.label, fwRacers[i], 'an answer is not its own write'));
  for (const role of ['lead', 'docs', 'old', 'ad']) assert.strictEqual(storedMember(role).label, L[role], `${role}: label lost`);
  assert.ok(fwRacers.includes(storedMember('fw').label), `fw: ${storedMember('fw').label}`);
  const ad = storedMember('ad');
  assert.deepStrictEqual([ad.name, ad.claudeName, ad.claudeNameNative], [nameOf('adlane'), ADOPTED_NAME, true], 'the adopted names changed');
  assert.strictEqual((await patchMember('fw', { label: L.fw })).status, 200);
  const got = await projectNow();
  assert.strictEqual(got.project.lead.label, L.lead);
  for (const role of ['lead', 'fw', 'docs', 'old', 'ad']) {
    const row = got.live.find((x) => x.role === role);
    assert.ok(row, `no live ${role} row`);
    assert.strictEqual(row.label, L[role], `live ${role} row`);
  }
});

test('daemon: the project list row and the project\'s row carry the lead\'s label', async () => {
  const list = await api('/v1/projects');
  const rows = Array.isArray(list.body) ? list.body : (list.body.projects || list.body.rows || []);
  const mine = rows.find((r) => r.id === projectId || r.slug === SLUG);
  assert.ok(mine && mine.lead, `no lead on the list row: ${JSON.stringify(list.body).slice(0, 300)}`);
  const got = await projectNow();
  const seen = { list: mine.lead.label, row: got.row && got.row.lead ? got.row.lead.label : undefined };
  assert.deepStrictEqual(seen, { list: L.lead, row: L.lead }, `GET /v1/projects lead row: ${JSON.stringify(mine.lead)}`);
});

test('daemon: a re-role keeps the label, and the frame it types carries none', async () => {
  const task = `Retask${process.pid}Now`;
  const rr = await patchMember('fw', { description: task });
  assert.strictEqual(rr.status, 200, JSON.stringify(rr.body));
  assert.strictEqual(rr.body.member.label, L.fw, 'the re-role answer lost the label');
  assert.strictEqual(storedMember('fw').label, L.fw, 'the re-role lost the label');
  assert.ok(await until(() => panesHolding(task).length > 0), 'control: the re-role frame was never typed');
  assert.deepStrictEqual(panesHolding(MARK), [], 'a label was typed into a pane');
});

test('daemon: a message to or from a label is refused, and a label spelling another role takes none of its messages', async () => {
  const toLabel = await message({ from: 'lead', to: L.fw, text: 'x' });
  const fromLabel = await message({ from: L.lead, to: 'fw', text: 'x' });
  assert.deepStrictEqual([toLabel.status, fromLabel.status], [400, 400],
    `a label answered as a name: ${JSON.stringify([toLabel.body, fromLabel.body])}`);
  assert.strictEqual((await patchMember('old', { label: 'fw' })).status, 200);
  const msg = `Hello${process.pid}Peer`;
  const sent = await message({ from: 'lead', to: 'fw', text: msg });
  assert.strictEqual(sent.status, 202, JSON.stringify(sent.body));
  assert.strictEqual(sent.body.to, `${SLUG}/fw`);
  assert.ok(await until(() => panesHolding(msg).length > 0), 'control: the message was never typed');
  assert.deepStrictEqual(panesHolding(msg), [nameOf('fw')], 'the message went to another pane');
  assert.deepStrictEqual(panesHolding(MARK), [], 'a label was typed into a pane');
  assert.strictEqual((await patchMember('old', { label: L.old })).status, 200);
});

test('daemon: a body that is not a JSON object, or a label that is not text, is a 4xx and changes nothing', async () => {
  const fwBefore = storedMember('fw');
  const odd = [];
  const bodies = ['"a label"', '["label"]', '42', 'null', 'true',
    '{"label": 5}', '{"label": {"text": "x"}}', '{"label": ["x"]}', '{"label": true}'];
  for (const text of bodies) {
    for (const role of ['fw', 'lead']) {
      const r = await rawPatch(role, text);
      if (!(r.status >= 400 && r.status < 500)) odd.push(`${role} ${text} -> ${r.status} ${r.text.slice(0, 120)}`);
    }
  }
  assert.deepStrictEqual(odd, [], 'not refused with a 4xx');
  const fwAfter = storedMember('fw');
  assert.deepStrictEqual([fwAfter.label, fwAfter.firstPrompt], [fwBefore.label, fwBefore.firstPrompt], 'fw changed');
  assert.strictEqual(storedMember('lead').label, L.lead, 'the lead changed');
});

test('daemon: no label set here reached a pane, a tmux or peer name, the log, a persona, or another file', async () => {
  assert.deepStrictEqual(liveNames(), [nameOf('fw'), nameOf('lead'), nameOf('old')].sort(), 'control: the panes this check reads are gone');
  assert.deepStrictEqual(panesHolding(MARK), [], 'a pane');
  assert.ok(!liveNames().some((n) => n.includes(MARK)), 'a tmux name');
  const log = fs.readFileSync(path.join(tmp, 'daemon.log'), 'utf8');
  const lines = log.split('\n').filter((l) => l.includes(MARK));
  assert.deepStrictEqual(lines, [], 'the log');
  assert.deepStrictEqual(filesHolding(tmp, MARK).filter((f) => f !== projectFile()), [], 'a file other than the project record');
  const got = await projectNow();
  for (const r of [got.project.lead, ...got.project.members, ...got.live]) {
    for (const k of ['name', 'claudeName', 'role', 'sessionId']) {
      assert.ok(!String(r[k] ?? '').includes(MARK), `${r.role}.${k}: ${r[k]}`);
    }
  }
});

// Last: the restart takes this file's tmux server with it.
test('daemon: labels survive a restart (the lead, the one winding down, the adopted one)', async () => {
  await reap(daemon);
  daemon = null;
  await startDaemon();
  const got = await projectNow();
  assert.strictEqual(got.project.lead.label, L.lead);
  for (const role of ['fw', 'docs', 'old', 'ad']) {
    assert.strictEqual(got.project.members.find((m) => m.role === role).label, L[role], role);
  }
});
