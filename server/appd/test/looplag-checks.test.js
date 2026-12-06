'use strict';
// Hostile checks on the loop-lag logger (lib/looplag) and its wiring in the
// daemon: marked() around the periodic ticks, the route marks held until the
// response closes, and HUGINN_APPD_LOOP_LAG_MS. marked() and the threshold parse
// are cut from huginn-appd.js itself, so these check the shipped text. A test
// named "(guard)" passed on the first run; the others name the defect they prove.
//
// No daemon is started; one test runs 30 s of real loop, two run child processes.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const http = require('node:http');
const path = require('node:path');
const { spawnSync } = require('node:child_process');

const { createLoopLag } = require('../lib/looplag');

const DAEMON_SRC = fs.readFileSync(path.join(__dirname, '..', 'huginn-appd.js'), 'utf8');
const MARKED_SRC = (/const marked = \(name, fn\) => function markedTick\([\s\S]*?\n\};\n/.exec(DAEMON_SRC) || [''])[0];
const THRESHOLD_SRC = (/const LOOP_LAG_MS = \(\(\) => \{[\s\S]*?\n\}\)\(\);\n/.exec(DAEMON_SRC) || [''])[0];

/** The daemon's own marked(), bound to `loopLag`. */
function daemonMarked(loopLag) {
  assert.ok(MARKED_SRC, 'marked() not found in huginn-appd.js');
  return new Function('loopLag', `${MARKED_SRC}\nreturn marked;`)(loopLag);
}

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const busy = (ms) => { const end = Date.now() + ms; while (Date.now() < end) { /* sync work */ } };

/** A logger on a hand-driven clock (as in looplag.test.js). */
function fakeLag() {
  let mono = 0;
  let wall = 1_700_000_000_000;
  const lines = [];
  const lag = createLoopLag({ thresholdMs: 1000, intervalMs: 100, log: (s) => lines.push(s), now: () => mono, wallNow: () => wall });
  const advance = (ms) => { mono += ms; wall += ms; };
  return { lag, lines, advance, tick: (ms) => { advance(ms); return lag.check(); } };
}

// ------------------------------------------------------------------ attack 5

test('attack 5 (guard): marked() passes this, args and the result through; a sync throw propagates unchanged', async () => {
  const lag = createLoopLag();
  const marked = daemonMarked(lag);
  const self = { timer: true };
  let seen = null;
  const f = marked('devices', function devices(a, b) { seen = { self: this, a, b, inFlight: lag.inFlight() }; return 7; });
  assert.equal(f.call(self, 1, 'two'), 7);
  assert.deepStrictEqual(seen, { self, a: 1, b: 'two', inFlight: ['devices'] });
  assert.deepStrictEqual(lag.inFlight(), []);
  const boom = new Error('boom');
  assert.throws(() => marked('client flush', () => { throw boom; })(), (e) => e === boom);
  assert.deepStrictEqual(lag.inFlight(), []);
  // An async tick is in flight until it settles, then not.
  let release;
  const p = marked('rounds', () => new Promise((r) => { release = r; }))();
  assert.deepStrictEqual(lag.inFlight(), ['rounds']);
  release(42);
  assert.equal(await p, 42);
  assert.deepStrictEqual(lag.inFlight(), []);
});

test('attack 5 (guard): a tick that rejects with no catch raises the same unhandled rejections as before, no more', () => {
  // In a child: the test runner turns an unhandled rejection into a failure of its own.
  const code = `
    const loopLag = require(${JSON.stringify(path.join(__dirname, '..', 'lib', 'looplag.js'))}).createLoopLag();
    ${MARKED_SRC}
    const seen = [];
    process.on('unhandledRejection', (r) => seen.push(r && r.message));
    const tick = async () => { await null; throw new Error('tick failed'); };
    const turns = (n) => new Promise((r) => { const go = (k) => (k ? setImmediate(() => go(k - 1)) : r()); go(n); });
    (async () => {
      (() => { tick(); })();                                // before: setInterval(() => { tick(); })
      await turns(5); const before = seen.splice(0);
      marked('agent requests', () => tick())();             // after: setInterval(marked(..., () => tick()))
      await turns(5); const afterRes = seen.splice(0);
      marked('alerts', () => tick().catch(() => {}))();     // a caught tick: none, before or after
      await turns(5); const caught = seen.splice(0);
      process.stdout.write(JSON.stringify({ before, after: afterRes, caught, inFlight: loopLag.inFlight() }));
    })();
  `;
  const r = spawnSync(process.execPath, ['-e', code], { timeout: 20_000, encoding: 'utf8' });
  assert.equal(r.status, 0, r.stderr);
  const out = JSON.parse(r.stdout);
  assert.deepStrictEqual(out.before, ['tick failed']);
  assert.deepStrictEqual(out.after, out.before, 'marked() changed the unhandled rejections a failing tick raises');
  assert.deepStrictEqual(out.caught, []);
  assert.deepStrictEqual(out.inFlight, []);
});

// ------------------------------------------------------------------ attack 6

test('attack 6 (guard): 30 s of normal running, with marked ticks and marked keep-alive requests, logs nothing', async () => {
  const lines = [];
  const lag = createLoopLag({ log: (s) => lines.push(s) });   // the daemon's defaults: 1000 ms, 100 ms
  const marked = daemonMarked(lag);
  const srv = http.createServer((req, res) => {
    res.on('close', lag.begin(`${req.method} ${req.url}`));   // as handleRequest marks a route
    setTimeout(() => { busy(3); res.end('ok'); }, 5);
  });
  await new Promise((r) => srv.listen(0, '127.0.0.1', r));
  const agent = new http.Agent({ keepAlive: true, maxSockets: 4 });
  const get = (p) => new Promise((resolve) => http.get({ host: '127.0.0.1', port: srv.address().port, path: p, agent }, (res) => { res.resume(); res.on('end', resolve); }).on('error', resolve));
  const timers = [
    setInterval(marked('devices', () => busy(20)), 250),
    setInterval(marked('rounds', async () => { await sleep(30); busy(15); }), 500),
    setInterval(marked('client flush', () => busy(5)), 1000),
  ];
  lag.start();
  let n = 0;
  try {
    const end = Date.now() + 30_000;
    while (Date.now() < end) { await Promise.all([get('/v1/sessions'), get('/v1/projects')]); n += 2; await sleep(15); }
  } finally {
    lag.stop();
    for (const t of timers) clearInterval(t);
    agent.destroy();
    await new Promise((r) => srv.close(r));
  }
  assert.ok(n > 300, `only ${n} requests ran`);
  assert.deepStrictEqual(lines, []);
});

test('attack 6 (guard): a route is in flight until its response closes: keep-alive, aborted and abandoned responses all end', async () => {
  const lag = createLoopLag();
  const srv = http.createServer((req, res) => {
    res.on('close', lag.begin(`${req.method} ${req.url}`));
    if (req.url === '/never') return;                     // a long-poll whose client goes away
    if (req.url === '/slow') { res.write('a'); setTimeout(() => res.end('b'), 2000); return; }
    res.end('ok');
  });
  await new Promise((r) => srv.listen(0, '127.0.0.1', r));
  const port = srv.address().port;
  const agent = new http.Agent({ keepAlive: true, maxSockets: 2 });
  try {
    for (let i = 0; i < 200; i++) {
      await new Promise((resolve) => http.get({ host: '127.0.0.1', port, path: '/ok', agent }, (res) => { res.resume(); res.on('end', resolve); }));
    }
    const never = http.get({ host: '127.0.0.1', port, path: '/never', agent: false });
    never.on('error', () => { });
    const slow = http.get({ host: '127.0.0.1', port, path: '/slow', agent: false }, (res) => res.once('data', () => slow.destroy()));
    slow.on('error', () => { });
    await sleep(300);
    assert.deepStrictEqual(lag.inFlight().sort(), ['GET /never'], 'only the open long-poll is in flight');
    never.destroy();
    await sleep(300);
    assert.deepStrictEqual(lag.inFlight(), [], 'a response that closed is still marked in flight');
  } finally { agent.destroy(); srv.closeAllConnections(); await new Promise((r) => srv.close(r)); }
});

test('attack 6: open streams and long-polls (the apps keep them for hours) do not crowd out the job that held the loop', () => {
  const f = fakeLag();
  f.lag.check();
  // Nine clients each hold /v1/watch open (?stream=1 for hours, or ?wait= up to 300 s).
  for (let i = 0; i < 9; i++) f.lag.begin('GET /v1/watch');
  for (let i = 0; i < 6000; i++) f.tick(100);             // ten quiet minutes
  const culprit = f.lag.begin('GET /v1/sessions/s2/graph');
  f.advance(2500); culprit();                             // held the loop 2.5 s
  f.tick(100);
  assert.equal(f.lines.length, 1);
  assert.match(f.lines[0], /graph/, `the line does not name what held the loop: ${f.lines[0]}`);
});

test('attack 6: one open stream rides on every held line ahead of the job that held the loop', () => {
  const f = fakeLag();
  f.lag.check();
  f.lag.begin('GET /v1/watch');                           // the phone's ?stream=1, open all day
  for (let i = 0; i < 600; i++) f.tick(100);
  const culprits = ['GET /v1/sessions/a/graph', 'rounds', 'GET /v1/overview', 'state sweep', 'projects reconcile'];
  for (const name of culprits) {
    for (let i = 0; i < 50; i++) f.tick(100);
    const done = f.lag.begin(name);
    f.advance(1500); done();
    f.tick(100);
  }
  assert.equal(f.lines.length, culprits.length);
  const noisy = f.lines.filter((l) => /v1\/watch/.test(l));
  assert.deepStrictEqual(f.lines.map((l) => /in flight: ([^(]+) \(/.exec(l)[1]), culprits,
    `the stream is named first on ${noisy.length} of ${f.lines.length} lines:\n${f.lines.join('\n')}`);
});

test('attack 6 (guard): 10,000 requests in flight and 10,000 ended between two ticks: one short line, bounded lists, cheap check', () => {
  const f = fakeLag();
  f.lag.check();
  for (let i = 0; i < 10_000; i++) f.lag.begin(`GET /v1/r${i}`);
  for (let i = 0; i < 10_000; i++) f.lag.begin(`POST /v1/w${i}`)();
  assert.ok(f.lag.endedCount() <= 256, `kept ${f.lag.endedCount()} ended jobs`);
  f.advance(3000);
  const t0 = process.hrtime.bigint();
  f.lag.check();
  const ms = Number(process.hrtime.bigint() - t0) / 1e6;
  assert.equal(f.lines.length, 1);
  assert.ok(f.lines[0].length < 600, `line is ${f.lines[0].length} chars`);
  assert.match(f.lines[0], /and \d+ more$/);
  assert.ok(ms < 200, `one check over 10,000 in flight took ${ms.toFixed(1)} ms`);
  assert.equal(f.lag.endedCount(), 0);
});

test('attack 6 (guard): HUGINN_APPD_LOOP_LAG_MS=0 starts nothing; SIGTERM stops the logger first', () => {
  assert.ok(THRESHOLD_SRC, 'LOOP_LAG_MS not found in huginn-appd.js');
  const parse = (v) => new Function('process', `${THRESHOLD_SRC}\nreturn LOOP_LAG_MS;`)({ env: v === undefined ? {} : { HUGINN_APPD_LOOP_LAG_MS: v } });
  assert.equal(parse('0'), 0);
  assert.equal(parse(undefined), 1000);
  assert.equal(parse('nope'), 1000);
  assert.equal(parse('-5'), 1000);
  assert.equal(parse('2500'), 2500);
  assert.equal(parse('99999999'), 600_000);
  // The only start is behind the threshold, and nothing else starts the timer.
  assert.deepStrictEqual(DAEMON_SRC.match(/loopLag\.start\(\)/g), ['loopLag.start()']);
  assert.match(DAEMON_SRC, /if \(LOOP_LAG_MS > 0\) loopLag\.start\(\);/);
  // The signal handler stops it before its first await (a slow shutdown is not a held loop).
  const handler = /process\.on\(sig, async \(\) => \{\n\s+if \(shuttingDown\) return;\n\s+shuttingDown = true;\n\s+loopLag\.stop\(\);/.exec(DAEMON_SRC);
  assert.ok(handler, 'the SIGTERM/SIGINT handler does not stop the lag timer first');
});

test('attack 6 (guard): stopped, the logger says nothing about a held loop and keeps nothing; the timer never holds the process', async () => {
  const lines = [];
  const lag = createLoopLag({ log: (s) => lines.push(s) });
  lag.start();
  const job = lag.begin('state sweep');
  await sleep(150);
  lag.stop();                                             // what SIGTERM does
  busy(1300);                                             // a slow shutdown
  await sleep(300);
  job();
  assert.deepStrictEqual(lines, []);
  assert.equal(lag.endedCount(), 0);
  assert.equal(lag.timer(), null);
  // A process with the timer running and 1,000 jobs that never end still exits on its own.
  const lib = path.join(__dirname, '..', 'lib', 'looplag.js');
  const code = `const lag = require(${JSON.stringify(lib)}).createLoopLag({ log: (s) => process.stdout.write(s) });
    lag.start(); for (let i = 0; i < 1000; i++) lag.begin('GET /v1/watch'); setTimeout(() => {}, 300);`;
  const r = spawnSync(process.execPath, ['-e', code], { timeout: 10_000, encoding: 'utf8' });
  assert.equal(r.error, undefined, String(r.error));
  assert.equal(r.status, 0, r.stderr);
  assert.equal(r.stdout, '');
});
