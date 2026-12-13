'use strict';
// What each project member costs, and the soft weekly budget, end to end
// through the daemon (G5 step 3).
//
// The dashboard counts, per member, requests, context per request, messages in
// and out, reports, compactions and a share of the spend. A project may carry
// `budget: {weeklyUsd}`: the first time in a week it crosses 50%, 80% and 100%,
// the lead hears it in its next digest (never typed at while busy) and the
// owner gets a `project_budget` push with nothing to press. Nothing is stopped.
//
// SAFETY: no real `claude` — the panes run `test/fixtures/fake-claude.js`, which
// appends every submitted line to `<tmp>/<session>.submitted`; the tmux server is
// a private `-L` socket; the data, state and Claude config directories live in a
// scratch dir; FCM is a `--require`d fetch shim that records and never sends.

require('./no-owner-contact');
require('./tmux-cleanup');
require('./retry-fetch');
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');
const { sessionOverview, resetCache } = require('../lib/sessiongraph');
const { budget, holdFor } = require('./load-budget');

// PORT ALLOCATION — this file owns 13340 + pid%20 -> 13340-13359.
let PORT = 13340 + (process.pid % 20);
let BASE = `http://127.0.0.1:${PORT}`;
const { freePortInBlock, ownDaemon } = require('./daemon-port');   // the start moves PORT to a free port of its block
let saidFrom = 0;   // where the last-started daemon's lines start in its log
const TMUX_SOCK = `huginn-bud-test-${process.pid}`;

let tmp, stateDir, dataDir, claudeDir, cwd, bin, token, daemon, fcmKey, fetchShim, pushLog;
const P = crypto.randomUUID();      // the budgeted project
const Q = crypto.randomUUID();      // one whose budget is set and cleared
const ARC = crypto.randomUUID();    // an archived one
const API_SID = crypto.randomUUID();
const DOCS_SID = crypto.randomUUID();
const WEEKLY = 1;                   // dollars; one request below costs a tenth of it

function sh(cmd, args) {
  if (cmd === 'tmux') args = ['-L', TMUX_SOCK, ...args];
  return execFileSync(cmd, args, { encoding: 'utf8' });
}
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
const readOr = (f, dflt = '') => { try { return fs.readFileSync(f, 'utf8'); } catch { return dflt; } };
const outFor = (name) => path.join(tmp, `${name}.submitted`);
const ledgerFile = (id) => path.join(dataDir, 'projects', 'budget', `${id}.json`);
const recordFile = (id) => path.join(dataDir, 'projects', `${id}.json`);

async function api(pathname, init = {}) {
  const res = await fetch(BASE + pathname, {
    ...init,
    headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json', ...(init.headers || {}) },
  });
  let body = null;
  try { body = await res.json(); } catch { /* no body */ }
  return { status: res.status, body };
}

async function until(fn, ms, what) {
  const end = Date.now() + ms;
  let last;
  while (Date.now() < end) {
    last = await fn();
    if (last) return last;
    await wait(100);
  }
  assert.fail(`${what} never happened (last: ${JSON.stringify(last)})`);
}

/** The `project_budget` pushes recorded so far: the FCM data, as the phone gets it. */
function budgetPushes() {
  return readOr(pushLog).split('\n').filter(Boolean)
    .map((l) => { try { return JSON.parse(l).message.data; } catch { return null; } })
    .filter((d) => d && d.kind === 'project_budget');
}
const budgetLines = (name) => (readOr(outFor(name)).match(/weekly budget/g) || []).length;

/** One API request in a transcript: no input, 100k of context read from cache, 2k written out. */
function call(id, at = Date.now()) {
  return JSON.stringify({
    type: 'assistant', requestId: id, uuid: `u-${id}`, timestamp: new Date(at).toISOString(),
    message: {
      role: 'assistant', model: 'claude-opus-5', content: [{ type: 'text', text: 'x' }],
      usage: { input_tokens: 0, output_tokens: 2000, cache_read_input_tokens: 100_000, cache_creation_input_tokens: 0 },
    },
  });
}
let calls = 0;
function spend(n) {
  const lines = [];
  for (let i = 0; i < n; i++) lines.push(call(`req-${++calls}`));
  fs.appendFileSync(path.join(tmp, 'api.jsonl'), `${lines.join('\n')}\n`);
}

function writeState(name, state, extra = {}) {
  fs.writeFileSync(path.join(stateDir, name), JSON.stringify({ state, sessionId: null, transcript: null, cwd: tmp, ts: Date.now(), ...extra }));
}

function startPane(name) {
  sh('tmux', ['new-session', '-d', '-s', name, '-c', tmp,
    `HG_FAKE_CLAUDE_OUT=${outFor(name)} HG_FAKE_CLAUDE_BOOT_MS=100 HG_FAKE_CLAUDE_BANNER_MS=50 ${process.execPath} ${path.join(__dirname, 'fixtures', 'fake-claude.js')}`]);
}

function seed() {
  const now = Math.floor(Date.now() / 1000);
  const member = (slug, role, sessionId = null) => ({
    role, name: `${slug}-${role}`, claudeName: `${slug}/${role}`, sessionId, cwd: tmp,
    model: null, effort: null, mode: null, firstPrompt: `the ${role} part`, spawnedAt: now - 500, endedAt: null,
  });
  fs.mkdirSync(path.join(dataDir, 'projects'), { recursive: true });
  const write = (id, name, slug, members, extra = {}) => fs.writeFileSync(recordFile(id), JSON.stringify({
    id, name, slug, kind: 'software', status: 'active', brief: 'b', cwd: tmp,
    contextWindow: null,
    lead: { role: 'lead', name: `${slug}-lead`, claudeName: `${slug}/lead`, sessionId: null, spawnedAt: now - 600, endedAt: null },
    members,
    manifest: { tag: 'abcdef0123', rev: 1, receivedAt: now, type: 'software', scope: '', summary: null, sessions: [], untaggedSeen: false, spawnedRev: 1 },
    endedReason: null, endedAt: null, createdAt: now - 600, updatedAt: now, rev: 3,
    ...extra,
  }));
  write(P, 'Budget', 'bud', [member('bud', 'api', API_SID), member('bud', 'web'), member('bud', 'docs', DOCS_SID)],
    { budget: { weeklyUsd: WEEKLY } });
  write(Q, 'Quiet', 'qq', []);
  write(ARC, 'Old', 'arc', [], { status: 'archived', endedReason: 'done', endedAt: now - 60 });
}

function startDaemon() {
  const logFd = fs.openSync(path.join(tmp, 'daemon.log'), 'a');
  saidFrom = fs.fstatSync(logFd).size;   // this daemon's lines start here in its log
  const child = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
    env: {
      ...process.env,
      PATH: `${bin}:${process.env.PATH}`,
      HOME: path.join(tmp, 'home'),
      NODE_OPTIONS: `${process.env.NODE_OPTIONS || ''} --require ${fetchShim}`.trim(),
      HUGINN_FCM_KEY: fcmKey,
      HUGINN_APPD_PORT: String(PORT),
      HUGINN_APPD_BIND: '127.0.0.1',
      HUGINN_APPD_DATA: dataDir,
      HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
      HUGINN_APPD_STATE_DIR: stateDir,
      HUGINN_APPD_CLAUDE_DIR: claudeDir,
      HUGINN_USAGE_CCUSAGE: '0',
      HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
      HUGINN_APPD_WORKDIR: tmp,
      HUGINN_APPD_PROJECTS_DIR: path.join(tmp, 'projects-home'),
      HUGINN_APPD_REPORT_TICK_MS: '150',
      HUGINN_APPD_DIGEST_SETTLE_MS: '400',
      HUGINN_APPD_NOTICE_GAP_MS: '0',
      HUGINN_APPD_RECONCILE_MS: '300',
      HG_FAKE_CLAUDE_BOOT_MS: '300',
      HG_FAKE_CLAUDE_BANNER_MS: '100',
    },
    stdio: ['ignore', logFd, logFd],
  });
  child.on('error', (e) => { throw e; });
  return child;
}

async function up() {
  for (let i = 0; i < 300; i++) {
    try { if ((await api('/v1/ping')).status === 200) break; } catch { /* not up */ }
    await wait(100);
  }
  await ownDaemon(daemon, () => fs.readFileSync(path.join(tmp, 'daemon.log')).subarray(saidFrom).toString(), PORT);   // what answered is this daemon, or the error says what it printed
  const own = await api('/v1/projects');
  if (own.status === 401) {
    throw new Error(`port ${PORT} is held by another huginn-appd, probably one leaked by an earlier `
      + `test run — it refuses our token. Find it with: ss -ltnp | grep ${PORT}`);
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
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-pbud-'));
  stateDir = path.join(tmp, 'state');
  dataDir = path.join(tmp, 'data');
  claudeDir = path.join(tmp, 'claude');
  cwd = path.join(tmp, 'trusted');
  bin = path.join(tmp, 'bin');
  for (const d of [stateDir, dataDir, claudeDir, cwd, bin, path.join(tmp, 'home')]) fs.mkdirSync(d, { recursive: true });
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  // The trust a create checks: CLAUDE_DIR is <tmp>/claude, so the config read is <tmp>/claude.json.
  fs.writeFileSync(path.join(tmp, 'claude.json'), JSON.stringify({ projects: { [cwd]: { hasTrustDialogAccepted: true, allowedTools: [] } } }));
  fs.writeFileSync(path.join(bin, 'claude'),
    '#!/bin/sh\n'
    + 'name=$(tmux display-message -p "#S" 2>/dev/null)\n'
    + `export HG_FAKE_CLAUDE_OUT="${tmp}/$name.submitted"\n`
    + `exec ${process.execPath} ${path.join(__dirname, 'fixtures', 'fake-claude.js')}\n`, { mode: 0o755 });
  fs.writeFileSync(path.join(bin, 'package.json'), JSON.stringify({ name: '@anthropic-ai/claude-code', version: '2.1.322' }));

  // FCM is recorded, never sent.
  pushLog = path.join(tmp, 'push-sends.jsonl');
  fs.writeFileSync(pushLog, '');
  fetchShim = path.join(tmp, 'fetch-shim.js');
  fs.writeFileSync(fetchShim, `'use strict';
const fs = require('node:fs');
const real = globalThis.fetch;
globalThis.fetch = async (input, init) => {
  const url = String(input && input.url ? input.url : input);
  const json = (status, obj) => new Response(JSON.stringify(obj), { status, headers: { 'content-type': 'application/json' } });
  if (url.includes('oauth2.googleapis.com')) return json(200, { access_token: 'stub', expires_in: 3600 });
  if (url.includes('fcm.googleapis.com')) {
    try { fs.appendFileSync(${JSON.stringify(pushLog)}, ((init && init.body) || '{}') + '\\n'); } catch {}
    return json(200, { name: 'projects/x/messages/1' });
  }
  return real(input, init);
};
`);
  const { privateKey } = crypto.generateKeyPairSync('rsa', { modulusLength: 2048 });
  fcmKey = path.join(tmp, 'fcm-service-account.json');
  fs.writeFileSync(fcmKey, JSON.stringify({
    type: 'service_account', project_id: 'huginn-test', client_email: 'user@example.com',
    private_key: privateKey.export({ type: 'pkcs8', format: 'pem' }).toString(),
    token_uri: 'https://oauth2.googleapis.com/token',
  }), { mode: 0o600 });

  // api: three requests and two peer messages, an hour before the budget's first look
  // (not this week's), and one message sent. docs: an empty transcript. web: none.
  const hourAgo = Date.now() - 3600_000;
  fs.writeFileSync(path.join(tmp, 'api.jsonl'), [
    JSON.stringify({ type: 'queue-operation', operation: 'enqueue', timestamp: new Date(hourAgo).toISOString(), content: '<cross-session-message from-name="bud/lead">go</cross-session-message>' }),
    call('old-1', hourAgo), call('old-2', hourAgo + 1000),
    JSON.stringify({
      type: 'assistant', requestId: 'old-3', uuid: 'u-old-3', timestamp: new Date(hourAgo + 2000).toISOString(),
      message: {
        role: 'assistant', model: 'claude-opus-5', content: [{ type: 'tool_use', id: 'sm1', name: 'SendMessage', input: { to: 'bud/lead', message: 'done' } }],
        usage: { input_tokens: 0, output_tokens: 2000, cache_read_input_tokens: 100_000, cache_creation_input_tokens: 0 },
      },
    }),
    JSON.stringify({ type: 'queue-operation', operation: 'enqueue', timestamp: new Date(hourAgo + 3000).toISOString(), content: '<cross-session-message from-name="bud/web">ok</cross-session-message>' }),
  ].join('\n') + '\n');
  fs.writeFileSync(path.join(tmp, 'docs.jsonl'), '');

  seed();
  for (const n of ['bud-lead', 'bud-api', 'bud-web', 'bud-docs']) startPane(n);
  // The lead is BUSY: the budget's line must wait for it.
  writeState('bud-lead', 'running');
  writeState('bud-api', 'idle', { sessionId: API_SID, transcript: path.join(tmp, 'api.jsonl') });
  writeState('bud-web', 'idle');
  writeState('bud-docs', 'idle', { sessionId: DOCS_SID, transcript: path.join(tmp, 'docs.jsonl') });
  await wait(600);   // the fake composers paint

  PORT = await freePortInBlock(13340, PORT);   // another run of this file may hold the block's pick
  BASE = `http://127.0.0.1:${PORT}`;
  daemon = startDaemon();
  await up();
  const reg = await api('/v1/push/register', { method: 'POST', body: JSON.stringify({ installId: 'budget-test', token: `tok-${crypto.randomUUID()}` }) });
  assert.equal(reg.status, 200, JSON.stringify(reg.body));
});

after(async () => {
  try { sh('tmux', ['kill-server']); } catch { /* no server */ }
  if (daemon) await reap(daemon);
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('the request below costs a tenth of the budget, at the daemon\'s own prices', () => {
  // Every percentage below is a count of these requests; a change of prices
  // shows here first, not as a threshold that moved.
  resetCache();
  const f = path.join(tmp, 'one.jsonl');
  fs.writeFileSync(f, `${call('probe')}\n`);
  const usd = sessionOverview(f, 'probe').totals.estCost.usd;
  assert.ok(Math.abs(usd * 10 - WEEKLY) < 1e-9, `one request is $${usd}`);
});

test('C2: a create refuses every budget that is not {weeklyUsd} in whole cents, and keeps a good one', async () => {
  const refused = [0, -1, -0.5, '50', true, 1e9, 0.004, { usd: 5 }, [5], null];
  for (const w of refused) {
    if (w === null) continue;   // {weeklyUsd: null} is "none", below
    const r = await api('/v1/projects', { method: 'POST', body: JSON.stringify({ name: 'Bad budget', kind: 'software', brief: 'b', cwd, budget: { weeklyUsd: w } }) });
    assert.equal(r.status, 400, `weeklyUsd ${JSON.stringify(w)}: ${JSON.stringify(r.body)}`);
    assert.match(r.body.error, /budget/);
  }
  // Infinity and NaN cannot be JSON; 1e999 parses to Infinity.
  for (const raw of ['{"weeklyUsd":1e999}', '{"weeklyUsd":-1e999}']) {
    const r = await api('/v1/projects', { method: 'POST', body: `{"name":"Bad budget","kind":"software","brief":"b","cwd":${JSON.stringify(cwd)},"budget":${raw}}` });
    assert.equal(r.status, 400, raw);
    assert.match(r.body.error, /budget/);
  }
  for (const bad of [50, 'fifty', [], { weeklyUsd: 5, hard: true }, {}]) {
    const r = await api('/v1/projects', { method: 'POST', body: JSON.stringify({ name: 'Bad budget', kind: 'software', brief: 'b', cwd, budget: bad }) });
    assert.equal(r.status, 400, `budget ${JSON.stringify(bad)}: ${JSON.stringify(r.body)}`);
    assert.match(r.body.error, /budget/);
  }
  const list = await api('/v1/projects');
  assert.ok(!JSON.stringify(list.body).includes('Bad budget'), 'nothing was created');

  const ok = await api('/v1/projects', { method: 'POST', body: JSON.stringify({ name: 'Costed', kind: 'software', brief: 'b', cwd, budget: { weeklyUsd: 7.499 } }) });
  assert.ok(ok.status === 200 || ok.status === 201, JSON.stringify(ok.body));
  const id = (ok.body.project || ok.body).id;
  const rec = JSON.parse(fs.readFileSync(recordFile(id), 'utf8'));
  assert.deepEqual(rec.budget, { weeklyUsd: 7.5 }, 'kept in whole cents');
  const none = await api('/v1/projects', { method: 'POST', body: JSON.stringify({ name: 'Uncosted', kind: 'software', brief: 'b', cwd, budget: null }) });
  assert.ok(none.status === 200 || none.status === 201, JSON.stringify(none.body));
  assert.equal(JSON.parse(fs.readFileSync(recordFile((none.body.project || none.body).id), 'utf8')).budget, null);
});

test('C2: a PATCH is held to the same rule; null clears the budget and its week; an archived project is 409', async () => {
  const rev = () => JSON.parse(fs.readFileSync(recordFile(Q), 'utf8')).rev;
  const patch = (id, body, r = null) => api(`/v1/projects/${id}`, { method: 'PATCH', body: JSON.stringify({ rev: r ?? JSON.parse(fs.readFileSync(recordFile(id), 'utf8')).rev, ...body }) });
  for (const bad of [{ weeklyUsd: 0 }, { weeklyUsd: -3 }, { weeklyUsd: '9' }, { weeklyUsd: 1e9 }, { weeklyUsd: { a: 1 } },
    { weeklyUsd: 0.001 }, { weeklyUsd: 5, unit: 'percent' }, 5, 'x', [], {}]) {
    const before = rev();
    const r = await patch(Q, { budget: bad });
    assert.equal(r.status, 400, `${JSON.stringify(bad)}: ${JSON.stringify(r.body)}`);
    assert.match(r.body.error, /budget/);
    assert.equal(rev(), before, 'a refusal writes nothing');
  }
  const inf = await api(`/v1/projects/${Q}`, { method: 'PATCH', body: `{"rev":${rev()},"budget":{"weeklyUsd":1e999}}` });
  assert.equal(inf.status, 400);

  const set = await patch(Q, { budget: { weeklyUsd: 12.345 } });
  assert.equal(set.status, 200, JSON.stringify(set.body));
  assert.deepEqual(set.body.budget, { weeklyUsd: 12.35 });
  const row = (await api('/v1/projects')).body.projects.find((p) => p.id === Q);
  assert.deepEqual(row.budget, { weeklyUsd: 12.35 });
  await until(() => fs.existsSync(ledgerFile(Q)), budget(10_000), 'the first look of Q\'s week');
  const dash = await api(`/v1/projects/${Q}/dashboard`);
  assert.equal(dash.body.budget.weeklyUsd, 12.35);
  assert.equal(dash.body.budget.spentUsd, 0);
  assert.equal(typeof dash.body.budget.weekStart, 'number');

  const cleared = await patch(Q, { budget: null });
  assert.equal(cleared.status, 200);
  assert.equal(cleared.body.budget, null);
  assert.ok(!fs.existsSync(ledgerFile(Q)), 'its week goes with it');
  await wait(budget(1200));   // passes in which a budget-less project must get no ledger back
  assert.ok(!fs.existsSync(ledgerFile(Q)), 'and no look brings it back');
  assert.equal((await api(`/v1/projects/${Q}/dashboard`)).body.budget, null);
  const viaNull = await patch(Q, { budget: { weeklyUsd: 3 } });
  assert.equal(viaNull.status, 200);
  const clearedAgain = await patch(Q, { budget: { weeklyUsd: null } });
  assert.equal(clearedAgain.body.budget, null, '{weeklyUsd: null} clears it too');

  for (const body of [{ budget: { weeklyUsd: 5 } }, { budget: null }, { budget: { weeklyUsd: 0 } }]) {
    const r = await patch(ARC, body);
    assert.equal(r.status, 409, `${JSON.stringify(body)}: ${JSON.stringify(r.body)}`);
  }
  assert.equal(JSON.parse(fs.readFileSync(recordFile(ARC), 'utf8')).budget, undefined, 'the archived record is untouched');
});

test('C1 + C4: the figures, and 50% said to the owner at once and to the busy lead only once it is idle', async () => {
  // The week's first look has happened: api's three requests are from before it.
  await until(() => fs.existsSync(ledgerFile(P)), budget(10_000), 'the first look of the week');
  const first = (await api(`/v1/projects/${P}/dashboard`)).body;
  assert.equal(first.budget.spentUsd, 0, 'what was spent before the budget\'s first look is not this week\'s');
  assert.equal(first.budget.percent, 0);

  spend(5);   // 50%
  const pushes = await until(() => (budgetPushes().length ? budgetPushes() : null), budget(15_000), 'the 50% push');
  assert.equal(pushes.length, 1);
  const p = pushes[0];
  assert.equal(p.options, '', 'no buttons');
  assert.deepEqual(JSON.parse(p.payload), { projectId: P, percent: 50, spentUsd: 0.5, weeklyUsd: 1 });
  assert.match(p.title, /^Budget — 50% of its weekly budget$/);
  assert.match(p.text, /nothing is stopped/);
  for (const secret of [token, tmp, API_SID]) assert.ok(!JSON.stringify(p).includes(secret), 'the push carries no secret');
  // The lead is busy: the line waits in its notices, and is not typed. The window is the assertion.
  const waiting = await api(`/v1/projects/${P}/reports`);
  assert.ok(waiting.body.notices.some((n) => n.kind === 'budget'), JSON.stringify(waiting.body.notices));
  await holdFor(1500, 150, () => writeState('bud-lead', 'running'));
  assert.equal(budgetLines('bud-lead'), 0, 'never typed at a busy lead');
  writeState('bud-lead', 'idle');
  await until(() => budgetLines('bud-lead') === 1, budget(15_000), 'the lead\'s digest');
  const typed = readOr(outFor('bud-lead'));
  assert.match(typed, /\[Huginn\] Project "Budget" has used 50% of its weekly budget \(about \$0\.50 of \$1\.00, estimated\)\./);
  assert.match(typed, /nothing is stopped/);

  const dash = (await api(`/v1/projects/${P}/dashboard`)).body;
  assert.deepEqual(dash.budget, { weeklyUsd: 1, weekStart: dash.budget.weekStart, spentUsd: 0.5, percent: 50 });
  const row = (role) => dash.members.find((m) => m.role === role);
  assert.deepEqual(
    [row('api').requests, row('api').avgContext, row('api').messagesIn, row('api').messagesOut, row('api').compactions, row('api').spendShare],
    [8, 100_000, 2, 1, 0, 1],
  );
  for (const role of ['web', 'docs', 'lead']) {
    const m = row(role);
    assert.deepEqual([m.requests, m.avgContext, m.messagesIn, m.messagesOut, m.reportsFiled], [0, 0, 0, 0, 0], role);
  }
  assert.equal(row('docs').spendShare, 0, 'read, spent nothing');
  assert.equal(row('web').spendShare, null, 'no transcript to read');
  assert.equal(dash.totals.requests, 8);
  assert.equal(dash.totals.avgContext, 100_000);
  assert.equal(dash.totals.messagesIn, 2);
  assert.equal(dash.totals.messagesOut, 1);
  assert.equal(dash.totals.reports, 0);
  assert.ok(!/NaN|Infinity/.test(JSON.stringify(dash)));

  spend(3);   // 80%
  await until(() => budgetPushes().length === 2, budget(15_000), 'the 80% push');
  await until(() => budgetLines('bud-lead') === 2, budget(15_000), 'the 80% line');
  assert.equal(JSON.parse(budgetPushes()[1].payload).percent, 80);
});

test('C3: a restart says no threshold again and loses no spend', async () => {
  const said = JSON.parse(fs.readFileSync(ledgerFile(P), 'utf8')).said;
  assert.deepEqual(said, [50, 80]);
  await reap(daemon);
  PORT = await freePortInBlock(13340, PORT);   // another run of this file may hold the block's pick
  BASE = `http://127.0.0.1:${PORT}`;
  daemon = startDaemon();
  await up();
  await wait(budget(2000));   // several looks of the new daemon
  assert.equal(budgetPushes().length, 2, 'no push again');
  assert.equal(budgetLines('bud-lead'), 2, 'no line again');
  const dash = (await api(`/v1/projects/${P}/dashboard`)).body;
  assert.equal(dash.budget.spentUsd, 0.8);
  assert.equal(dash.budget.percent, 80);
});

test('C3: a member that leaves the record still counts; back on its own conversation it is one entry', async () => {
  const rec = JSON.parse(fs.readFileSync(recordFile(P), 'utf8'));
  const api0 = rec.members.find((m) => m.role === 'api');
  fs.writeFileSync(recordFile(P), JSON.stringify({ ...rec, members: rec.members.filter((m) => m.role !== 'api'), rev: rec.rev + 1 }));
  await wait(budget(1500));
  let dash = (await api(`/v1/projects/${P}/dashboard`)).body;
  assert.ok(!dash.members.some((m) => m.role === 'api'));
  assert.equal(dash.budget.spentUsd, 0.8, 'its spend this week still counts');
  assert.equal(budgetPushes().length, 2);
  // Back, as a reopen brings it: the same conversation, not a second entry.
  const now = JSON.parse(fs.readFileSync(recordFile(P), 'utf8'));
  fs.writeFileSync(recordFile(P), JSON.stringify({ ...now, members: [...now.members, api0], rev: now.rev + 1 }));
  await wait(budget(1500));
  dash = (await api(`/v1/projects/${P}/dashboard`)).body;
  assert.equal(dash.budget.spentUsd, 0.8);
  assert.equal(budgetPushes().length, 2);
});

test('C4: at 100% the owner and the lead are told once, and nothing is stopped or slowed', async () => {
  spend(2);   // 100%
  await until(() => budgetPushes().length === 3, budget(15_000), 'the 100% push');
  await until(() => budgetLines('bud-lead') === 3, budget(15_000), 'the 100% line');
  assert.equal(JSON.parse(budgetPushes()[2].payload).percent, 100);
  spend(5);   // 150%: nothing new this week
  await wait(budget(2000));
  assert.equal(budgetPushes().length, 3);
  assert.equal(budgetLines('bud-lead'), 3);
  // Nothing stopped: every session runs, the project is active, the members were typed nothing.
  const live = sh('tmux', ['list-sessions', '-F', '#{session_name}']).split('\n');
  for (const n of ['bud-lead', 'bud-api', 'bud-web', 'bud-docs']) assert.ok(live.includes(n), `${n} still runs`);
  const rec = JSON.parse(fs.readFileSync(recordFile(P), 'utf8'));
  assert.equal(rec.status, 'active');
  assert.equal(rec.members.length, 3);
  for (const n of ['bud-api', 'bud-web', 'bud-docs']) assert.equal(budgetLines(n), 0, `${n} was told nothing`);
  // A member can still be messaged at 150%.
  const msg = await api(`/v1/projects/${P}/message`, { method: 'POST', body: JSON.stringify({ from: 'lead', to: 'web', text: 'still here' }) });
  assert.equal(msg.status, 202, JSON.stringify(msg.body));
  const dash = (await api(`/v1/projects/${P}/dashboard`)).body;
  assert.equal(dash.budget.percent, 150);
  assert.equal(dash.budget.spentUsd, 1.5);
});

test('a new figure is judged on its own: a raise arms again what the spend has not crossed, a cut says once', async () => {
  const setFigure = (weeklyUsd) => api(`/v1/projects/${P}`, {
    method: 'PATCH', body: JSON.stringify({ rev: JSON.parse(fs.readFileSync(recordFile(P), 'utf8')).rev, budget: { weeklyUsd } }),
  });
  // $1.50 of $1, all three said. Raised to $3: $1.50 is its 50%, already said; 80 and 100 are armed again.
  assert.equal((await setFigure(3)).status, 200);
  await wait(budget(1500));
  assert.equal(budgetPushes().length, 3, 'nothing new to say at 50% of $3');
  const dash = (await api(`/v1/projects/${P}/dashboard`)).body;
  assert.deepEqual([dash.budget.weeklyUsd, dash.budget.spentUsd, dash.budget.percent], [3, 1.5, 50], 'the week is kept');
  spend(10);   // $2.50 of $3
  await until(() => budgetPushes().length === 4, budget(15_000), 'the new figure\'s 80% push');
  assert.equal(JSON.parse(budgetPushes()[3].payload).percent, 83);
  await until(() => budgetLines('bud-lead') === 4, budget(15_000), 'its line');
  // Cut to $1: past its 100%, which is not yet said under the figure in force: once, one push and one line.
  assert.equal((await setFigure(1)).status, 200);
  await until(() => budgetPushes().length === 5, budget(15_000), 'the cut\'s push');
  assert.deepEqual(JSON.parse(budgetPushes()[4].payload), { projectId: P, percent: 250, spentUsd: 2.5, weeklyUsd: 1 });
  await until(() => budgetLines('bud-lead') === 5, budget(15_000), 'the cut\'s line');
  await wait(budget(2000));
  assert.equal(budgetPushes().length, 5, 'one push, never three');
  assert.equal(budgetLines('bud-lead'), 5, 'one line');
});
