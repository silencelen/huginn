'use strict';
// Train J part 2, J4, fourth check: the larger libuv pool on the plain start
// path, the usage sweep's log line at the limit with a large listing, what the
// next pass does with the files named at the limit, and the port helper of the
// four offloop-j4 setups on a restart.
//
// Two daemons, one after the other. The first starts as the service does: no
// preload, neither UV_THREADPOOL_SIZE nor NODE_OPTIONS in its environment. The
// second has THIS FILE preloaded (NODE_OPTIONS --require; with J4C4_ROOT set,
// only the hook at the top runs, on the main thread): the first two opens of a
// transcript under <claude>/projects/-tmp-j4c4-big wait until the gate file
// exists, so the sweep gives both reads up and reaches its limit of two with
// every other transcript of the folder still to read. Nothing is timed: the
// tests wait on the daemon's log lines and the hook's own.

if (process.env.J4C4_ROOT) {
  if (require('node:worker_threads').isMainThread) holdHooks();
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

const BASE = 18440;
let PORT = 18440 + (process.pid % 20);   // the block's pick; each start moves to a free port of it (./daemon-port)
const TMUX_SOCK = `j4c4_${process.pid}`;
const APPD = path.join(__dirname, '..', 'huginn-appd.js');
const FILES = 300;
const run = { child: null, tmp: null, token: '', out: '', claude: '', gate: '', log: '' };
const wait = (ms) => new Promise((r) => { setTimeout(r, ms); });
const said = (s) => run.out.split(s).length - 1;
const hookLines = (k) => fs.readFileSync(run.log, 'utf8').split('\n').filter((l) => l.startsWith(`${k} `)).map((l) => l.slice(k.length + 1));

function api(port, p, ms = 30_000) {
  return new Promise((ok) => {
    const req = http.request({ host: '127.0.0.1', port, path: p, agent: false, headers: { Authorization: `Bearer ${run.token}` } }, (res) => {
      let b = '';
      res.setEncoding('utf8');
      res.on('data', (c) => { b += c; });
      res.on('end', () => { let body = null; try { body = JSON.parse(b); } catch { /* not json */ } ok({ status: res.statusCode, body }); });
    });
    req.setTimeout(ms, () => req.destroy(new Error('no answer')));
    req.on('error', (e) => ok({ status: 0, error: e.message }));
    req.end();
  });
}

async function until(what, fn, ms, every = 500) {
  const end = Date.now() + ms;
  for (;;) {
    if (await fn()) return;
    if (Date.now() > end) throw new Error(`gave up waiting for ${what}`);
    await wait(every);
  }
}

/** The service's environment shape: neither UV_THREADPOOL_SIZE nor NODE_OPTIONS, whatever the runner has; then [extra]. */
function daemonEnv(port, extra = {}) {
  const env = {
    ...process.env,
    HUGINN_APPD_PORT: String(port),
    HUGINN_APPD_BIND: '127.0.0.1',
    HUGINN_APPD_CLAUDE_DIR: run.claude,
    HUGINN_USAGE_CCUSAGE: '0',
    HUGINN_APPD_DATA: path.join(run.tmp, 'data'),
    HUGINN_APPD_TOKEN_FILE: path.join(run.tmp, 'token'),
    HUGINN_APPD_STATE_DIR: path.join(run.tmp, 'state'),
    HUGINN_APPD_WORKDIR: run.tmp,
    HUGINN_APPD_PROJECTS_DIR: path.join(run.tmp, 'projects-home'),
    HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
  };
  delete env.UV_THREADPOOL_SIZE;
  delete env.NODE_OPTIONS;
  return Object.assign(env, extra);
}

before(() => {
  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'offloop-j4c4-'));
  run.tmp = tmp;
  run.token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), run.token, { mode: 0o600 });
  for (const d of ['state', 'projects-home', 'claude-a/sessions', 'claude-a/projects', 'claude/sessions']) fs.mkdirSync(path.join(tmp, d), { recursive: true });
  run.claude = path.join(tmp, 'claude');
  const big = path.join(run.claude, 'projects', '-tmp-j4c4-big');
  fs.mkdirSync(big, { recursive: true });
  const at = new Date().toISOString();
  for (let i = 0; i < FILES; i++) {
    fs.writeFileSync(path.join(big, `${crypto.randomUUID()}.jsonl`), `${JSON.stringify({
      type: 'assistant', timestamp: at, requestId: `req_${i}`,
      message: { id: `msg_${i}`, model: 'claude-test', usage: { input_tokens: 1, output_tokens: 1 } },
    })}\n`);
  }
  run.gate = path.join(tmp, 'release.gate');
  run.log = path.join(tmp, 'j4c4.log');
  fs.writeFileSync(run.log, '');
});

after(async () => {
  try { fs.writeFileSync(run.gate, ''); } catch { /* gone */ }
  await stopDaemon(run.child);
  try { execFileSync('tmux', ['-L', TMUX_SOCK, 'kill-server'], { stdio: 'ignore' }); } catch { /* no server */ }
  if (run.tmp) fs.rmSync(run.tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('GUARD (pool, the plain start): a daemon started with neither UV_THREADPOOL_SIZE nor NODE_OPTIONS runs 16 libuv workers', { timeout: 180_000 }, async (t) => {
  const port = await freePortInBlock(BASE, PORT);
  const child = spawn(process.execPath, [APPD], {
    env: daemonEnv(port, { HUGINN_APPD_CLAUDE_DIR: path.join(run.tmp, 'claude-a'), HUGINN_APPD_DATA: path.join(run.tmp, 'data-a') }),
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  let out = '';
  child.stdout.on('data', (b) => { out += b; });
  child.stderr.on('data', (b) => { out += b; });
  try {
    await ownDaemon(child, () => out, port);
    const listed = await api(port, '/v1/sessions');   // reads on the pool: it exists after this
    await api(port, '/v1/usage');
    const environ = fs.readFileSync(`/proc/${child.pid}/environ`, 'utf8').split('\0');
    const names = {};
    for (const tid of fs.readdirSync(`/proc/${child.pid}/task`)) {
      let n = '?';
      try { n = fs.readFileSync(`/proc/${child.pid}/task/${tid}/comm`, 'utf8').trim(); } catch { /* gone */ }
      names[n] = (names[n] || 0) + 1;
    }
    const set = environ.filter((e) => /^(UV_THREADPOOL_SIZE|NODE_OPTIONS)=/.test(e));
    t.diagnostic(`sessions ${listed.status}; set at exec: ${JSON.stringify(set)}; threads by name: ${JSON.stringify(names)}`);
    assert.equal(listed.status, 200);
    assert.deepEqual(set, [], 'the daemon was started with neither variable');
    assert.equal(names['libuv-worker'], 16, 'the pool the daemon sized for itself');
  } finally {
    await stopDaemon(child);
  }
});

test('FINDING (port edit): ownDaemon takes a listen line an earlier daemon printed into the same buffer, as offloop-j4-check2 restarts its daemon on the same port without clearing run.out', { timeout: 60_000 }, async (t) => {
  // offloop-j4-check2: stopDaemon(run.child), then startDaemon(): freePortInBlock
  // finds the stopped daemon's port free again, and run.out still holds that
  // daemon's line. The second here could not listen and exited, saying so.
  let out = '';
  const port = PORT;
  const first = spawn(process.execPath, ['-e', `console.log('huginn-appd 0.0.0 listening on 127.0.0.1:${port} (https + http; tls sha256 x)')`], { stdio: ['ignore', 'pipe', 'pipe'] });
  first.stdout.on('data', (b) => { out += b; });
  await new Promise((r) => { first.once('close', r); });
  const second = spawn(process.execPath, ['-e', `console.error('Error: listen EADDRINUSE: address already in use 127.0.0.1:${port}'); process.exit(1)`], { stdio: ['ignore', 'pipe', 'pipe'] });
  second.stdout.on('data', (b) => { out += b; });
  second.stderr.on('data', (b) => { out += b; });
  await new Promise((r) => { second.once('close', r); });
  let verdict = 'resolved: taken for the daemon answering';
  try { await ownDaemon(second, () => out, port, 5_000); } catch (e) { verdict = `rejected: ${e.message.slice(0, 100)}`; }
  t.diagnostic(`second start, exit ${second.exitCode}: ownDaemon ${verdict}`);
  assert.match(verdict, /^rejected/, 'a daemon that exited without listening is never the one answering');
});

test('FINDING (sweep at the limit, a large listing): the "gave up at" log line names every transcript the pass would have read, so it grows with the listing', { timeout: 240_000 }, async (t) => {
  PORT = await freePortInBlock(BASE, PORT);
  const child = spawn(process.execPath, [APPD], {
    env: daemonEnv(PORT, {
      HUGINN_APPD_DATA: path.join(run.tmp, 'data-b'),
      NODE_OPTIONS: `--require ${__filename}`,
      J4C4_ROOT: run.claude,
      J4C4_GATE: run.gate,
      J4C4_LOG: run.log,
    }),
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  run.child = child;
  child.stdout.on('data', (b) => { run.out += b; });
  child.stderr.on('data', (b) => { run.out += b; });
  await ownDaemon(child, () => run.out, PORT);
  await until('a sweep to give two reads up and end at the limit', async () => {
    api(PORT, '/v1/usage', 30_000);
    return hookLines('held').length >= 2 && said('sweep gave up at') >= 1;
  }, 150_000, 1000);
  const line = run.out.split('\n').find((l) => l.includes('sweep gave up at'));
  const named = (line.match(/\.jsonl/g) || []).length;
  t.diagnostic(`one line of ${line.length} B naming ${named} transcripts (held ${hookLines('held').length}); its end: ${line.slice(-160)}`);
  assert.ok(line.length <= 4096, `one log line of ${line.length} B naming ${named} transcripts`);
});

test('GUARD (sweep at the limit): said once while the two reads are out; after they answer, the next pass reads the files named at the limit, none passed by, none counted toward the limit', { timeout: 300_000 }, async (t) => {
  for (let i = 0; i < 3; i++) await api(PORT, '/v1/usage', 30_000);
  const once = said('sweep gave up at');
  const held = hookLines('held');
  const mark = run.out.length;
  fs.writeFileSync(run.gate, '');
  await until('both held opens to answer', () => hookLines('released').length >= 2, 60_000, 250);
  let readLine = null;
  await until('a pass after the late answers', async () => {
    await api(PORT, '/v1/usage', 30_000);
    readLine = run.out.slice(mark).split('\n').find((l) => / sweep read \d+\/\d+ transcripts/.test(l)) || null;
    return !!readLine;
  }, 180_000, 1000);
  const later = run.out.slice(mark).split('\n').filter((l) => l.includes('sweep gave up at'));
  const namedLater = later.flatMap((l) => (l.match(/\/[^ ,:]+\.jsonl/g) || [])).filter((f) => !held.includes(f));
  const [, n, m] = readLine.match(/ sweep read (\d+)\/(\d+) transcripts/);
  t.diagnostic(`said ${once} time(s) while out; after: ${readLine.slice(readLine.indexOf('usage:'))}; later gave-up lines ${later.length}, naming ${namedLater.length} not held`);
  assert.equal(once, 1, 'said once while what is left out does not change');
  assert.deepEqual(namedLater, [], 'a file named at the limit is read on the next pass, not passed by or given up');
  assert.ok(Number(n) >= FILES - 2 && Number(m) >= FILES - 2, `the next pass read ${n} of ${m}`);
});

// The daemon side of this file (see the top): installed only when J4C4_ROOT is set.
function holdHooks() {
  const fsx = require('node:fs');
  const px = require('node:path');
  const folder = px.join(process.env.J4C4_ROOT, 'projects', '-tmp-j4c4-big') + px.sep;
  const gate = process.env.J4C4_GATE;
  const logf = process.env.J4C4_LOG;
  const realOpen = fsx.promises.open;
  let held = 0;
  fsx.promises.open = function open(p, ...a) {
    if (typeof p === 'string' && p.startsWith(folder) && held < 2 && !fsx.existsSync(gate)) {
      held += 1;
      fsx.appendFileSync(logf, `held ${p}\n`);
      return new Promise((ok, no) => {
        const tick = setInterval(() => {
          if (!fsx.existsSync(gate)) return;
          clearInterval(tick);
          realOpen.call(fsx.promises, p, ...a).then((fh) => { fsx.appendFileSync(logf, `released ${p}\n`); ok(fh); }, no);
        }, 100);
      });
    }
    return realOpen.call(fsx.promises, p, ...a);
  };
}
