'use strict';
// lib/sessiongraph: the async walk (/graph, /overview, the project dashboard)
// reads agent transcripts OFF the event loop. On this host a synchronous read of
// a transcript Claude is appending to sat in the kernel (state D, __lock_buffer)
// for 7.6 s of one 8.1 s /graph, and every other request waited behind it.
//
// The slow disk is simulated by making fs.readSync slow (a blocked syscall holds
// the thread that issued it, which is what a sync read on the loop does to the
// daemon). A cheap HTTP route in this process must keep answering within 100 ms
// while the walk runs (red on the old walk), the walk must compute exactly what
// the sync walk computes (guard), and walks that overlap, async and sync, must
// never parse a byte twice (guard).
//
// Synthetic transcripts in temp dirs; no daemon is started.
// SESSIONGRAPH_LIB (tests only) points the file at another copy of the module.

const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const http = require('node:http');
const os = require('node:os');
const path = require('node:path');

const sg = require(process.env.SESSIONGRAPH_LIB || '../lib/sessiongraph');
const { cpuMeter, CPU_CEILING_MS } = require('./mainthread-cpu');

const scratchDirs = [];
after(() => { for (const d of scratchDirs) fs.rmSync(d, { recursive: true, force: true }); });

const T0 = Date.parse('2026-12-05T10:00:00.000Z');
const iso = (s) => new Date(T0 + s * 1000).toISOString();

/** A parent transcript and `agents` agent transcripts, each with request lines among its records. */
function store({ agents = 6, records = 400 } = {}) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'sg-offloop-'));
  scratchDirs.push(dir);
  const sessionId = '0a1b2c3d-0000-4000-8000-000000000001';
  const file = path.join(dir, `${sessionId}.jsonl`);
  const pad = 'p'.repeat(6000);
  const lines = (who, n, base) => {
    const out = [];
    for (let i = 0; i < n; i++) {
      const s = base + i * 3;
      out.push(JSON.stringify({ type: 'api-request', timestamp: iso(s), body: pad }));
      out.push(JSON.stringify({ type: 'user', timestamp: iso(s + 1), uuid: `${who}-u${i}`, message: { role: 'user', content: `q${i}` } }));
      out.push(JSON.stringify({
        type: 'assistant', timestamp: iso(s + 2), uuid: `${who}-a${i}`,
        message: { role: 'assistant', model: 'm', content: [{ type: 'text', text: `a${i}` }], usage: { input_tokens: 10 + i, output_tokens: 5 } },
      }));
    }
    // Ends on a request line: the walk has to settle its clock from it.
    out.push(JSON.stringify({ type: 'api-request', timestamp: iso(base + n * 3 + 9), body: pad }));
    return out.join('\n') + '\n';
  };
  fs.writeFileSync(file, lines('main', records, 0));
  const sub = path.join(dir, sessionId, 'subagents');
  fs.mkdirSync(sub, { recursive: true });
  for (let k = 0; k < agents; k++) {
    fs.writeFileSync(path.join(sub, `agent-a${String(k).padStart(15, '0')}.jsonl`), lines(`ag${k}`, records, 100 + k));
  }
  return { dir, file, sessionId, sub };
}

/** fs.readSync made to block like a read stuck in the kernel, while `on`; `big` counts reads of 256 KB or more. */
function slowSyncReads(ms) {
  const real = fs.readSync;
  const st = { on: false, calls: 0, big: 0 };
  fs.readSync = function slowReadSync(...args) {
    if (st.on) {
      st.calls++;
      if (Number(args[3]) >= 256 * 1024) st.big++;
      const end = Date.now() + ms; while (Date.now() < end) { /* blocked */ }
    }
    return real.apply(this, args);
  };
  st.restore = () => { fs.readSync = real; };
  return st;
}

test('the walk\'s own step reads (2 MB at a time) never run on the loop', async () => {
  const s = store({ agents: 6, records: 400 });
  sg.resetCache();
  const slow = slowSyncReads(0);
  try {
    slow.on = true;
    assert.ok(await sg.sessionGraphAsync(s.file, s.sessionId, { now: T0 + 10_000_000 }));
  } finally { slow.on = false; slow.restore(); }
  // Red on the old walk: every step was an fs.readSync of up to 2 MB.
  assert.equal(slow.big, 0, `${slow.big} step reads of 256 KB+ ran on the loop (of ${slow.calls} sync reads)`);
});

// Was a todo until Train F P3b moved the rest off the loop too: collectAgents'
// task head, meta and journal reads, and finishGraph's catch-up walk.
test('attack 3: while the async walk reads a big store on a slow disk, a cheap route answers within 100 ms (main-thread CPU)', async () => {
  const s = store({ agents: 6, records: 400 });
  sg.resetCache();
  const srv = http.createServer((q, r) => r.end('ok'));
  await new Promise((r) => srv.listen(0, '127.0.0.1', r));
  const port = srv.address().port;
  const slow = slowSyncReads(150);
  const lat = [];
  let walking = true;
  // Latency counts from when the ping was DUE: a loop held between pings delays the send itself.
  // Each ping's window is bounded by the CPU time this process's main thread used in it, from
  // when the ping was scheduled to its answer: on a starved box a ping waits for the CPU.
  const cpu = cpuMeter(process.pid);
  let worstCpu = 0;
  const pinger = (async () => {
    let due = Date.now();
    let c0 = cpu.sample();
    while (walking) {
      await new Promise((resolve) => http.get({ host: '127.0.0.1', port, path: '/ping', agent: false }, (res) => { res.resume(); res.on('end', resolve); }).on('error', resolve));
      lat.push(Date.now() - due);
      const c1 = cpu.sample();
      worstCpu = Math.max(worstCpu, c1 - c0);
      c0 = c1;
      due = Date.now() + 20;
      await new Promise((r) => setTimeout(r, 20));
    }
  })();
  // ⚠ WALK AGAIN, COLD, UNTIL THREE PINGS HAVE LANDED. One walk of this store took
  // ~400 ms here but the WHOLE test took 71 ms on a CI runner, so its walk was over
  // before a third ping could land ("only 1 pings landed"): the count measured the
  // machine, not the loop. A loop the walks hold still lands no pings, and the
  // ceiling turns that into the same failure.
  let g;
  let walks = 0;
  const ceiling = Date.now() + 5000;
  try {
    slow.on = true;
    do {
      sg.resetCache();
      g = await sg.sessionGraphAsync(s.file, s.sessionId, { now: T0 + 10_000_000 });
      walks++;
    } while (lat.length < 3 && Date.now() < ceiling);
  } finally { slow.on = false; walking = false; await pinger; slow.restore(); srv.close(); }
  assert.ok(g, 'the walk answered');
  const worst = Math.max(...lat);
  assert.ok(lat.length >= 3, `only ${lat.length} pings landed in ${walks} walks`);
  cpu.check();
  assert.ok(worstCpu < CPU_CEILING_MS, `a cheap route's window used ${Math.round(worstCpu)} ms of the main thread's CPU behind the walk (it waited ${worst} ms; ${slow.calls} sync reads on the loop)`);
  assert.equal(slow.calls, 0, `${slow.calls} sync reads ran on the loop`);
});

test('attack 2 (guard): the async walk computes exactly what the sync walk computes, on the same store', async () => {
  const s = store({ agents: 4, records: 300 });
  const now = T0 + 10_000_000;
  sg.resetCache();
  const syncG = sg.sessionGraph(s.file, s.sessionId, { now });
  sg.resetCache();
  const asyncG = await sg.sessionGraphAsync(s.file, s.sessionId, { now });
  assert.deepStrictEqual(asyncG, syncG);
  // And again after the files grow: the cursors carry on from where they were.
  fs.appendFileSync(s.file, JSON.stringify({ type: 'user', timestamp: iso(5000), uuid: 'late', message: { role: 'user', content: 'late' } }) + '\n');
  const more = path.join(s.sub, fs.readdirSync(s.sub)[0]);
  fs.appendFileSync(more, JSON.stringify({ type: 'api-request', timestamp: iso(5001), body: 'x' }) + '\n');
  const asyncG2 = await sg.sessionGraphAsync(s.file, s.sessionId, { now });
  sg.resetCache();
  const syncG2 = sg.sessionGraph(s.file, s.sessionId, { now });
  assert.deepStrictEqual(asyncG2, syncG2);
});

test('attack 4 (guard): two async walks and a sync walk overlapping on one session parse nothing twice', async () => {
  const s = store({ agents: 5, records: 300 });
  const now = T0 + 10_000_000;
  sg.resetCache();
  const a = sg.sessionGraphAsync(s.file, s.sessionId, { now });
  const b = sg.sessionGraphAsync(s.file, s.sessionId, { now });
  await new Promise((r) => setImmediate(r));
  const mid = sg.sessionGraph(s.file, s.sessionId, { now });   // moves the cursors under the async reads
  const [ga, gb] = await Promise.all([a, b]);
  sg.resetCache();
  const fresh = sg.sessionGraph(s.file, s.sessionId, { now });
  assert.deepStrictEqual(ga, fresh);
  assert.deepStrictEqual(gb, fresh);
  assert.deepStrictEqual(mid, fresh);
});
