'use strict';
// Train J part 2, J4 check 2: a hostile look at the J4 fix ("a registry read or
// a usage-sweep read that never returns is bounded; a stall is noted once; the
// projects routes take the listing's registry rows").
//
// A FINDING fails on the commit it checks and says what a user meets; a GUARD
// passes on it and pins what the fix must keep. Nothing is timed under 500 ms:
// the tests wait on events (log lines, records) with ceilings many seconds wide.
//
// One daemon, with THIS FILE preloaded into it (NODE_OPTIONS --require; with
// J4C2_ROOT set, only the hooks at the bottom run, on the main thread). While a
// gate file exists, through fs.promises only (a synchronous read is untouched):
//   - hold: every readFile of <claude>/sessions/hang.json waits, logged `hold`,
//     until the gate `release` exists: then each is read for real (a disk that
//     hangs on Claude Code's session registry, and comes back);
//   - slow: each readdir of <claude>/sessions answers J4C2_SLOW_MS late (`slow`);
//   - usage: every open of a transcript named stuck.jsonl never settles
//     (`usage-stuck`): one file on a disk that never answers;
// and every readdirSync of <claude>/sessions on the main thread is logged with
// the daemon frames that made it. Scratch folders only; the daemon gets a
// scratch claude dir, data and state dirs and a private tmux socket.
if (process.env.J4C2_ROOT) {
  if (require('node:worker_threads').isMainThread) diskHooks();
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

let PORT = 10550 + (process.pid % 20);   // the block's pick; startDaemon() moves to a free port of it (./daemon-port)
const { freePortInBlock, ownDaemon } = require('./daemon-port');
const TMUX_SOCK = `huginn-test-j4c2-${process.pid}`;
const HEX = String(process.pid).padStart(12, '0');
const uuid = (n) => `0f4e0c20-0000-4000-80${String(n).padStart(2, '0')}-${HEX}`;
const S = {
  lead: { name: `j4c2-lead-${process.pid}`, id: uuid(1) },
  adopt: { name: `j4c2-adopt-${process.pid}`, id: uuid(2) },
  adopt2: { name: `j4c2-adoptb-${process.pid}`, id: uuid(3) },
};
const PROJECT = uuid(7);
const OWN = 'j4c2-own-name';         // the peer name the first adopted session registered under
const OWN2 = 'j4c2-own-name-two';    // and the second's
const SLOW_MS = 3000;                // a registry read slower than the memo's two seconds
const MEMO_STALE_MS = 2200;          // NATIVE_REGISTRY_MEMO_MS (2 s) and a margin
const KNOWN = /conversationRunning|queueAddressRename|queuedRenameOvertaken/;   // the forced readers J4 left synchronous on purpose

const run = { child: null, tmp: null, token: '', out: '', log: '', gates: '', claude: '', proj: '' };
const openAsks = new Set();
const wait = (ms) => new Promise((ok) => setTimeout(ok, ms));
const iso = (ms) => new Date(ms).toISOString();
const L = (o) => `${JSON.stringify(o)}\n`;
const usage = (i, o) => ({ input_tokens: i, output_tokens: o, cache_creation_input_tokens: 0, cache_read_input_tokens: 0 });
const user = (ms, content) => L({ type: 'user', timestamp: iso(ms), message: { role: 'user', content } });
const asst = (ms, id, text, u) => L({
  type: 'assistant', timestamp: iso(ms), requestId: `req_j4c2_${id}`,
  message: { id: `msg_j4c2_${id}`, role: 'assistant', model: 'claude-opus-4-1', content: [{ type: 'text', text }], usage: u },
});

/** One request on its own connection, never retried; past [ms] unanswered it is { status: 'no answer' }. */
function api(p, { ms = 60_000, method = 'GET', body = null } = {}) {
  return new Promise((resolve) => {
    const t0 = Date.now();
    const ask = { req: null, timer: null };
    const done = (v) => { clearTimeout(ask.timer); openAsks.delete(ask); resolve({ ...v, ms: Date.now() - t0 }); };
    ask.req = http.request({
      host: '127.0.0.1', port: PORT, path: p, method, agent: false,
      headers: { Authorization: `Bearer ${run.token}`, ...(body ? { 'Content-Type': 'application/json' } : {}) },
    }, (res) => {
      let text = '';
      res.setEncoding('utf8');
      res.on('data', (c) => { text += c; });
      res.on('end', () => { let b = text; try { b = JSON.parse(text); } catch { /* not JSON */ } done({ status: res.statusCode, body: b }); });
      res.on('error', (e) => done({ status: `error ${e.code || e.message}`, body: null }));
    });
    ask.timer = setTimeout(() => ask.req.destroy(new Error('j4c2: no answer')), ms);
    ask.req.on('error', (e) => done({ status: e.message === 'j4c2: no answer' ? 'no answer' : `error ${e.code || e.message}`, body: null }));
    openAsks.add(ask);
    ask.req.end(body ? JSON.stringify(body) : undefined);
  });
}

function tmux(args) { return execFileSync('tmux', ['-L', TMUX_SOCK, ...args], { encoding: 'utf8' }).trim(); }
const gate = (n) => path.join(run.gates, n);
const logLines = () => fs.readFileSync(run.log, 'utf8').split('\n').filter(Boolean);
const said = (s) => run.out.split(s).length - 1;
const rowsOf = (b) => (Array.isArray(b) ? b : ((b && (b.sessions || b.items)) || []));
const todayIn = (b) => (b && b.data && b.data.today ? b.data.today.inputTokens || 0 : 0);
function writeRow(file, sessionId, name) {
  fs.writeFileSync(path.join(run.claude, 'sessions', file), JSON.stringify({
    pid: process.pid, sessionId, name, nameSource: 'user', entrypoint: 'cli', kind: 'interactive', status: 'idle', cwd: '/tmp',
  }));
}
/** Every scalar a row says under a name, a role, a session id, a status or liveness, in order. */
function said4(x, out = []) {
  const keys = new Set(['name', 'claudeName', 'claudeNameNative', 'role', 'sessionId', 'status', 'alive', 'entrypoint', 'state']);
  if (Array.isArray(x)) { for (const v of x) said4(v, out); return out; }
  if (x && typeof x === 'object') {
    for (const [k, v] of Object.entries(x)) {
      if (keys.has(k) && (v === null || typeof v !== 'object')) out.push(`${k}=${v}`); else said4(v, out);
    }
  }
  return out;
}

async function until(what, fn, ms = 60_000, every = 250) {
  const end = Date.now() + ms;
  for (;;) {
    if (await fn()) return;
    if (Date.now() > end) throw new Error(`waited ${ms} ms for ${what}`);
    await wait(every);
  }
}

before(async () => {
  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'offloop-j4-check2-'));
  run.tmp = tmp;
  run.token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), run.token, { mode: 0o600 });
  for (const d of ['data', 'state', 'claude', 'gates', 'projects-home']) fs.mkdirSync(path.join(tmp, d));
  run.claude = path.join(tmp, 'claude');
  run.gates = path.join(tmp, 'gates');
  run.proj = path.join(run.claude, 'projects', '-tmp-j4c2-work');
  fs.mkdirSync(run.proj, { recursive: true });
  const t0 = Date.now() - 30 * 60 * 1000;
  const leadFile = path.join(run.proj, `${S.lead.id}.jsonl`);
  fs.writeFileSync(leadFile, user(t0, 'Start.') + asst(t0 + 1000, 'l1', 'Started.', usage(40, 8)));
  fs.mkdirSync(path.join(run.claude, 'sessions'));
  writeRow(`${process.pid}.json`, S.lead.id, 'j4c2proj/lead');
  fs.writeFileSync(path.join(run.claude, 'sessions', 'hang.json'), JSON.stringify({ pid: 999999, sessionId: uuid(9), name: 'j4c2-other', entrypoint: 'cli', status: 'idle' }));

  fs.mkdirSync(path.join(tmp, 'data', 'projects'), { recursive: true });
  const now = Math.floor(Date.now() / 1000);
  fs.writeFileSync(path.join(tmp, 'data', 'projects', `${PROJECT}.json`), JSON.stringify({
    id: PROJECT, name: 'Check two', slug: 'jfourchecktwo', kind: 'software', status: 'active', cwd: tmp,
    lead: { role: 'lead', name: S.lead.name, claudeName: 'j4c2proj/lead', sessionId: S.lead.id },
    members: [], manifest: { tag: 'jfourchecktwo', rev: 1, sessions: [] },
    createdAt: now, updatedAt: now, rev: 1,
  }, null, 2));
  for (const k of Object.keys(S)) {
    tmux(['new-session', '-d', '-s', S[k].name, '-c', tmp, '-x', '80', '-y', '24', 'cat >/dev/null']);
    // Stamped after its session exists, as the hook does: a stamp older than the
    // session's birth is a previous session's state, which the daemon drops, and
    // on a starved box the second can turn over before the last session is made.
    fs.writeFileSync(path.join(tmp, 'state', S[k].name), JSON.stringify({
      state: 'idle', sessionId: S[k].id, transcript: k === 'lead' ? leadFile : null, cwd: tmp,
      ts: Math.floor(Date.now() / 1000),
    }));
  }

  run.log = path.join(tmp, 'j4c2.log');
  fs.writeFileSync(run.log, '');
  await startDaemon();
  // The session state files are read in the background; wait until each row has its own.
  await until('the sessions to show their state', async () => {
    const rows = rowsOf((await api('/v1/sessions')).body);
    return Object.values(S).every((s) => rows.some((r) => r.name === s.name && r.claudeSessionId === s.id));
  });
});

/** The test daemon on the scratch dirs with this file preloaded; resolves once it answers. */
async function startDaemon() {
  const tmp = run.tmp;
  // Another run of this file (another clone, on the same box) may hold this
  // port: the daemon could not listen, and the setup read another's answers.
  PORT = await freePortInBlock(10550, PORT);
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
      J4C2_ROOT: run.claude,
      J4C2_LOG: run.log,
      J4C2_GATES: run.gates,
      J4C2_SLOW_MS: String(SLOW_MS),
    },
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  const from = run.out.length;   // nothing of this child is read yet: what it prints starts here (a restart keeps the last one's lines)
  run.child = child;
  child.stdout.on('data', (b) => { run.out += b; });
  child.stderr.on('data', (b) => { run.out += b; });
  for (let i = 0; i < 300; i++) {
    if ((await api('/v1/ping', { ms: 5000 })).status === 200) break;
    await wait(100);
  }
  await ownDaemon(child, () => run.out.slice(from), PORT);   // what answered is this daemon, or the error says what it printed
  if ((await api('/v1/scratchpads')).status === 401) throw new Error(`port ${PORT} is held by another huginn-appd`);
}

after(async () => {
  try { fs.writeFileSync(gate('release'), ''); } catch { /* gone */ }
  for (const a of openAsks) { clearTimeout(a.timer); a.req.destroy(); }
  await stopDaemon(run.child);
  try { tmux(['kill-server']); } catch { /* no server */ }
  if (run.tmp) fs.rmSync(run.tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('GUARD 1 (late answers): a pass given up keeps nothing; a late open is closed once, a late read\'s handle once; the reads given up stop counting when they answer', { timeout: 120_000 }, async () => {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'offloop-j4-check2-late-'));
  const realOpen = fs.promises.open;
  const base = ledgerLib.stuckReads();
  const closes = { lateOpen: 0, lateRead: 0 };
  const opts = { backfillMs: 7 * 86_400_000, readMs: 1000 };
  const back = () => until('the reads given up to answer', () => ledgerLib.stuckReads() === base, 30_000, 25);
  try {
    const proj = path.join(root, '-tmp-j4c2-late');
    fs.mkdirSync(proj, { recursive: true });
    const file = path.join(proj, 'late.jsonl');
    const t0 = Date.now() - 3_600_000;
    fs.writeFileSync(file, user(t0, 'Late.') + asst(t0 + 1000, 'late1', 'Late.', usage(31, 3)));
    const clean = ledgerLib.emptyLedger();
    await ledgerLib.sweep(clean, [root], opts);
    const wrap = async (p, a, kind, slowRead) => {
      const fh = await realOpen.call(fs.promises, p, ...a);
      if (p !== file) return { fh };
      const close = fh.close.bind(fh);
      fh.close = () => { closes[kind] += 1; return close(); };
      if (slowRead) {
        const read = fh.read.bind(fh);
        let answer;
        fh.read = (...r) => new Promise((ok, no) => { answer = () => read(...r).then(ok, no); });
        return { fh, answer: () => answer() };
      }
      return { fh };
    };
    // An open that answers only after the bound.
    let answerOpen;
    fs.promises.open = (p, ...a) => (p !== file ? realOpen.call(fs.promises, p, ...a)
      : new Promise((ok) => { answerOpen = () => wrap(p, a, 'lateOpen', false).then(({ fh }) => ok(fh)); }));
    const ledger = ledgerLib.emptyLedger();
    const r1 = await ledgerLib.sweep(ledger, [root], opts);
    assert.equal(r1.stuck, file, 'given up at the open');
    assert.equal(ledgerLib.stuckReads(), base + 1);
    answerOpen();
    await back();
    // A read that answers only after the bound.
    let answerRead;
    fs.promises.open = async (p, ...a) => { const w = await wrap(p, a, 'lateRead', true); if (w.answer) answerRead = w.answer; return w.fh; };
    const r2 = await ledgerLib.sweep(ledger, [root], opts);
    assert.equal(r2.stuck, file, 'given up at the read');
    answerRead();
    await back();
    fs.promises.open = realOpen;
    await wait(200);
    assert.deepEqual({ files: Object.keys(ledger.files), days: Object.keys(ledger.days) }, { files: [], days: [] }, 'nothing of a pass given up');
    assert.deepEqual(closes, { lateOpen: 1, lateRead: 1 }, 'each handle closed exactly once');
    const r3 = await ledgerLib.sweep(ledger, [root], opts);
    assert.equal(r3.stuck, undefined);
    assert.deepEqual(ledgerLib.summarize(ledger), ledgerLib.summarize(clean), 'the next pass counts it once');
  } finally {
    fs.promises.open = realOpen;
    fs.rmSync(root, { recursive: true, force: true });
  }
});

test('GUARD 2 (F5 by id): GET /v1/projects/<id> with a registry read slower than its memo reads nothing on the main thread and answers the same rows', async (t) => {
  await wait(MEMO_STALE_MS);
  const calm = await api(`/v1/projects/${PROJECT}`);
  fs.writeFileSync(run.log, '');
  fs.writeFileSync(gate('slow'), '');
  let r;
  try {
    await wait(MEMO_STALE_MS);
    r = await api(`/v1/projects/${PROJECT}`);
  } finally { fs.rmSync(gate('slow'), { force: true }); }
  const lines = logLines();
  const onLoop = lines.filter((l) => l.startsWith('readdirSync sessions') && !KNOWN.test(l));
  t.diagnostic(`calm ${calm.status}, slow ${r.status} in ${r.ms} ms; logged:\n${lines.join('\n')}\nrow: ${said4(r.body && r.body.row).join(' ')}`);
  await wait(SLOW_MS + 500);   // the slowed reads still out finish before the next test
  assert.deepEqual([calm.status, r.status], [200, 200]);
  assert.ok(lines.includes('slow'), 'the registry read off the loop was slowed');
  assert.deepEqual(onLoop, [], 'the registry read on the main thread by the request');
  assert.ok(said4(calm.body.row).length > 0, 'the row says something to compare');
  assert.deepEqual(said4(r.body.row), said4(calm.body.row));
});

test('FINDING 3 (adopt, registry stuck): a session adopted while both registry reads are stuck is recorded under a peer name it does not have', async (t) => {
  // nativeRegistryEntry's forced re-read answers null when no fresh read can be
  // had, and the adopt route takes that null for "no row": it writes
  // <slug>/<role> as the member's Claude name (claudeNameNative false), the
  // address routes-projects-members says nothing can deliver to.
  const given = said('has not returned in');
  fs.writeFileSync(gate('hold'), '');
  await wait(MEMO_STALE_MS);
  api('/v1/sessions', { ms: 120_000 });   // a listing that begins a read (a tick may begin one first)
  await until('both registry reads to be given up', () => said('has not returned in') >= given + 2, 60_000);
  writeRow('adopt.json', S.adopt.id, OWN);   // the session registers while the disk hangs
  const r = await api(`/v1/projects/${PROJECT}/members`, { method: 'POST', body: { role: 'firmware', name: S.adopt.name } });
  const m = r.body && r.body.member;
  t.diagnostic(`adopt ${r.status}: ${JSON.stringify(m || r.body)}; holds ${logLines().filter((l) => l === 'hold').length}`);
  assert.ok(r.status !== 201 || (m && m.claudeName === OWN && m.claudeNameNative === true),
    `adopted as ${m && m.claudeName} (claudeNameNative ${m && m.claudeNameNative}) though it registered as ${OWN}`);
});

test('GUARD 4 (recovery): when the stuck registry reads come back, reads start again: the listing shows what registered meanwhile, and an adopt reads the peer name', async (t) => {
  writeRow('adopt2.json', S.adopt2.id, OWN2);
  fs.rmSync(gate('hold'), { force: true });
  fs.writeFileSync(gate('release'), '');
  let row = null;
  await until('the listing to read the registry again', async () => {
    row = rowsOf((await api('/v1/sessions')).body).find((s) => s.name === S.adopt.name) || null;
    return !!row && row.peerName === OWN;
  });
  const r = await api(`/v1/projects/${PROJECT}/members`, { method: 'POST', body: { role: 'docs', name: S.adopt2.name } });
  const m = r.body && r.body.member;
  t.diagnostic(`adopt ${r.status}: ${JSON.stringify(m || r.body)}`);
  assert.equal(r.status, 201);
  assert.deepEqual({ claudeName: m.claudeName, native: m.claudeNameNative }, { claudeName: OWN2, native: true });
});

test('GUARD 5 (stop mid-pass): a daemon stopped while a sweep is inside a transcript, started again, has the ledger of one clean sweep', { timeout: 300_000 }, async (t) => {
  const old = Date.now() - 2 * 3_600_000;
  let text = '';
  for (let i = 0; text.length < 300 * 1024; i++) text += asst(old + i * 100, `big${i}`, 'x'.repeat(700), usage(10 + (i % 7), 1));
  fs.writeFileSync(path.join(run.proj, 'big.jsonl'), text);   // more than one read's worth (256 KB)
  fs.writeFileSync(gate('midpass'), '');
  const held = () => logLines().filter((l) => l === 'midpass-held').length;
  const h0 = held();
  // A request starts a sweep once the last is a minute old (USAGE_SWEEP_TTL_MS).
  await until('a sweep to be held inside the big transcript', async () => { await api('/v1/usage'); return held() > h0; }, 150_000, 250);
  await stopDaemon(run.child);   // SIGTERM, the pass held at its second read, well inside the 5 s bound
  fs.rmSync(gate('midpass'), { force: true });
  const gaveUp = said('sweep gave up at');
  await startDaemon();
  let r;
  await until('the started daemon to sweep', async () => { r = await api('/v1/usage'); return r.status === 200 && r.body && r.body.computedAt && !r.body.stale; }, 150_000, 250);
  const clean = ledgerLib.emptyLedger();
  await ledgerLib.sweep(clean, [path.join(run.claude, 'projects')], { backfillMs: 7 * 86_400_000 });
  t.diagnostic(`given up before the stop: ${gaveUp}; held reads ${held()}`);
  assert.deepEqual(r.body.data, JSON.parse(JSON.stringify(ledgerLib.summarize(clean))));
});

test('FINDING 6 (usage, one stuck transcript): after two sweeps give up at one transcript that never answers, no sweep starts again: a transcript written later is never counted', { timeout: 300_000 }, async (t) => {
  // sweepUsage starts nothing while usageledger.stuckReads() >= 2, and every
  // sweep ends at the first file it gives up, so the same file is given up by
  // the next sweep too: two sweeps, and usage stops for every file for good,
  // while /v1/usage says the sweep goes on at the next one.
  const gaveUp = said('sweep gave up at');
  fs.writeFileSync(gate('usage'), '');
  const now = Date.now();
  fs.writeFileSync(path.join(run.proj, 'stuck.jsonl'), user(now - 60_000, 'Stuck.') + asst(now - 50_000, 'st1', 'Stuck.', usage(11, 1)));
  for (const n of [1, 2]) {
    await until(`sweep ${n} to give up`, async () => { await api('/v1/usage'); return said('sweep gave up at') >= gaveUp + n; }, 150_000, 500);
  }
  const before = todayIn((await api('/v1/usage')).body);
  fs.writeFileSync(path.join(run.proj, `${uuid(8)}.jsonl`), user(Date.now() - 20_000, 'Fresh.') + asst(Date.now() - 10_000, 'fr1', 'Fresh.', usage(4242, 2)));
  let r;
  const end = Date.now() + 25_000;
  do {
    r = await api('/v1/usage');
    if (todayIn(r.body) >= before + 4242) break;
    await wait(500);
  } while (Date.now() < end);
  t.diagnostic(`/v1/usage: stale ${r.body && r.body.stale}, error ${JSON.stringify(r.body && r.body.error)}, computedAt ${r.body && r.body.computedAt}, today in ${todayIn(r.body)} (before ${before}); stuck opens ${logLines().filter((l) => l === 'usage-stuck').length}; gave up ${said('sweep gave up at') - gaveUp}`);
  assert.ok(todayIn(r.body) >= before + 4242, 'the transcript written after the second give-up is never counted: usage is frozen');
});

// The daemon side of this file (see the top): installed only when J4C2_ROOT is set.
function diskHooks() {
  const fsx = require('node:fs');
  const px = require('node:path');
  const root = process.env.J4C2_ROOT;
  const reg = px.join(root, 'sessions');
  const hangFile = px.join(reg, 'hang.json');
  const logFile = process.env.J4C2_LOG;
  const gateOn = (n) => fsx.existsSync(px.join(process.env.J4C2_GATES, n));
  const slowMs = Number(process.env.J4C2_SLOW_MS) || 3000;
  const real = { readdirSync: fsx.readdirSync, appendFileSync: fsx.appendFileSync };
  const preal = { readFile: fsx.promises.readFile, open: fsx.promises.open, readdir: fsx.promises.readdir };
  const str = (p) => (typeof p === 'string' ? p : (Buffer.isBuffer(p) ? p.toString() : '')).replace(/[\\/]+$/, '');
  const note = (line) => { try { real.appendFileSync(logFile, `${line}\n`); } catch { /* best effort */ } };
  const frames = () => String(new Error().stack || '').split('\n').slice(3)
    .filter((l) => /huginn-appd\.js|[\\/]lib[\\/]/.test(l)).slice(0, 8)
    .map((l) => l.trim().replace(/^at /, '').replace(/\(.*[\\/]/, '(')).join(' < ');
  let held = [];
  setInterval(() => {
    if (!held.length || !gateOn('release')) return;
    const go = held;
    held = [];
    for (const h of go) preal.readFile(h.p, ...h.a).then(h.ok, h.no);
  }, 200).unref();
  fsx.promises.readFile = function readFile(p, ...a) {
    if (str(p) === hangFile && gateOn('hold')) {
      note('hold');
      return new Promise((ok, no) => { held.push({ p, a, ok, no }); });
    }
    return preal.readFile(p, ...a);
  };
  fsx.promises.open = function open(p, ...a) {
    const s = str(p);
    if (s.startsWith(root + px.sep) && px.basename(s) === 'big.jsonl' && gateOn('midpass')) {
      // Its second read never answers: the daemon is stopped with the pass inside the file.
      return preal.open(p, ...a).then((fh) => {
        const read = fh.read.bind(fh);
        let n = 0;
        fh.read = (...r) => { if (++n !== 2) return read(...r); note('midpass-held'); return new Promise(() => { }); };
        return fh;
      });
    }
    if (s.startsWith(root + px.sep) && px.basename(s) === 'stuck.jsonl' && gateOn('usage')) {
      note('usage-stuck');
      return new Promise(() => { });
    }
    return preal.open(p, ...a);
  };
  fsx.promises.readdir = function readdir(p, ...a) {
    if (str(p) === reg && gateOn('slow')) {
      note('slow');
      return new Promise((ok) => setTimeout(ok, slowMs)).then(() => preal.readdir(p, ...a));
    }
    return preal.readdir(p, ...a);
  };
  fsx.readdirSync = function readdirSync(p, ...a) {
    if (str(p) === reg) note(`readdirSync sessions :: ${frames()}`);
    return real.readdirSync.call(this, p, ...a);
  };
}
