'use strict';
// Train J part 2, J4 check: a hostile look at "the usage sweep, the session
// registry and the transcript checks read off the main thread".
//
// A FINDING fails on the commit it checks and says what a user meets; a GUARD
// passes on it and pins what the move off the main thread must keep. Nothing is
// timed under 500 ms: a FINDING waits on an event (a log line) or on a ceiling
// many seconds wide.
//
// One daemon, with THIS FILE preloaded into it (NODE_OPTIONS --require; with
// J4C_ROOT set, only the hooks at the bottom run, on the main thread). While a
// gate file exists the hooks make the disk misbehave for Claude Code's session
// registry (<claude dir>/sessions) only, and only through fs.promises, so a
// synchronous read of it is untouched:
//   - hang: the FIRST fs.promises.readFile of sessions/hang.json never settles
//     (a read the disk never answers), logged as `hang`;
//   - slow: each fs.promises.readdir of sessions answers J4C_SLOW_MS late (a
//     busy disk), logged as `slow`;
// and every readdirSync of sessions made on the main thread is logged with the
// daemon frames that made it. Scratch folders only; the daemon gets a scratch
// claude dir, data and state dirs and a private tmux socket.
if (process.env.J4C_ROOT) {
  if (require('node:worker_threads').isMainThread) registryHooks();
  return;
}

const { test, before, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const http = require('node:http');
const crypto = require('node:crypto');
const { spawn, execFileSync } = require('node:child_process');
require('./no-owner-contact');
require('./tmux-cleanup');
const { stopDaemon } = require('./stop-daemon');
const ledgerLib = require('../lib/usageledger');

let PORT = 10570 + (process.pid % 20);   // the block's pick; before() moves to a free port of it (./daemon-port)
const { freePortInBlock, ownDaemon } = require('./daemon-port');
const TMUX_SOCK = `huginn-test-j4c-${process.pid}`;
const HEX = String(process.pid).padStart(12, '0');
const uuid = (n) => `0f4e0c00-0000-4000-80${String(n).padStart(2, '0')}-${HEX}`;
const S = {
  lead: { name: `j4clead_${process.pid}`, id: uuid(1) },
  file: { name: `j4cfile_${process.pid}`, id: uuid(2) },
  dangle: { name: `j4cdangle_${process.pid}`, id: uuid(3) },
  dir: { name: `j4cdir_${process.pid}`, id: uuid(4) },
  miss: { name: `j4cmiss_${process.pid}`, id: uuid(5) },
  gone: { name: `j4cgone_${process.pid}`, id: uuid(6) },
};
const PROJECT = uuid(7);
const SLOW_MS = 3000;          // a registry read slower than the memo's two seconds
const MEMO_STALE_MS = 2200;    // NATIVE_REGISTRY_MEMO_MS (2 s) and a margin
const NEVER = 'no transcript recorded for this session yet — the Claude hook fires on the first prompt';
const GONE = 'recorded transcript file is gone';

const run = { child: null, tmp: null, token: '', out: '', log: '', hangGate: '', slowGate: '', claude: '', paths: {} };
const openAsks = new Set();
const wait = (ms) => new Promise((ok) => setTimeout(ok, ms));
const iso = (ms) => new Date(ms).toISOString();
const L = (o) => `${JSON.stringify(o)}\n`;
const usage = (i, o) => ({ input_tokens: i, output_tokens: o, cache_creation_input_tokens: 0, cache_read_input_tokens: 0 });
const user = (ms, content) => L({ type: 'user', timestamp: iso(ms), message: { role: 'user', content } });
const asst = (ms, id, text, u) => L({
  type: 'assistant', timestamp: iso(ms), requestId: `req_j4c_${id}`,
  message: { id: `msg_j4c_${id}`, role: 'assistant', model: 'claude-opus-4-1', content: [{ type: 'text', text }], usage: u },
});

/**
 * One request on its own connection (no kept-alive socket to retry around, so a
 * daemon that died is an error here, never a second try). [ms] is how long it
 * may go unanswered: past it the answer is { status: 'no answer' }.
 */
function api(p, { ms = 60_000 } = {}) {
  return new Promise((resolve) => {
    const t0 = Date.now();
    const ask = { req: null, timer: null };
    const done = (v) => { clearTimeout(ask.timer); openAsks.delete(ask); resolve({ ...v, ms: Date.now() - t0 }); };
    ask.req = http.request({
      host: '127.0.0.1', port: PORT, path: p, method: 'GET', agent: false,
      headers: { Authorization: `Bearer ${run.token}` },
    }, (res) => {
      let text = '';
      res.setEncoding('utf8');
      res.on('data', (c) => { text += c; });
      res.on('end', () => { let body = text; try { body = JSON.parse(text); } catch { /* not JSON */ } done({ status: res.statusCode, body }); });
      res.on('error', (e) => done({ status: `error ${e.code || e.message}`, body: null }));
    });
    ask.timer = setTimeout(() => ask.req.destroy(new Error('j4c: no answer')), ms);
    ask.req.on('error', (e) => done({ status: e.message === 'j4c: no answer' ? 'no answer' : `error ${e.code || e.message}`, body: null }));
    openAsks.add(ask);
    ask.req.end();
  });
}

function tmux(args) { return execFileSync('tmux', ['-L', TMUX_SOCK, ...args], { encoding: 'utf8' }).trim(); }
const logLines = () => fs.readFileSync(run.log, 'utf8').split('\n').filter(Boolean);
const rowsOf = (b) => (Array.isArray(b) ? b : ((b && (b.sessions || b.items)) || []));
const errOf = (b) => (b && typeof b === 'object' ? b.error : b);

async function until(what, fn, ms = 30_000) {
  const end = Date.now() + ms;
  for (;;) {
    if (fn()) return true;
    if (Date.now() > end) throw new Error(`waited ${ms} ms for ${what}`);
    await wait(100);
  }
}

before(async () => {
  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'offloop-j4-check-'));
  run.tmp = tmp;
  run.token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), run.token, { mode: 0o600 });
  for (const d of ['data', 'state', 'claude', 'elsewhere', 'projects-home']) fs.mkdirSync(path.join(tmp, d));
  run.claude = path.join(tmp, 'claude');
  const proj = path.join(run.claude, 'projects', '-tmp-j4c-work');
  fs.mkdirSync(path.join(proj, S.lead.id, 'subagents'), { recursive: true });
  const t0 = Date.now() - 30 * 60 * 1000;
  const P = run.paths;
  P.lead = path.join(proj, `${S.lead.id}.jsonl`);
  fs.writeFileSync(P.lead, user(t0, 'Start.') + asst(t0 + 1000, 'l1', 'Started.', usage(40, 8)));
  fs.writeFileSync(path.join(proj, S.lead.id, 'subagents', 'agent-aj4c.jsonl'),
    user(t0 + 2000, 'Look.') + asst(t0 + 3000, 's1', 'Looked.', usage(90, 20)));
  // Its last record is half written: no newline after it yet.
  P.file = path.join(proj, `${S.file.id}.jsonl`);
  fs.writeFileSync(P.file, user(t0 + 4000, 'Count this.') + asst(t0 + 5000, 'f1', 'Counted.', usage(70, 15))
    + asst(t0 + 6000, 'f2', 'Half.', usage(500, 100)).trimEnd());
  P.dangle = path.join(tmp, 'elsewhere', 'dangling.jsonl');
  fs.symlinkSync(path.join(tmp, 'elsewhere', 'nowhere.jsonl'), P.dangle);
  P.dir = path.join(tmp, 'elsewhere', 'a-directory.jsonl');
  fs.mkdirSync(P.dir);
  P.miss = path.join(tmp, 'elsewhere', 'never-written.jsonl');
  P.gone = path.join(tmp, 'elsewhere', 'gone.jsonl');
  fs.writeFileSync(P.gone, user(t0 + 7000, 'Soon gone.') + user(t0 + 8000, 'Still here.'));

  // Claude Code's registry: the lead's row, and one more file the hang hook can hold.
  const reg = path.join(run.claude, 'sessions');
  fs.mkdirSync(reg);
  fs.writeFileSync(path.join(reg, `${process.pid}.json`), JSON.stringify({
    pid: process.pid, sessionId: S.lead.id, name: 'j4cproj/lead', nameSource: 'user', entrypoint: 'cli', kind: 'interactive', status: 'idle', cwd: '/tmp',
  }));
  fs.writeFileSync(path.join(reg, 'hang.json'), JSON.stringify({ pid: 999999, sessionId: uuid(9), name: 'j4c-other', entrypoint: 'cli', status: 'idle' }));

  // A project whose lead is a live session, so GET /v1/projects joins its members.
  fs.mkdirSync(path.join(tmp, 'data', 'projects'), { recursive: true });
  const now = Math.floor(Date.now() / 1000);
  fs.writeFileSync(path.join(tmp, 'data', 'projects', `${PROJECT}.json`), JSON.stringify({
    id: PROJECT, name: 'Check', slug: 'jfourcheck', kind: 'software', status: 'active', cwd: tmp,
    lead: { role: 'lead', name: S.lead.name, claudeName: 'j4cproj/lead', sessionId: S.lead.id },
    members: [], manifest: { tag: 'jfourcheck', rev: 1, sessions: [] },
    createdAt: now, updatedAt: now, rev: 1,
  }, null, 2));

  for (const k of Object.keys(S)) {
    tmux(['new-session', '-d', '-s', S[k].name, '-c', tmp, '-x', '80', '-y', '24', 'cat >/dev/null']);
    // Stamped after its session exists, as the hook does. A stamp older than the
    // session's birth is a previous session's state, which the daemon drops
    // (ofThisIncarnation): `now` is taken before tmux starts, and on a starved box
    // the second turns over before the last session is made, so that row never
    // showed its session id.
    fs.writeFileSync(path.join(tmp, 'state', S[k].name), JSON.stringify({ state: 'idle', sessionId: S[k].id, transcript: P[k], cwd: tmp, ts: Date.now() }));
  }

  run.log = path.join(tmp, 'j4c.log');
  run.hangGate = path.join(tmp, 'hang.gate');
  run.slowGate = path.join(tmp, 'slow.gate');
  fs.writeFileSync(run.log, '');
  // Another run of this file (another clone, on the same box) may hold this
  // port: the daemon could not listen, and the setup read another's answers.
  PORT = await freePortInBlock(10570, PORT);
  const child = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
    env: {
      ...process.env,
      HUGINN_APPD_PORT: String(PORT),
      HUGINN_APPD_BIND: '127.0.0.1',
      HUGINN_APPD_CLAUDE_DIR: run.claude,
      HUGINN_USAGE_CCUSAGE: '0',
      HUGINN_APPD_DATA: path.join(tmp, 'data'),
      HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
      HUGINN_APPD_STATE_DIR: path.join(tmp, 'state'),
      HUGINN_APPD_WORKDIR: tmp,
      HUGINN_APPD_PROJECTS_DIR: path.join(tmp, 'projects-home'),
      HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
      NODE_OPTIONS: `--require ${__filename}`,
      J4C_ROOT: run.claude,
      J4C_LOG: run.log,
      J4C_HANG_GATE: run.hangGate,
      J4C_SLOW_GATE: run.slowGate,
      J4C_SLOW_MS: String(SLOW_MS),
    },
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  const from = run.out.length;   // nothing of this child is read yet: what it prints starts here
  run.child = child;
  child.stdout.on('data', (b) => { run.out += b; });
  child.stderr.on('data', (b) => { run.out += b; });
  for (let i = 0; i < 300; i++) {
    if ((await api('/v1/ping', { ms: 5000 })).status === 200) break;
    await wait(100);
  }
  await ownDaemon(child, () => run.out.slice(from), PORT);   // what answered is this daemon, or the error says what it printed
  if ((await api('/v1/scratchpads')).status === 401) throw new Error(`port ${PORT} is held by another huginn-appd`);
  // Each row shows its own session id from the first listing on (the listing
  // reads the state files, stamped after their sessions above); one that does
  // not says what the rows showed and when each session was born.
  const end = Date.now() + 60_000;
  for (;;) {
    const rows = rowsOf((await api('/v1/sessions')).body);
    if (Object.values(S).every((s) => rows.some((r) => r.name === s.name && r.claudeSessionId === s.id))) break;
    if (Date.now() > end) {
      throw new Error(`the sessions never showed their state: rows ${JSON.stringify(rows.map((r) => [r.name, r.claudeSessionId]))}, `
        + `born ${tmux(['list-sessions', '-F', '#{session_name}=#{session_created}']).split('\n').join(' ')}`);
    }
    await wait(250);
  }
});

after(async () => {
  for (const a of openAsks) { clearTimeout(a.timer); a.req.destroy(); }
  await stopDaemon(run.child);
  try { tmux(['kill-server']); } catch { /* no server */ }
  if (run.tmp) fs.rmSync(run.tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('GUARD 1 (callers): every call of nativeRegistryEntry and readNativeRegistryAsync is awaited, and neither is passed as a value', () => {
  // An unawaited call answers a Promise: truthy, with no .find and no .get, so
  // `if (nativeRegistryEntry(id))` would always be true.
  const src = fs.readFileSync(path.join(__dirname, '..', 'huginn-appd.js'), 'utf8');
  const bad = [];
  let calls = 0;
  for (const name of ['nativeRegistryEntry', 'readNativeRegistryAsync']) {
    const re = new RegExp(`\\b${name}\\b`, 'g');
    let m;
    while ((m = re.exec(src))) {
      const line = src.slice(src.lastIndexOf('\n', m.index) + 1, src.indexOf('\n', m.index)).trim();
      if (/^(\/\/|\*|\/\*)/.test(line)) continue;
      const head = src.slice(Math.max(0, m.index - 40), m.index);
      if (/async function\s+$/.test(head)) continue;
      if (src[m.index + name.length] !== '(') { bad.push(`as a value: ${line}`); continue; }
      calls += 1;
      if (!/\bawait\s+$/.test(head)) bad.push(`not awaited: ${line}`);
    }
  }
  for (const f of fs.readdirSync(path.join(__dirname, '..', 'lib')).filter((n) => n.endsWith('.js'))) {
    if (/\b(nativeRegistryEntry|readNativeRegistryAsync)\b/.test(fs.readFileSync(path.join(__dirname, '..', 'lib', f), 'utf8'))) bad.push(`reached from lib/${f}`);
  }
  assert.ok(calls >= 7, `found only ${calls} calls: the scan no longer sees them`);
  assert.deepEqual(bad, []);
});

test('GUARD 2 (rows): hasTranscript is fs.existsSync\'s answer for a file, a dangling symlink, a directory and a missing path', async () => {
  const r = await api('/v1/sessions');
  assert.equal(r.status, 200);
  const rows = rowsOf(r.body);
  const got = {};
  const want = {};
  for (const k of ['file', 'dangle', 'dir', 'miss']) {
    const row = rows.find((s) => s.name === S[k].name);
    got[k] = row ? row.hasTranscript : 'not listed';
    want[k] = fs.existsSync(run.paths[k]);
  }
  assert.deepEqual(want, { file: true, dangle: false, dir: true, miss: false }, 'the fixture');
  assert.deepEqual(got, want);
});

test('GUARD 3 (409s): /transcript and /transcript/index answer the same 409 text for a transcript never written and for one gone', async () => {
  const never = [await api(`/v1/sessions/${S.miss.name}/transcript`), await api(`/v1/sessions/${S.miss.name}/transcript/index`)];
  const first = await api(`/v1/sessions/${S.gone.name}/transcript`);
  assert.equal(first.status, 200, 'the transcript is read once while it is there');
  fs.rmSync(run.paths.gone);
  const gone = [await api(`/v1/sessions/${S.gone.name}/transcript`), await api(`/v1/sessions/${S.gone.name}/transcript/index`)];
  assert.deepEqual([...never, ...gone].map((x) => [x.status, errOf(x.body)]), [[409, NEVER], [409, NEVER], [409, GONE], [409, GONE]]);
});

test('GUARD 4 (usage): four sweeps asked at once count each message once, and leave a half-written last line for later', async (t) => {
  const asks = await Promise.all([1, 2, 3, 4].map(() => api('/v1/usage')));
  assert.deepEqual(asks.map((x) => x.status), [200, 200, 200, 200]);
  let r;
  const end = Date.now() + 120_000;
  do {
    r = await api('/v1/usage');
    if (r.status === 200 && r.body && r.body.computedAt && !r.body.stale) break;
    await wait(250);
  } while (Date.now() < end);
  assert.equal(r.status, 200);
  const ledger = ledgerLib.emptyLedger();
  await ledgerLib.sweep(ledger, [path.join(run.claude, 'projects')], { backfillMs: 7 * 86_400_000 });
  const want = JSON.parse(JSON.stringify(ledgerLib.summarize(ledger)));
  t.diagnostic(`daemon ${JSON.stringify(r.body.data).slice(0, 300)}`);
  assert.deepEqual(r.body.data, want);
  // The three whole records (40+90+70 in, 8+20+15 out); the half-written one (500 in, 100 out) waits for its newline.
  const sum = { input: 0, output: 0, messages: 0 };
  for (const day of Object.values(ledger.days)) for (const b of Object.values(day.byModel || {})) for (const k of Object.keys(sum)) sum[k] += b[k] || 0;
  assert.deepEqual(sum, { input: 200, output: 43, messages: 3 });
});

test('FINDING 5 (slow disk): with a registry read slower than the 2 s memo, GET /v1/projects reads the registry on the main thread', async (t) => {
  // listSessions' read installs its rows stamped with the time it BEGAN, so a
  // read that took longer than the memo is stale on arrival, and the projects
  // routes' synchronous readNativeRegistry() (non-forced) reads it all again,
  // on the loop, on exactly the disk where that costs most.
  fs.writeFileSync(run.log, '');
  fs.writeFileSync(run.slowGate, '');
  let r;
  try {
    await wait(MEMO_STALE_MS);
    r = await api('/v1/projects');
  } finally { fs.rmSync(run.slowGate, { force: true }); }
  const lines = logLines();
  const known = /conversationRunning|queueAddressRename|queuedRenameOvertaken/;   // the three forced readers J4 left synchronous on purpose
  const onLoop = lines.filter((l) => l.startsWith('readdirSync sessions') && !known.test(l));
  t.diagnostic(`/v1/projects ${r.status} in ${r.ms} ms; logged:\n${lines.join('\n')}`);
  await wait(SLOW_MS + 500);   // the slowed reads still out finish before the next test
  assert.equal(r.status, 200);
  assert.ok((r.body.projects || []).some((p) => p.id === PROJECT), 'the project is listed');
  assert.ok(lines.includes('slow'), 'the registry read off the loop was slowed');
  assert.deepEqual(onLoop, [], 'the registry read on the main thread by a request');
});

test('FINDING 6 (a read that never settles): one registry read the disk never answers holds every later session list for good', async (t) => {
  // One read out at a time, and no bound on it: a stale memo, a forced read and
  // nativeRegistryEntry all wait on the read out. lib/statefile.js bounds the
  // same kind of read: one retry after RETRY_AFTER_MS (5 s), at most one stale read.
  fs.writeFileSync(run.log, '');
  fs.writeFileSync(run.hangGate, '');
  let r;
  try {
    await wait(MEMO_STALE_MS);
    api('/v1/sessions', { ms: 120_000 });   // a listing that begins the read (a tick may begin it first)
    await until('the registry read to hang', () => logLines().includes('hang'));
    await wait(MEMO_STALE_MS);
    r = await api('/v1/sessions', { ms: 25_000 });
  } finally { fs.rmSync(run.hangGate, { force: true }); }
  t.diagnostic(`/v1/sessions after the hang: ${r.status} in ${r.ms} ms; /v1/ping ${(await api('/v1/ping', { ms: 5000 })).status}`);
  assert.equal(r.status, 200, 'the session list never answers once one registry read hangs (and the ticks that list sessions wait behind it)');
});

// The daemon side of this file (see the top): installed only when J4C_ROOT is set.
function registryHooks() {
  const fsx = require('node:fs');
  const px = require('node:path');
  const reg = px.join(process.env.J4C_ROOT, 'sessions');
  const hangFile = px.join(reg, 'hang.json');
  const logFile = process.env.J4C_LOG;
  const hangGate = process.env.J4C_HANG_GATE;
  const slowGate = process.env.J4C_SLOW_GATE;
  const slowMs = Number(process.env.J4C_SLOW_MS) || 3000;
  const real = { readdirSync: fsx.readdirSync, existsSync: fsx.existsSync, appendFileSync: fsx.appendFileSync };
  const preal = { readFile: fsx.promises.readFile, open: fsx.promises.open, readdir: fsx.promises.readdir };
  const creal = { readFile: fsx.readFile, readdir: fsx.readdir };
  const str = (p) => (typeof p === 'string' ? p : (Buffer.isBuffer(p) ? p.toString() : '')).replace(/[\\/]+$/, '');
  const note = (line) => { try { real.appendFileSync(logFile, `${line}\n`); } catch { /* best effort */ } };
  const frames = () => String(new Error().stack || '').split('\n').slice(3)
    .filter((l) => /huginn-appd\.js|[\\/]lib[\\/]/.test(l)).slice(0, 8)
    .map((l) => l.trim().replace(/^at /, '').replace(/\(.*[\\/]/, '(')).join(' < ');
  // The first read of hang.json while the gate is there, by whichever off-loop
  // call a reader uses (a fix may read it another way), never answers.
  let hung = false;
  const hangNow = (p) => {
    if (hung || str(p) !== hangFile || !real.existsSync(hangGate)) return false;
    hung = true;
    note('hang');
    return true;
  };
  const slowNow = (p) => {
    if (str(p) !== reg || !real.existsSync(slowGate)) return false;
    note('slow');
    return true;
  };
  fsx.promises.readFile = function readFile(p, ...a) { return hangNow(p) ? new Promise(() => { }) : preal.readFile(p, ...a); };
  fsx.promises.open = function open(p, ...a) { return hangNow(p) ? new Promise(() => { }) : preal.open(p, ...a); };
  fsx.readFile = function readFile(p, ...a) { if (!hangNow(p)) creal.readFile(p, ...a); };
  fsx.promises.readdir = function readdir(p, ...a) {
    return slowNow(p) ? new Promise((ok) => setTimeout(ok, slowMs)).then(() => preal.readdir(p, ...a)) : preal.readdir(p, ...a);
  };
  fsx.readdir = function readdir(p, ...a) {
    if (slowNow(p)) setTimeout(() => creal.readdir(p, ...a), slowMs);
    else creal.readdir(p, ...a);
  };
  fsx.readdirSync = function readdirSync(p, ...a) {
    if (str(p) === reg) note(`readdirSync sessions :: ${frames()}`);
    return real.readdirSync.call(this, p, ...a);
  };
}
