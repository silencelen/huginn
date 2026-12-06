'use strict';
// What a journal that stops reading, or hangs up, does to the daemon.
//
// Under systemd the daemon's stdout and stderr are one unix stream socket to
// journald, and log() is console.log. The worry was that Node writes pipes and
// sockets synchronously on Linux, so a journal stalled behind the disk would fill
// the socket and every log() would block the event loop (no answers, no streams,
// no hooks) until it drained.
//
// A STALL, MEASURED on Node 22: it does not block. Node opens a pipe or socket
// stdout O_NONBLOCK (a running daemon's fd 1 reads `flags: 02004002` in
// /proc/<pid>/fdinfo/1), writes what fits at once and QUEUES the rest inside
// the process (process.stdout.writableLength) until the reader drains it.
// "Synchronous" in Node's docs means a write that fits has landed when write()
// returns, not that a full pipe waits. So a stalled journal costs memory (every
// line logged meanwhile is held in the daemon) and loses or reorders nothing.
// Those tests are GUARDS: they were green before anything changed. What keeps
// them honest is the CONTROL: the same daemon with its stdout forced blocking
// (fixtures/stdout-blocking.js), flooded the same way, MUST be seen to stall by
// the same probe, and the pipe it filled is the size the guards overfill. If
// Node ever made stdout blocking, or this daemon did (setBlocking, a logger on
// fs.writeSync(1)), they go red.
//
// A HANG-UP was the real hazard: the first log() into a closed stdout raised
// EPIPE as an 'error' event nobody listened to, and the daemon exited 1. The
// last test was red until huginn-appd.js gave stdout and stderr a listener
// (beside log()).
//
// ⚠ A FILE IS DIFFERENT. A daemon whose stdout is a file (most suites here hand
// theirs a daemon.log fd) writes it with fs.writeSync: there every log() IS a
// synchronous disk write, and a disk stall does stop that daemon's loop.
// Production never runs that way.
//
// SAFETY: as in listener-timeouts.test.js, no tmux session is made (a private
// socket is named anyway), `claude` on the daemon's PATH is an inert shim, HOME
// and the Claude folder are scratch, ccusage is off, and every port is one the
// kernel just handed out.

require('./no-owner-contact'); // before any daemon is spawned
require('./tmux-cleanup');
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn } = require('node:child_process');
const crypto = require('node:crypto');
const fs = require('node:fs');
const http = require('node:http');
const net = require('node:net');
const os = require('node:os');
const path = require('node:path');
const { appdEnv } = require('./appd-env');
const { budget, relativeBound } = require('./load-budget');
const { stopDaemon } = require('./stop-daemon');

const DAEMON = path.join(__dirname, '..', 'huginn-appd.js');
const BLOCKING = path.join(__dirname, 'fixtures', 'stdout-blocking.js');
const wait = (ms) => new Promise((r) => setTimeout(r, ms));

function freePort() {
  return new Promise((resolve, reject) => {
    const srv = net.createServer();
    srv.on('error', reject);
    srv.listen(0, '127.0.0.1', () => { const p = srv.address().port; srv.close(() => resolve(p)); });
  });
}

/** GET /v1/ping on a connection of its own: { ok, status, ms }, or ok false once `ms` passes unanswered. */
function ping(d, ms) {
  return new Promise((resolve) => {
    const t0 = Date.now();
    const done = (r) => resolve({ ...r, ms: Date.now() - t0 });
    const req = http.request({
      host: '127.0.0.1', port: d.port, path: '/v1/ping', agent: false,
      headers: { authorization: `Bearer ${d.token}` },
    }, (res) => {
      res.resume();
      res.on('end', () => done({ ok: res.statusCode === 200, status: res.statusCode }));
    });
    req.setTimeout(ms, () => { done({ ok: false, timedOut: true }); req.destroy(); });
    req.on('error', () => done({ ok: false }));
    req.end();
  });
}

const daemons = [];

/**
 * A daemon whose stdout and stderr are pipes (unix stream sockets, as journald's
 * is) that this test holds and does not read: paused, each end takes in at most
 * its high-water mark and leaves the rest in the socket, like a stalled journal.
 */
async function start(tag, extra = {}) {
  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), `appd-stall-${tag}-`));
  for (const d of ['data', 'state', 'home', 'shim']) fs.mkdirSync(path.join(tmp, d));
  const token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  fs.writeFileSync(path.join(tmp, 'shim', 'claude'), '#!/bin/sh\nexec cat >/dev/null\n', { mode: 0o755 });
  const port = await freePort();
  const proc = spawn(process.execPath, [DAEMON], {
    env: appdEnv(tmp, {
      PATH: `${path.join(tmp, 'shim')}:${process.env.PATH}`,
      HOME: path.join(tmp, 'home'),
      HUGINN_APPD_PORT: String(port),
      HUGINN_APPD_BIND: '127.0.0.1',
      HUGINN_USAGE_CCUSAGE: '0',
      HUGINN_APPD_CLAUDE_DIR: path.join(tmp, 'claude'),
      HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
      HUGINN_APPD_WORKDIR: tmp,
      HUGINN_APPD_TMUX_SOCKET: `huginn-test-stall-${tag}-${process.pid}`,
      ...extra,
    }),
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  proc.stdout.pause();
  proc.stderr.pause();
  const d = { tag, tmp, token, port, proc };
  daemons.push(d);
  for (let i = 0; i < 300; i++) {
    if (proc.exitCode !== null) {
      throw new Error(`daemon ${tag} exited (${proc.exitCode}): ${proc.stdout.read() || ''}${proc.stderr.read() || ''}`);
    }
    const r = await ping(d, 2000);
    if (r.ok) return d;
    if (r.status === 401) throw new Error(`port ${port} is held by another huginn-appd`);
    await wait(100);
  }
  throw new Error(`daemon ${tag} never answered /v1/ping`);
}

/** The name the seq-th flood request renames; the router's ERROR line for it carries the name. */
const nameOf = (tag, seq) => `${tag}${String(seq).padStart(7, '0')}`;
const ANSWER = 'body must be JSON"}';
const LINE = /^(\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d\.\d{3}Z) ERROR POST \/v1\/sessions\/([A-Za-z])(\d{7})\/rename body must be JSON$/;

/**
 * Requests [from, from + count) pipelined on one connection, `batch` at a time.
 * Each is a rename whose body is not JSON: the router logs
 * `<iso> ERROR POST /v1/sessions/<name>/rename body must be JSON` and answers
 * 400, and the access line follows, so every request is two log lines (100k
 * lines are 50k requests; the tests count only the ERROR ones).
 * Resolves { sent, answered, stalled }; stalled once nothing is answered for `idleMs`.
 */
function flood(d, from, count, { batch = 250, idleMs = budget(10_000), alive = null } = {}) {
  return new Promise((resolve) => {
    const sock = net.connect(d.port, '127.0.0.1');
    let sent = 0;
    let answered = 0;
    let carry = '';
    let idle = null;
    let over = false;
    const finish = (stalled) => {
      if (over) return;
      over = true;
      clearTimeout(idle);
      sock.destroy();
      resolve({ sent, answered, stalled });
    };
    // Nothing answered for `idleMs` is a stall only when the probe beside the flood
    // was silent for that long too: a starved box answers slowly, a stopped loop
    // answers nothing at all. A flood silent for 4 windows is stalled whatever the probe says.
    let quietSince = Date.now();
    const arm = () => {
      clearTimeout(idle);
      quietSince = Date.now();
      idle = setTimeout(function check() {
        const now = Date.now();
        const probeSilent = !alive || now - alive.at >= idleMs;
        if (probeSilent || now - quietSince >= 4 * idleMs) finish(true);
        else idle = setTimeout(check, Math.max(100, idleMs - (now - alive.at)));
      }, idleMs);
    };
    const more = () => {
      const n = Math.min(batch, count - sent);
      let s = '';
      for (let i = 0; i < n; i++) {
        s += `POST /v1/sessions/${nameOf(d.tag, from + sent + i)}/rename HTTP/1.1\r\nHost: x\r\n`
          + `Authorization: Bearer ${d.token}\r\nContent-Type: application/json\r\nContent-Length: 1\r\n\r\nx`;
      }
      sent += n;
      sock.write(s);
    };
    sock.setEncoding('latin1');
    sock.on('connect', () => { arm(); more(); });
    sock.on('data', (c) => {
      // An answer split across two chunks is counted once: the carry is one
      // character shorter than what it looks for.
      const s = carry + c;
      for (let i = s.indexOf(ANSWER); i >= 0; i = s.indexOf(ANSWER, i + 1)) answered++;
      carry = s.slice(-(ANSWER.length - 1));
      arm();
      if (answered >= count) finish(false);
      else if (answered === sent) more();
    });
    sock.on('error', () => finish(true));
    sock.on('close', () => finish(answered < count));
  });
}

/** A ping every 100 ms until `work` settles. */
async function pingsDuring(d, work, ms, alive = null) {
  let settled = false;
  work.then(() => { settled = true; }, () => { settled = true; });
  const out = [];
  do {
    const p = await ping(d, ms);
    if (p.ok && alive) alive.at = Date.now();
    out.push(p);
    await wait(100);
  } while (!settled);
  return out;
}

function rssKb(pid) {
  try {
    const m = /VmRSS:\s+(\d+) kB/.exec(fs.readFileSync(`/proc/${pid}/status`, 'utf8'));
    return m ? Number(m[1]) : NaN;
  } catch { return NaN; }
}

/** A flood with a ping every 100 ms beside it: the flood's result and the pings' latencies. */
async function measure(d, from, count) {
  const alive = { at: Date.now() };
  const work = flood(d, from, count, { alive });
  // A ping waits behind the flood's pipelined requests, and on a starved box that is seconds (a
  // quiet box: tens of ms). The wait is a give-up point for a loop that has STOPPED, which the
  // flood's own stall check (above) also catches: scaled, 15 s. How slow the answers are is judged
  // against the read baseline by relativeBound, never by this give-up.
  const pings = await pingsDuring(d, work, budget(5000), alive);
  const f = await work;
  const ms = pings.map((p) => p.ms).sort((a, b) => a - b);
  return { f, pings, worst: ms[ms.length - 1], median: ms[ms.length >> 1] };
}

const FILL = 10_000;   // flood requests per phase of the latency guard (20k log lines)
const HELD = 50_000;   // requests logged while nobody reads, in all: 100k log lines
let fillsAt = null;    // how many requests the control's pipe took before its loop stopped
let real;
let out = '';          // all that the real daemon's stdout has delivered so far

before(async () => {
  real = await start('r');
  // The reader, switched on and off with resume() and pause(): a 'data' listener
  // alone does not restart a stream that was paused on purpose.
  real.proc.stdout.setEncoding('utf8');
  real.proc.stdout.on('data', (c) => { out += c; });
});

after(async () => {
  for (const d of daemons) {
    await stopDaemon(d.proc, d.tag === 'c' ? 1000 : 10_000);
    d.proc.stdout.destroy();
    d.proc.stderr.destroy();
    fs.rmSync(d.tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
  }
});

test('control: with stdout forced blocking, the same flood stops the loop and the probe sees it', async (t) => {
  const c = await start('c', { NODE_OPTIONS: `${process.env.NODE_OPTIONS || ''} --require ${JSON.stringify(BLOCKING)}`.trim() });
  const alive = { at: Date.now() };
  const work = flood(c, 0, FILL, { idleMs: 3000, alive });
  const pings = await pingsDuring(c, work, 3000, alive);
  const f = await work;
  fillsAt = f.answered;
  t.diagnostic(`control: the loop stopped after ${f.answered} logged requests of ${f.sent} sent; `
    + `pings (ms, or "none"): ${pings.map((p) => (p.timedOut ? 'none' : p.ms)).join(' ')}`);
  assert.equal(f.stalled, true, `a blocking stdout must stall once its pipe is full, yet all ${f.answered} were answered`);
  assert.ok(pings.some((p) => p.timedOut), 'and the probe must see it: a ping that is never answered');
  await stopDaemon(c.proc, 1000);
});

test('a full stdout pipe nobody reads does not slow the daemon down', async (t) => {
  // The same flood twice: with a reader, which is what the flood costs anyway,
  // and with none, into a pipe that fills and stays full.
  real.proc.stdout.resume();
  const a = await measure(real, 0, FILL);
  real.proc.stdout.pause();
  const b = await measure(real, FILL, FILL);
  t.diagnostic(`ping while ${2 * FILL} lines are logged: read, median ${a.median} ms worst ${a.worst} ms `
    + `(${a.pings.length} pings); unread, median ${b.median} ms worst ${b.worst} ms (${b.pings.length} pings)`);
  if (fillsAt !== null) assert.ok(FILL > 4 * fillsAt, `the control's pipe took ${fillsAt} requests: ${FILL} would not keep it full`);
  assert.equal(a.f.answered, FILL, `with a reader the flood was answered ${a.f.answered} times`);
  assert.equal(b.f.stalled, false, `with none the daemon stopped answering after ${b.f.answered} of ${FILL}`);
  assert.equal(b.f.answered, FILL);
  assert.deepEqual(b.pings.filter((p) => !p.ok), [], 'every ping is answered while the pipe is full');
  assert.ok(b.worst <= relativeBound(a.worst, { floorMs: budget(1000), factor: 3 }),
    `worst ping ${b.worst} ms with the pipe full, ${a.worst} ms with a reader`);
});

test('100k lines while nobody reads: answers go on, and every line reaches the reader, in order, once it is back', async (t) => {
  // The latency guard's second phase left FILL requests' lines unread already.
  const from = 2 * FILL;
  const more = HELD - FILL;
  const rss0 = rssKb(real.proc.pid);
  const { f, pings } = await measure(real, from, more);
  const rss1 = rssKb(real.proc.pid);
  assert.equal(f.stalled, false, `the daemon stopped answering after ${f.answered}`);
  assert.equal(f.answered, more);
  assert.deepEqual(pings.filter((p) => !p.ok), [], 'every ping is answered during the flood');

  // The reader comes back.
  const had = out.length;
  real.proc.stdout.resume();
  const last = `/v1/sessions/${nameOf('r', from + more - 1)}/rename`;
  for (let i = 0; i < budget(100) && !out.includes(last); i++) await wait(100);
  t.diagnostic(`daemon RSS ${rss0} kB with ${2 * FILL} lines held, ${rss1} kB with ${2 * HELD} `
    + `(+${rss1 - rss0} kB for ${2 * more}); ${out.length - had} bytes delivered once the reader was back`);
  const lines = out.split('\n').filter((l) => l.includes(' ERROR POST /v1/sessions/'));
  assert.equal(lines.length, from + more, 'every line arrives, the ones read at once and the ones held: none dropped');
  let bad = null;
  let prev = '';
  for (let i = 0; i < lines.length && !bad; i++) {
    const m = LINE.exec(lines[i]);
    if (!m) bad = `line ${i} has not the log() shape: ${lines[i]}`;
    else if (m[2] !== 'r' || Number(m[3]) !== i) bad = `line ${i} out of order: ${lines[i]}`;
    else if (!(m[1] >= prev) || Number.isNaN(Date.parse(m[1]))) bad = `line ${i} has a timestamp out of order: ${lines[i]}`;
    else prev = m[1];
  }
  assert.equal(bad, null);
});

test('a reader that hangs up (EPIPE) does not take the daemon with it', async () => {
  // stderr stays readable at first, so that a crash can say why.
  let err = '';
  real.proc.stderr.setEncoding('utf8');
  real.proc.stderr.on('data', (c) => { err += c; });
  real.proc.stderr.resume();
  const said = () => `exit ${real.proc.exitCode} ${real.proc.signalCode}; stderr: ${err.slice(0, 2000)}`;
  real.proc.stdout.destroy();
  let f = await flood(real, 200_000, 2_000);
  await wait(300);
  assert.equal(f.answered, 2_000, `it goes on answering while every log line meets a closed pipe: ${said()}`);
  assert.equal(real.proc.exitCode, null, `and is still running: ${said()}`);
  // Then stderr as well, as when the journal drops the one socket both of them are.
  real.proc.stderr.destroy();
  f = await flood(real, 202_000, 2_000);
  await wait(300);
  assert.equal(f.answered, 2_000, `stdout and stderr both gone: ${said()}`);
  assert.equal(real.proc.exitCode, null, said());
  assert.equal(real.proc.signalCode, null, said());
  assert.equal((await ping(real, budget(2000))).ok, true);
});
