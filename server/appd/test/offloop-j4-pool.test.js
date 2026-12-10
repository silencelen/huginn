'use strict';
// Train J part 2, J4: libuv's thread pool. The usage sweep may leave 2 reads it
// gave up, and the session registry 2 stuck reads, each holding one of the
// pool's threads on a disk that hangs; with Node's default of 4 every other
// fs.promises call of the daemon would wait behind them. The daemon raises the
// pool when the environment did not size it (huginn-appd.js, at the top).
//
// One daemon, with THIS FILE preloaded into it (NODE_OPTIONS --require; with
// J4P_ROOT set, only the hooks at the bottom run, on the main thread). While the
// gate `pool` exists and `free` does not, fs.promises.readFile of
// <claude>/sessions/pool.json and fs.promises.stat of a transcript under
// <claude>/projects/-tmp-j4p-stuck first read a FIFO: its open(2) waits on a
// pool thread until a writer opens it, as a read on a disk that hangs does
// (a stub in JS would hold no thread). Nothing is timed: the test waits on the
// hooks' log lines and on the answers. J4P_POOL_SIZE=4 starts the daemon with
// the pool sized by its environment, which shows what the raise is for.

if (process.env.J4P_ROOT) {
  if (require('node:worker_threads').isMainThread) poolHooks();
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
const { freePortInBlock, ownDaemon } = require('./daemon-port');

let PORT = 18420 + (process.pid % 20);   // the block's pick; before() moves to a free port of it (./daemon-port)
const TMUX_SOCK = `huginn-test-j4p-${process.pid}`;
const HEX = String(process.pid).padStart(12, '0');
const uuid = (n) => `0f4e0c40-0000-4000-80${String(n).padStart(2, '0')}-${HEX}`;
const LEAD = { name: `j4p-lead-${process.pid}`, id: uuid(1) };

const run = { child: null, tmp: null, token: '', out: '', log: '', gates: '', fifo: '' };
const openAsks = new Set();
const wait = (ms) => new Promise((ok) => { setTimeout(ok, ms); });
const iso = (ms) => new Date(ms).toISOString();
const L = (o) => `${JSON.stringify(o)}\n`;
const rowsOf = (b) => (Array.isArray(b) ? b : ((b && (b.sessions || b.items)) || []));
const holds = (kind) => fs.readFileSync(run.log, 'utf8').split('\n').filter((l) => l === kind).length;
const gate = (n) => path.join(run.gates, n);

/** One request on its own connection, never retried; past [ms] unanswered it is { status: 'no answer' }. */
function api(p, { ms = 60_000 } = {}) {
  return new Promise((resolve) => {
    const ask = { req: null, timer: null };
    const done = (v) => { clearTimeout(ask.timer); openAsks.delete(ask); resolve(v); };
    ask.req = http.request({ host: '127.0.0.1', port: PORT, path: p, agent: false, headers: { Authorization: `Bearer ${run.token}` } }, (res) => {
      let text = '';
      res.setEncoding('utf8');
      res.on('data', (c) => { text += c; });
      res.on('end', () => { let b = text; try { b = JSON.parse(text); } catch { /* not JSON */ } done({ status: res.statusCode, body: b }); });
      res.on('error', (e) => done({ status: `error ${e.code || e.message}`, body: null }));
    });
    ask.timer = setTimeout(() => ask.req.destroy(new Error('j4p: no answer')), ms);
    ask.req.on('error', (e) => done({ status: e.message === 'j4p: no answer' ? 'no answer' : `error ${e.code || e.message}`, body: null }));
    openAsks.add(ask);
    ask.req.end();
  });
}

async function until(what, fn, ms, every = 500) {
  const end = Date.now() + ms;
  for (;;) {
    if (await fn()) return;
    if (Date.now() > end) throw new Error(`waited ${ms} ms for ${what}`);
    await wait(every);
  }
}

/** The gate off, then every read waiting on the FIFO answered (end of file), until no reader is left. */
async function release() {
  if (!run.gates) return;
  try { fs.writeFileSync(gate('free'), ''); } catch { /* gone */ }
  for (let i = 0; i < 100; i++) {
    let fd;
    try { fd = fs.openSync(run.fifo, fs.constants.O_WRONLY | fs.constants.O_NONBLOCK); } catch { return; }   // ENXIO: no reader
    fs.closeSync(fd);
    await wait(100);
  }
}

before(async () => {
  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'offloop-j4-pool-'));
  run.tmp = tmp;
  run.token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), run.token, { mode: 0o600 });
  for (const d of ['data', 'state', 'claude', 'gates', 'projects-home']) fs.mkdirSync(path.join(tmp, d));
  run.gates = path.join(tmp, 'gates');
  run.fifo = path.join(run.gates, 'pool.fifo');
  execFileSync('mkfifo', [run.fifo]);
  const claude = path.join(tmp, 'claude');
  const work = path.join(claude, 'projects', '-tmp-j4p-work');
  const stuck = path.join(claude, 'projects', '-tmp-j4p-stuck');
  fs.mkdirSync(work, { recursive: true });
  fs.mkdirSync(stuck, { recursive: true });
  const t0 = Date.now() - 60_000;
  const usage = { input_tokens: 10, output_tokens: 2, cache_creation_input_tokens: 0, cache_read_input_tokens: 0 };
  const lines = (id) => L({ type: 'user', timestamp: iso(t0), message: { role: 'user', content: 'Start.' } })
    + L({ type: 'assistant', timestamp: iso(t0 + 1000), requestId: `req_j4p_${id}`, message: { id: `msg_j4p_${id}`, role: 'assistant', model: 'claude-opus-4-1', content: [{ type: 'text', text: 'Started.' }], usage } });
  const leadFile = path.join(work, `${LEAD.id}.jsonl`);
  fs.writeFileSync(leadFile, lines('lead'));
  for (const n of ['a', 'b', 'c']) fs.writeFileSync(path.join(stuck, `${n}.jsonl`), lines(n));
  fs.mkdirSync(path.join(claude, 'sessions'));
  const row = (sessionId, name, pid) => JSON.stringify({ pid, sessionId, name, nameSource: 'user', entrypoint: 'cli', kind: 'interactive', status: 'idle', cwd: '/tmp' });
  fs.writeFileSync(path.join(claude, 'sessions', `${process.pid}.json`), row(LEAD.id, 'j4p-lead', process.pid));
  fs.writeFileSync(path.join(claude, 'sessions', 'pool.json'), row(uuid(9), 'j4p-other', 999999));
  execFileSync('tmux', ['-L', TMUX_SOCK, 'new-session', '-d', '-s', LEAD.name, '-c', tmp, '-x', '80', '-y', '24', 'cat >/dev/null']);
  // Stamped after its session exists, as the hook does.
  fs.writeFileSync(path.join(tmp, 'state', LEAD.name), JSON.stringify({ state: 'idle', sessionId: LEAD.id, transcript: leadFile, cwd: tmp, ts: Math.floor(Date.now() / 1000) }));
  run.log = path.join(tmp, 'j4p.log');
  fs.writeFileSync(run.log, '');

  PORT = await freePortInBlock(18420, PORT);
  const env = {
    ...process.env,
    HUGINN_APPD_PORT: String(PORT),
    HUGINN_APPD_BIND: '127.0.0.1',
    HUGINN_APPD_CLAUDE_DIR: claude,
    HUGINN_USAGE_CCUSAGE: '0',
    HUGINN_APPD_DATA: path.join(tmp, 'data'),
    HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
    HUGINN_APPD_STATE_DIR: path.join(tmp, 'state'),
    HUGINN_APPD_WORKDIR: tmp,
    HUGINN_APPD_PROJECTS_DIR: path.join(tmp, 'projects-home'),
    HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
    NODE_OPTIONS: `--require ${__filename}`,
    J4P_ROOT: claude,
    J4P_LOG: run.log,
    J4P_GATES: run.gates,
  };
  delete env.UV_THREADPOOL_SIZE;
  if (process.env.J4P_POOL_SIZE) env.UV_THREADPOOL_SIZE = process.env.J4P_POOL_SIZE;
  const child = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], { env, stdio: ['ignore', 'pipe', 'pipe'] });
  const from = run.out.length;   // nothing of this child is read yet: what it prints starts here
  run.child = child;
  child.stdout.on('data', (b) => { run.out += b; });
  child.stderr.on('data', (b) => { run.out += b; });
  await ownDaemon(child, () => run.out.slice(from), PORT);
  if ((await api('/v1/scratchpads')).status === 401) throw new Error(`port ${PORT} is held by another huginn-appd`);
  await until('the lead to show its session id', async () => rowsOf((await api('/v1/sessions')).body)
    .some((r) => r.name === LEAD.name && r.claudeSessionId === LEAD.id), 60_000, 250);
});

after(async () => {
  await release();
  for (const a of openAsks) { clearTimeout(a.timer); a.req.destroy(); }
  await stopDaemon(run.child);
  try { execFileSync('tmux', ['-L', TMUX_SOCK, 'kill-server'], { stdio: 'ignore' }); } catch { /* no server */ }
  if (run.tmp) fs.rmSync(run.tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('GUARD (pool): with two given-up sweep reads and two stuck registry reads each holding a pool thread, a transcript page and the session list still answer', { timeout: 300_000 }, async (t) => {
  fs.writeFileSync(gate('pool'), '');
  // Ask for a sweep and a listing (the registry read) until both have two reads held: events, each logged by the hook.
  await until('two sweep reads and two registry reads to hold a thread each', async () => {
    api('/v1/usage', { ms: 3000 });
    api('/v1/sessions', { ms: 3000 });
    return holds('sweep') >= 2 && holds('reg') >= 2;
  }, 150_000, 1000);
  const page = await api(`/v1/sessions/${LEAD.name}/transcript`);
  const list = await api('/v1/sessions');
  const listed = rowsOf(list.body).some((r) => r.name === LEAD.name);
  t.diagnostic(`held: sweep ${holds('sweep')}, registry ${holds('reg')}; transcript page ${page.status}; session list ${list.status} (lead listed ${listed})`);
  await release();
  assert.equal(page.status, 200, 'the transcript page answered while four reads hold a pool thread each');
  assert.equal(list.status, 200, 'the session list answered while four reads hold a pool thread each');
  assert.ok(listed, 'the session list has the lead');
});

// The daemon side of this file (see the top): installed only when J4P_ROOT is set.
function poolHooks() {
  const fsx = require('node:fs');
  const px = require('node:path');
  const root = process.env.J4P_ROOT;
  const regFile = px.join(root, 'sessions', 'pool.json');
  const stuckDir = px.join(root, 'projects', '-tmp-j4p-stuck') + px.sep;
  const gates = process.env.J4P_GATES;
  const fifo = px.join(gates, 'pool.fifo');
  const preal = { readFile: fsx.promises.readFile, stat: fsx.promises.stat };
  const str = (p) => (typeof p === 'string' ? p : (Buffer.isBuffer(p) ? p.toString() : ''));
  const on = () => fsx.existsSync(px.join(gates, 'pool')) && !fsx.existsSync(px.join(gates, 'free'));
  const note = (line) => { try { fsx.appendFileSync(process.env.J4P_LOG, `${line}\n`); } catch { /* best effort */ } };
  const hang = (what) => { note(what); return preal.readFile(fifo).catch(() => null); };
  fsx.promises.readFile = function readFile(p, ...a) {
    if (str(p) === regFile && on()) return hang('reg').then(() => preal.readFile(p, ...a));
    return preal.readFile(p, ...a);
  };
  fsx.promises.stat = function stat(p, ...a) {
    const s = str(p);
    if (s.startsWith(stuckDir) && s.endsWith('.jsonl') && on()) return hang('sweep').then(() => preal.stat(p, ...a));
    return preal.stat(p, ...a);
  };
}
