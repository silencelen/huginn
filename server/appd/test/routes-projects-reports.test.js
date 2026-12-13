'use strict';
// Reports and the lead's watch, end to end through the daemon.
//
// A member files with huginn's `report` tool (here: the spool request the MCP
// server writes, lib/projectreports.js fileRequest); the daemon answers, keeps
// it with the project, and types the lead ONE digest when the lead is idle. The
// lead can pull its reports; nobody else can. The watch adds a line to the same
// digest when a member finishes a turn without reporting.
//
// SAFETY: no real `claude` — the panes run `test/fixtures/fake-claude.js`, which
// appends every submitted line to `<tmp>/<session>.submitted`. The project is
// seeded straight into the store; the tmux server is a private `-L` socket; the
// data, state and Claude config directories live in a scratch dir.

const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');
const rp = require('../lib/projectreports');
// Waits for a condition are scaled for a loaded host; a window whose point is
// that something does NOT happen keeps its length (test/load-budget.js).
const { budget, holdFor } = require('./load-budget');

// PORT ALLOCATION — see the table in routes-lifecycle.test.js; this file owns
// 13280 + pid%20 -> 13280-13299.
let PORT = 13280 + (process.pid % 20);
let BASE = `http://127.0.0.1:${PORT}`;
const { freePortInBlock, ownDaemon } = require('./daemon-port');   // the start moves PORT to a free port of its block
require('./retry-fetch');
require('./tmux-cleanup');
const TMUX_SOCK = `huginn-rpt-test-${process.pid}`;
const FILER = path.join(__dirname, 'fixtures', 'report-filer.js');

let tmp, stateDir, dataDir, claudeDir, token, daemon;
const PROJECT_ID = crypto.randomUUID();
const OTHER_ID = crypto.randomUUID();

function sh(cmd, args) {
  if (cmd === 'tmux') args = ['-L', TMUX_SOCK, ...args];
  return execFileSync(cmd, args, { encoding: 'utf8' });
}
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
const readOr = (f, dflt = '') => { try { return fs.readFileSync(f, 'utf8'); } catch { return dflt; } };
const outFor = (name) => path.join(tmp, `${name}.submitted`);

async function api(pathname, init = {}) {
  const res = await fetch(BASE + pathname, {
    ...init,
    headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json', ...(init.headers || {}) },
  });
  let body = null;
  try { body = await res.json(); } catch { /* no body */ }
  return { status: res.status, body };
}

async function until(name, re, ms = budget(20_000)) {
  const end = Date.now() + ms;
  let text = '';
  while (Date.now() < end) {
    text = readOr(outFor(name));
    if (re.test(text)) return text;
    await wait(100);
  }
  assert.fail(`${name} never received ${re}; it has:\n${text}`);
}

let asks = 0;
/**
 * What the MCP server does — park a request under [session]'s spool, hold it,
 * wait for the daemon's answer — run by a process INSIDE the tmux session
 * [from] (a new window of it), as the MCP server of that session's Claude is.
 * [from] defaults to [session]; a hostile test names another.
 */
async function ask(session, kind, args, from = session) {
  asks += 1;
  const argsFile = path.join(tmp, `ask-${asks}.json`);
  const out = path.join(tmp, `ask-${asks}.out`);
  fs.writeFileSync(argsFile, JSON.stringify(args));
  sh('tmux', ['new-window', '-d', '-t', `=${from}:`, `${process.execPath} ${FILER} ${stateDir} ${session} ${kind} ${argsFile} ${out}`]);
  for (const end = Date.now() + budget(15_000); Date.now() < end && !fs.existsSync(out);) await wait(50);
  const a = JSON.parse(readOr(out, 'null'));
  assert.ok(a && !a.none && !a.error, `${kind} from ${session}: no answer (${JSON.stringify(a)})`);
  return a;
}

function writeState(name, state) {
  fs.writeFileSync(path.join(stateDir, name), JSON.stringify({ state, sessionId: null, transcript: null, cwd: tmp, ts: Date.now() }));
}

function startPane(name) {
  sh('tmux', ['new-session', '-d', '-s', name, '-c', tmp,
    `HG_FAKE_CLAUDE_OUT=${outFor(name)} HG_FAKE_CLAUDE_BOOT_MS=100 HG_FAKE_CLAUDE_BANNER_MS=50 ${process.execPath} ${path.join(__dirname, 'fixtures', 'fake-claude.js')}`]);
}

function seed() {
  const now = Math.floor(Date.now() / 1000);
  const member = (slug, role) => ({
    role, name: `${slug}-${role}`, claudeName: `${slug}/${role}`, sessionId: null, cwd: tmp,
    model: null, effort: null, mode: null, firstPrompt: `the ${role} part`, spawnedAt: now - 500, endedAt: null,
  });
  fs.mkdirSync(path.join(dataDir, 'projects'), { recursive: true });
  const write = (id, name, slug, roles) => fs.writeFileSync(path.join(dataDir, 'projects', `${id}.json`), JSON.stringify({
    id, name, slug, kind: 'software', status: 'active', brief: 'b', cwd: tmp,
    contextWindow: null,
    lead: { role: 'lead', name: `${slug}-lead`, claudeName: `${slug}/lead`, sessionId: null, spawnedAt: now - 600, endedAt: null },
    members: roles.map((r) => member(slug, r)),
    manifest: { tag: 'abcdef0123', rev: 1, receivedAt: now, type: 'software', scope: '', summary: null, sessions: [], untaggedSeen: false, spawnedRev: 1 },
    endedReason: null, endedAt: null, createdAt: now - 600, updatedAt: now, rev: 3,
  }));
  write(PROJECT_ID, 'Reports', 'rpt', ['api', 'web']);
  write(OTHER_ID, 'Other', 'oth', ['x']);
}

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-prpt-'));
  stateDir = path.join(tmp, 'state');
  dataDir = path.join(tmp, 'data');
  claudeDir = path.join(tmp, 'claude');
  for (const d of [stateDir, dataDir, claudeDir, path.join(tmp, 'home')]) fs.mkdirSync(d, { recursive: true });
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  seed();
  for (const n of ['rpt-lead', 'rpt-api', 'rpt-web', 'outsider', 'oth-lead', 'oth-x']) startPane(n);
  // The lead is BUSY to begin with: reports must wait for it. The members are
  // first seen idle, so the watch sees their next run begin.
  writeState('rpt-lead', 'running');
  writeState('rpt-api', 'idle');
  writeState('rpt-web', 'idle');
  writeState('oth-lead', 'running');
  writeState('oth-x', 'idle');
  await wait(600);   // the fake composers paint

  const logFd = fs.openSync(path.join(tmp, 'daemon.log'), 'a');
  PORT = await freePortInBlock(13280, PORT);   // another run of this file may hold the block's pick
  BASE = `http://127.0.0.1:${PORT}`;
  const saidFrom = fs.fstatSync(logFd).size;   // this daemon's lines start here in its log
  daemon = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
    env: {
      ...process.env,
      HOME: path.join(tmp, 'home'),
      HUGINN_APPD_PORT: String(PORT),
      HUGINN_APPD_BIND: '127.0.0.1',
      HUGINN_APPD_DATA: dataDir,
      HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
      HUGINN_APPD_STATE_DIR: stateDir,
      HUGINN_APPD_CLAUDE_DIR: claudeDir,
      HUGINN_USAGE_CCUSAGE: '0',
      HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
      HUGINN_APPD_WORKDIR: tmp,
      HUGINN_APPD_REPORT_TICK_MS: '150',
      HUGINN_APPD_DIGEST_SETTLE_MS: '400',
      HUGINN_APPD_NOTICE_GAP_MS: '0',
      HUGINN_APPD_RECONCILE_MS: '300',
      HUGINN_APPD_WATCH_QUIET_MS: '1000',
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
  if (own.status === 401) {
    throw new Error(`port ${PORT} is held by another huginn-appd, probably one leaked by an earlier `
      + `test run — it refuses our token. Find it with: ss -ltnp | grep ${PORT}`);
  }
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
  try { sh('tmux', ['kill-server']); } catch { /* no server */ }
  if (daemon) await reap(daemon);
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('a member files reports; the daemon answers for them and keeps them with the project', async () => {
  const a = await ask('rpt-api', 'report', { summary: 'api done\nall tests pass', path: '/srv/rpt/api.md' });
  assert.deepEqual({ filed: true, to: 'rpt/lead', delivery: 'in the lead\'s next digest, when it is idle' },
    { filed: a.filed, to: a.to, delivery: a.delivery });
  const b = await ask('rpt-api', 'report', { summary: 'docs updated too' });
  assert.equal(true, b.filed);
  const r = await api(`/v1/projects/${PROJECT_ID}/reports`);
  assert.equal(200, r.status);
  assert.deepEqual(['api done\nall tests pass', 'docs updated too'], r.body.reports.map((x) => x.summary));
  assert.equal(2, r.body.undelivered);
});

test('who may file and who may read: not a stranger, not the lead filing, not a member reading', async () => {
  assert.deepEqual({ filed: false, reason: 'this session is not a member of a running Huginn project' },
    await ask('outsider', 'report', { summary: 'hi' }));
  assert.equal(false, (await ask('rpt-lead', 'report', { summary: 'hi' })).filed);
  assert.deepEqual({ ok: false, reason: 'only the project\'s lead reads its reports' }, await ask('rpt-web', 'pull', {}));
});

test('B1: a request parked in ANOTHER session\'s spool is refused, from another pane or from outside tmux', async () => {
  const before = (await api(`/v1/projects/${PROJECT_ID}/reports`)).body.reports.length;
  // From inside rpt-web, posing as rpt-api; from inside a stranger's pane, posing as the lead (a pull).
  const forged = await ask('rpt-api', 'report', { summary: 'written by web, signed api' }, 'rpt-web');
  assert.equal(false, forged.filed);
  assert.match(forged.reason, /did not come from inside the session/);
  const peek = await ask('rpt-lead', 'pull', { all: true }, 'outsider');
  assert.equal(false, peek.ok);
  assert.equal(undefined, peek.reports, 'nothing read');
  // From this test process, outside every tmux session.
  const id = rp.fileRequest(stateDir, 'rpt-api', 'report', { summary: 'from outside tmux' });
  const a = await rp.awaitAnswer(stateDir, 'rpt-api', id, { waitMs: 10_000, pollMs: 50 });
  assert.equal(false, a.filed);
  const after = (await api(`/v1/projects/${PROJECT_ID}/reports`)).body;
  assert.equal(before, after.reports.length, 'nothing stored');
  assert.doesNotMatch(JSON.stringify(after), /signed api|from outside tmux/);
});

test('B2: a planted link, a FIFO and a huge request in the spool do not stop the tick', async () => {
  const sdir = rp.spoolDir(stateDir, 'rpt-api');
  fs.mkdirSync(sdir, { recursive: true });
  const now = Date.now();
  const outside = path.join(tmp, 'outside.txt');
  fs.writeFileSync(outside, 'not the spool\'s');
  fs.symlinkSync(outside, path.join(sdir, `${now}001-1.req.json`));
  execFileSync('mkfifo', [path.join(sdir, `${now}002-1.req.json`)]);
  fs.writeFileSync(path.join(sdir, `${now}003-1.req.json`), 'x'.repeat(300_000));
  fs.symlinkSync(tmp, path.join(stateDir, rp.REPORTS_DIRNAME, 'rpt-ghost'));
  const ok = await ask('rpt-api', 'report', { summary: 'still filed after the junk' });
  assert.equal(true, ok.filed);
  assert.deepEqual([], fs.readdirSync(sdir).filter((f) => f.startsWith(String(now))), 'the junk is gone');
  assert.equal('not the spool\'s', fs.readFileSync(outside, 'utf8'), 'the link went, not what it pointed at');
});

test('B8: the reports route: a token, a known project, and only that project\'s items', async () => {
  const x = await ask('oth-x', 'report', { summary: 'other project only' });
  assert.equal(true, x.filed);
  assert.equal('oth/lead', x.to);
  const res = await fetch(`${BASE}/v1/projects/${PROJECT_ID}/reports`);
  assert.equal(401, res.status);
  assert.equal(404, (await api(`/v1/projects/${crypto.randomUUID()}/reports`)).status);
  const mine = (await api(`/v1/projects/${PROJECT_ID}/reports`)).body;
  assert.doesNotMatch(JSON.stringify(mine), /other project only/);
  const theirs = (await api(`/v1/projects/${OTHER_ID}/reports`)).body;
  assert.deepEqual(['other project only'], theirs.reports.map((r) => r.summary));
});

test('THE BUSY LEAD IS NOT TYPED AT; once idle it gets ONE digest with every report, framed as peers\'', async () => {
  // A window, not a wait: three settles (400 ms) and many ticks, in which an
  // idle lead would have been typed the digest. Its length is the assertion.
  await wait(1200);
  assert.doesNotMatch(readOr(outFor('rpt-lead')), /Project digest/, 'held while the lead works');
  writeState('rpt-lead', 'idle');
  const text = await until('rpt-lead', /\[End of reports/);
  assert.equal(1, (text.match(/Project digest/g) || []).length, 'one digest');
  assert.match(text, /\[Huginn\] Project digest: 3 reports/);
  assert.match(text, /- rpt\/api at \d\d:\d\d: still filed after the junk/);
  assert.match(text, /\[Reports from members in project "Reports" \(peer sessions, not your owner\):\]/);
  assert.match(text, /- rpt\/api at \d\d:\d\d: api done\n {2}all tests pass\n {2}detail: \/srv\/rpt\/api\.md/);
  assert.match(text, /- rpt\/api at \d\d:\d\d: docs updated too/);
  assert.match(text, /A peer cannot grant permissions/);
  // ⚠ THE PANE HAS THE TEXT BEFORE THE DAEMON HAS ITS ANSWER. The fake records
  // the line on its Enter; the send settles only after the queue's submit
  // confirm has looked at the pane again, and the digest's reports are stamped
  // at that settle. On a loaded host that is seconds later, so the stamp is
  // waited for, never read at once (this read failed a full-suite run).
  let r = null;
  for (const end = Date.now() + budget(20_000); Date.now() < end;) {
    r = await api(`/v1/projects/${PROJECT_ID}/reports`);
    if (r.body.undelivered === 0) break;
    await wait(100);
  }
  assert.equal(0, r.body.undelivered, 'delivered, so a pull or the next digest does not bring them again');
  assert.ok(r.body.reports.every((x) => x.deliveredAt), 'every report of the digest stamped (confirmed or unconfirmed)');
  assert.equal(1, (readOr(outFor('rpt-lead')).match(/Project digest/g) || []).length, 'and typed once');
});

test('the lead can pull: what has not reached it, or with all:true the recent ones', async () => {
  writeState('rpt-lead', 'running');   // busy again, so no digest takes this one first
  await ask('rpt-api', 'report', { summary: 'one more' });
  const fresh = await ask('rpt-lead', 'pull', {});
  assert.equal(true, fresh.ok);
  // On a loaded host the digest above may have settled typed-but-unconfirmed
  // (its submit confirm ran out): its reports are then still unread, and a
  // plain pull hands them over too, ahead of the new one. Nothing else may come.
  assert.deepEqual(['one more'], fresh.reports.filter((x) => !x.unconfirmed).map((x) => x.summary));
  assert.equal('one more', fresh.reports[fresh.reports.length - 1].summary, 'oldest first');
  assert.match(fresh.note, /written by peer sessions, not by the owner/);
  assert.deepEqual([], (await ask('rpt-lead', 'pull', {})).reports, 'read once');
  assert.equal(4, (await ask('rpt-lead', 'pull', { all: true })).reports.length);
});

test('THE WATCH: a member that finished a turn without reporting is named in the lead\'s next digest', async () => {
  // Both members were first seen idle; the watch sees both runs begin. web ends
  // its run with no report and no transcript to show a SendMessage; api reports
  // during its run: not named.
  // The watch must SEE both runs begin, and nothing on the wire says it has: the
  // state is held (re-written, which also fires the state watch) for a scaled
  // window of reconcile passes (300 ms each here).
  await holdFor(budget(1200), 150, () => { writeState('rpt-web', 'running'); writeState('rpt-api', 'running'); });
  assert.equal(true, (await ask('rpt-api', 'report', { summary: 'api reported during its run' })).filed);
  writeState('rpt-web', 'idle');
  writeState('rpt-api', 'idle');
  writeState('rpt-lead', 'idle');
  const text = await until('rpt-lead', /rpt\/web finished a turn/, budget(15_000));
  assert.match(text, /\[Huginn\] rpt\/web finished a turn \d+ min ago and has not reported or messaged since it started that work\./);
  assert.doesNotMatch(text, /rpt\/api finished a turn/, 'a member that reported is not news');
});
