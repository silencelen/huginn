'use strict';
// GET /v1/sessions/:name/transcript reads history pages OFF the daemon's loop.
//
// A page is synchronous work: up to a 64 MiB window read and JSON-parsed. On a
// 1.1 GB transcript one `until` page held the loop for up to ~1.1 s, and every
// other client's request, stream and hook waited behind it. Here a ~300 MB
// synthetic transcript is paged near its start while another client polls
// /v1/ping every 20 ms; five pages are read at once and each must be the
// synchronous reader's page, byte for byte on the wire, with the daemon's RSS
// bounded; and a transcript the reader cannot read answers a 5xx that says so,
// with the next page fine.
//
// SAFETY: a scratch daemon on a free port, a private tmux socket, scratch
// HUGINN_APPD_* dirs, ccusage off. Never the real ~/.claude.
require('./no-owner-contact');
require('./tmux-cleanup'); // its scratch tmux server and socket go with the process

const { test, before, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');
const { spawn, execFileSync } = require('node:child_process');
const { performance } = require('node:perf_hooks');
require('./retry-fetch');
const { stopDaemon } = require('./stop-daemon');
const { cpuMeter, CPU_CEILING_MS } = require('./mainthread-cpu');
const { readTranscript } = require('../lib/transcript');
const { writeTranscript } = require('./synthetic-transcript');

let PORT = 15130 + (process.pid % 50);   // the block's pick; before() moves to a free port of it (./daemon-port)
let BASE = `http://127.0.0.1:${PORT}`;
const { freePortInBlock, ownDaemon } = require('./daemon-port');
const SESS = `toff_${process.pid}`;
const BROKEN = `toffx_${process.pid}`;
const CLAUDE_ID = `toff-${process.pid}-0000`;
const TMUX_SOCK = `huginn-test-${process.pid}`;
const MiB = 1024 * 1024;

let tmp, token, daemon, transcript, layout;

async function api(pathname) {
  const res = await fetch(BASE + pathname, { headers: { authorization: `Bearer ${token}` } });
  const text = await res.text();
  let body = null;
  try { body = JSON.parse(text); } catch { /* no body */ }
  return { status: res.status, text, body };
}
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
const sh = (args) => execFileSync('tmux', ['-L', TMUX_SOCK, ...args], { encoding: 'utf8' }).trim();
function rss(pid) {
  const m = /^VmRSS:\s+(\d+) kB/m.exec(fs.readFileSync(`/proc/${pid}/status`, 'utf8'));
  return m ? Number(m[1]) * 1024 : 0;
}
const qs = (a) => Object.entries(a).map(([k, v]) => `${k}=${v}`).join('&');
// What the route hands readTranscript for these query parameters.
const routeArgs = (a) => ({ offset: a.offset ?? null, until: a.until ?? null, limit: a.limit ?? 400 });

function session(name, file) {
  sh(['new-session', '-d', '-s', name, '-c', tmp, '-x', '80', '-y', '24', 'cat >/dev/null']);
  fs.writeFileSync(path.join(tmp, 'state', name), JSON.stringify({
    state: 'idle', sessionId: CLAUDE_ID, transcript: file, cwd: tmp, ts: Math.floor(Date.now() / 1000),
  }));
}

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-toff-'));
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  for (const d of ['data', 'state', 'claude']) fs.mkdirSync(path.join(tmp, d));
  fs.mkdirSync(path.join(tmp, 'projects', 'p'), { recursive: true });
  transcript = path.join(tmp, 'projects', 'p', `${CLAUDE_ID}.jsonl`);
  layout = writeTranscript(transcript, 330);   // ~300 MB
  session(SESS, transcript);
  // A transcript path the reader cannot read: it exists, it is a directory.
  const notAFile = path.join(tmp, 'projects', 'p', 'not-a-file.jsonl');
  fs.mkdirSync(notAFile);
  session(BROKEN, notAFile);
  // Another run of this file (another clone, on the same box) may hold this
  // port: the daemon could not listen, and the setup read another's answers.
  PORT = await freePortInBlock(15130, PORT, 50);
  BASE = `http://127.0.0.1:${PORT}`;
  // What the daemon prints goes to a file (it went nowhere before): never a
  // pipe the test could leave unread while it measures the daemon.
  const said = path.join(tmp, 'daemon.out');
  const saidFd = fs.openSync(said, 'w');
  daemon = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
    env: {
      ...process.env,
      HUGINN_APPD_PORT: String(PORT),
      HUGINN_APPD_BIND: '127.0.0.1',
      HUGINN_APPD_CLAUDE_DIR: path.join(tmp, 'claude'),
      HUGINN_USAGE_CCUSAGE: '0',
      HUGINN_APPD_DATA: path.join(tmp, 'data'),
      HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
      HUGINN_APPD_STATE_DIR: path.join(tmp, 'state'),
      HUGINN_APPD_WORKDIR: tmp,
      HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
    },
    stdio: ['ignore', saidFd, saidFd],
  });
  fs.closeSync(saidFd);
  daemon.on('error', (e) => { throw e; });
  for (let i = 0; i < 300; i++) {
    try { if ((await api('/v1/ping')).status === 200) break; } catch { /* not up */ }
    await wait(100);
  }
  await ownDaemon(daemon, () => fs.readFileSync(said, 'utf8'), PORT);   // what answered is this daemon, or the error says what it printed
  if ((await api('/v1/scratchpads')).status === 401) throw new Error(`port ${PORT} is held by another huginn-appd`);
});

after(async () => {
  await stopDaemon(daemon);
  for (const s of [SESS, BROKEN]) { try { sh(['kill-session', '-t', `=${s}`]); } catch { /* gone */ } }
  try { sh(['kill-server']); } catch { /* no server */ }
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('a history page near the start of a 300 MB transcript: /v1/ping, polled every 20 ms, stays under 150 ms (main-thread CPU)', async (t) => {
  assert.ok(layout.size > 290e6, `the transcript is ${layout.size} bytes`);
  const until = layout.starts[80];
  let worst = 0;
  let polls = 0;
  let stop = false;
  // Each ping is bounded by the CPU time the daemon's main thread used across it: on a
  // starved box a ping waits for the CPU, while a page read on the loop spends its read
  // and parse on that thread.
  const cpu = cpuMeter(daemon.pid);
  let worstCpu = 0;
  const poller = (async () => {
    while (!stop) {
      const t0 = performance.now();
      const c0 = cpu.sample();
      const r = await api('/v1/ping');
      worstCpu = Math.max(worstCpu, cpu.sample() - c0);
      assert.strictEqual(r.status, 200);
      worst = Math.max(worst, performance.now() - t0);
      polls++;
      await wait(20);
    }
  })();
  await wait(200);
  const t0 = performance.now();
  const page = await api(`/v1/sessions/${SESS}/transcript?until=${until}`);
  const took = performance.now() - t0;
  await wait(100);
  stop = true;
  await poller;
  t.diagnostic(`page: ${Math.round(took)} ms, ${page.body && page.body.events ? page.body.events.length : '?'} events; `
    + `/v1/ping worst ${Math.round(worst)} ms over ${polls} polls (most daemon main-thread CPU in one ${Math.round(worstCpu)} ms)`);
  assert.strictEqual(page.status, 200, page.text.slice(0, 300));
  assert.ok(page.body.events.length > 100, 'a full page');
  assert.ok(page.body.windowStart < until);
  cpu.check();
  assert.ok(worstCpu < CPU_CEILING_MS, `/v1/ping used ${Math.round(worstCpu)} ms of the daemon main thread's CPU behind a history page (it waited ${Math.round(worst)} ms)`);
});

test('five pages at once: each is the synchronous reader\'s page on the wire, and RSS stays bounded', async (t) => {
  const s = layout.starts;
  const args = [{ until: s[40] }, { until: s[120] }, { until: s[200], limit: 800 }, { until: s[290] }, {}];
  const base = rss(daemon.pid);
  let peak = base;
  let sampling = true;
  const sampler = (async () => {
    while (sampling) { peak = Math.max(peak, rss(daemon.pid)); await wait(10); }
  })();
  const pages = await Promise.all(args.map((a) => api(`/v1/sessions/${SESS}/transcript?${qs(a)}`)));
  sampling = false;
  await sampler;
  t.diagnostic(`daemon RSS ${Math.round(base / MiB)} MiB before, ${Math.round(peak / MiB)} MiB at the peak`);
  args.forEach((a, i) => {
    const r = pages[i];
    assert.strictEqual(r.status, 200, r.text.slice(0, 300));
    const b = r.body;
    // The route's own fields after the page's, exactly as it lays them out.
    const want = JSON.stringify({
      ...readTranscript(transcript, routeArgs(a)),
      modelDisplay: b.modelDisplay, state: b.state, claudeSessionId: b.claudeSessionId,
      activity: b.activity, tasks: b.tasks, bgAgents: b.bgAgents,
    });
    assert.ok(r.text === want, `${JSON.stringify(a)}: the wire differs from the synchronous reader's page`);
  });
  // At most two pages are read at once, each in at most one 64 MiB window; the
  // slack is the reader threads themselves and the records a page keeps parsed.
  assert.ok(peak - base <= 2 * 64 * MiB + 160 * MiB, `RSS grew ${Math.round((peak - base) / MiB)} MiB`);
});

test('a transcript the reader cannot read answers a 500 that says so; the next page works', async () => {
  const bad = await api(`/v1/sessions/${BROKEN}/transcript`);
  assert.strictEqual(bad.status, 500, bad.text);
  assert.match(bad.body.error, /transcript could not be read/);
  assert.ok(!bad.body.error.includes(tmp), 'no host path in the answer');
  const good = await api(`/v1/sessions/${SESS}/transcript?until=${layout.starts[60]}`);
  assert.strictEqual(good.status, 200, good.text.slice(0, 300));
  assert.ok(good.body.events.length > 100);
});
