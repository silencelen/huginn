'use strict';
// The reads of LIVE transcripts that P3 left on the event loop (Train F, P3b):
// the project watch's per-member reads (lastWorkAt, sentMessageSince), the
// report tick's re-check of a stalled line, the /agents listing (task heads,
// tails, metas, run journals) and the graph's catch-up walk.
//
// On this host a synchronous read of a transcript Claude is appending to can sit
// in the kernel (state D, __lock_buffer) while the filesystem journal commits,
// and the whole daemon waits with it: 52 freezes of 7-42 s on 12-05, most with
// no route in flight. The slow disk is simulated as P3's test does: fs.readSync
// and fs.readFileSync of files under the fixture root block while `on`.
//
// Synthetic transcripts in temp dirs; no daemon is started.

const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const http = require('node:http');
const os = require('node:os');
const path = require('node:path');
const { spawnSync } = require('node:child_process');

const transcript = require('../lib/transcript');
const agents = require('../lib/agents');
const { cpuMeter, CPU_CEILING_MS } = require('./mainthread-cpu');
const sg = require('../lib/sessiongraph');

const APPD_SRC = fs.readFileSync(path.join(__dirname, '..', 'huginn-appd.js'), 'utf8');

const scratchDirs = [];
const scratch = (prefix) => { const d = fs.mkdtempSync(path.join(os.tmpdir(), prefix)); scratchDirs.push(d); return d; };
after(() => { for (const d of scratchDirs) fs.rmSync(d, { recursive: true, force: true }); });

const NOW = 1_800_000_000;
const iso = (s) => new Date(s * 1000).toISOString();
const L = (o) => `${JSON.stringify(o)}\n`;

/** Sync reads of files under `root` block for `ms` while `on` (a read stuck in the kernel holds its thread). */
function slowSyncReads(root, ms) {
  const real = { openSync: fs.openSync, closeSync: fs.closeSync, readSync: fs.readSync, readFileSync: fs.readFileSync };
  const fds = new Set();
  const st = { on: false, calls: 0, where: [] };
  const under = (p) => typeof p === 'string' && p.startsWith(root);
  const block = (what) => {
    st.calls++;
    if (st.where.length < 5) st.where.push(what);
    const end = Date.now() + ms; while (Date.now() < end) { /* blocked */ }
  };
  fs.openSync = function openSync(p, ...a) { const fd = real.openSync.call(this, p, ...a); if (under(p)) fds.add(fd); return fd; };
  fs.closeSync = function closeSync(fd, ...a) { fds.delete(fd); return real.closeSync.call(this, fd, ...a); };
  fs.readSync = function readSync(fd, ...a) { if (st.on && fds.has(fd)) block('readSync'); return real.readSync.call(this, fd, ...a); };
  fs.readFileSync = function readFileSync(p, ...a) {
    if (st.on && (under(p) || fds.has(p))) block(`readFileSync ${path.basename(String(p))}`);
    return real.readFileSync.call(this, p, ...a);
  };
  st.restore = () => Object.assign(fs, real);
  return st;
}

/**
 * A cheap HTTP route pinged every 20 ms while `work` runs; latency counts from when a ping was DUE. With `cpuPid`,
 * `worstCpu` is the most CPU time that process's main thread used in one ping's window: from when the ping was
 * scheduled (it falls due 20 ms later, and a loop held in between delays its send) to its answer.
 */
async function pingWhile(work, cpuPid) {
  const srv = http.createServer((q, r) => r.end('ok'));
  await new Promise((r) => srv.listen(0, '127.0.0.1', r));
  const port = srv.address().port;
  const lat = [];
  const cpu = cpuPid ? cpuMeter(cpuPid) : null;
  let worstCpu = 0;
  let going = true;
  const pinger = (async () => {
    let due = Date.now();
    let c0 = cpu && cpu.sample();
    while (going) {
      await new Promise((resolve) => http.get({ host: '127.0.0.1', port, path: '/ping', agent: false },
        (res) => { res.resume(); res.on('end', resolve); }).on('error', resolve));
      lat.push(Date.now() - due);
      if (cpu) { const c1 = cpu.sample(); worstCpu = Math.max(worstCpu, c1 - c0); c0 = c1; }
      due = Date.now() + 20;
      await new Promise((r) => setTimeout(r, 20));
    }
  })();
  let out;
  try { out = await work(); } finally { going = false; await pinger; srv.close(); }
  return { out, lat, worst: Math.max(0, ...lat), worstCpu, cpu };
}

/** A member transcript: work records, a SendMessage call at `sendAt` (a record index), request records between. */
function memberFile(dir, name, { records = 40, sendAt = 10, tailPad = 0 } = {}) {
  const file = path.join(dir, `${name}.jsonl`);
  const pad = 'p'.repeat(3000);
  let out = '';
  for (let i = 0; i < records; i++) {
    out += L({ type: 'user', timestamp: iso(NOW - 5000 + i * 10), message: { role: 'user', content: `q${i}` } });
    const content = i === sendAt
      ? [{ type: 'tool_use', id: `t${i}`, name: 'SendMessage', input: { to: 'lead', message: 'done' } }]
      : [{ type: 'text', text: `a${i}` }];
    out += L({ type: 'assistant', timestamp: iso(NOW - 5000 + i * 10 + 5), message: { role: 'assistant', model: 'm', content } });
    out += L({ type: 'api-request', timestamp: iso(NOW - 5000 + i * 10 + 6), body: pad });
  }
  // Request records after the last work: past 256 KB, the first tail try finds nothing.
  for (let k = 0; k < tailPad; k++) out += L({ type: 'api-request', timestamp: iso(NOW - 100 + k), body: pad });
  fs.writeFileSync(file, out);
  return file;
}

/** `count` agents under one session's subagents/, a third of them in a workflow run with a journal. */
function agentStore(count) {
  const root = scratch('offloop-agents-');
  const dir = path.join(root, 'subagents');
  const run = path.join(dir, 'workflows', 'wf_offloop-run');
  fs.mkdirSync(run, { recursive: true });
  let journal = '';
  for (let i = 0; i < count; i++) {
    const inRun = i % 3 === 0;
    const where = inRun ? run : dir;
    const id = `a${String(i).padStart(6, '0')}`;
    const file = path.join(where, `agent-${id}.jsonl`);
    fs.writeFileSync(file, [
      { type: 'user', timestamp: iso(NOW - 900), message: { role: 'user', content: `Task ${i}: check the thing` } },
      {
        type: 'assistant', requestId: `r${i}`, timestamp: iso(NOW - 850),
        message: { role: 'assistant', model: 'claude-opus-5', content: [{ type: 'tool_use', id: `tu${i}`, name: 'Bash', input: { command: `ls ${i}` } }] },
      },
      { type: 'api-request', timestamp: iso(NOW - 840), body: 'r'.repeat(2000) },
      {
        type: 'assistant', requestId: `r${i}b`, timestamp: iso(NOW - 800),
        message: { role: 'assistant', model: 'claude-opus-5', content: [{ type: 'text', text: `Finished ${i}.` }] },
      },
    ].map(L).join(''));
    if (i % 5 !== 4) {   // every fifth has no meta: the orphan case
      fs.writeFileSync(path.join(where, `agent-${id}.meta.json`),
        JSON.stringify({ agentType: inRun ? 'workflow-subagent' : 'Explore', spawnDepth: 1, description: `job ${i}` }));
    }
    const at = new Date((NOW - 600 - i) * 1000);
    fs.utimesSync(file, at, at);
    if (inRun) {
      journal += L({ type: 'started', agentId: id });
      if (i % 2 === 0) journal += L({ type: 'result', agentId: id, result: { summary: `Done ${i}.` } });
      else if (i % 9 === 3) journal += L({ type: 'failed', agentId: id });
    }
  }
  fs.writeFileSync(path.join(run, 'journal.jsonl'), journal);
  return { root, dir, run };
}

/** A session with a parent transcript and agents (one in a workflow run with a journal and metas). */
function graphStore({ agentsN = 3, records = 150 } = {}) {
  const root = scratch('offloop-graph-');
  const sessionId = '0a1b2c3d-0000-4000-8000-00000000000b';
  const file = path.join(root, `${sessionId}.jsonl`);
  const pad = 'p'.repeat(6000);
  const lines = (who, n, base) => {
    let out = '';
    for (let i = 0; i < n; i++) {
      const s = base + i * 3;
      out += L({ type: 'api-request', timestamp: iso(NOW - 90_000 + s), body: pad });
      out += L({ type: 'user', timestamp: iso(NOW - 90_000 + s + 1), uuid: `${who}-u${i}`, message: { role: 'user', content: `q${i}` } });
      out += L({
        type: 'assistant', timestamp: iso(NOW - 90_000 + s + 2), uuid: `${who}-a${i}`,
        message: { role: 'assistant', model: 'm', content: [{ type: 'text', text: `a${i}` }], usage: { input_tokens: 10 + i, output_tokens: 5 } },
      });
    }
    return out;
  };
  fs.writeFileSync(file, lines('main', records, 0));
  const sub = path.join(root, sessionId, 'subagents');
  const run = path.join(sub, 'workflows', 'wf_graph-run');
  fs.mkdirSync(run, { recursive: true });
  const files = [];
  for (let k = 0; k < agentsN; k++) {
    const where = k === 0 ? run : sub;
    const id = `a${String(k).padStart(15, '0')}`;
    const f = path.join(where, `agent-${id}.jsonl`);
    fs.writeFileSync(f, lines(`ag${k}`, records, 100 + k));
    fs.writeFileSync(path.join(where, `agent-${id}.meta.json`), JSON.stringify({ agentType: 'Explore', spawnDepth: 1 }));
    files.push({ f, id });
  }
  fs.writeFileSync(path.join(run, 'journal.jsonl'), L({ type: 'started', agentId: files[0].id }));
  return { root, file, sessionId, files, journal: path.join(run, 'journal.jsonl') };
}

/** The body of `function name(` in the daemon's source, through its closing line. */
function body(name) {
  const at = APPD_SRC.search(new RegExp(`\\n(async )?function ${name}\\(`));
  assert.ok(at >= 0, `function ${name} is in huginn-appd.js`);
  return APPD_SRC.slice(at, APPD_SRC.indexOf('\n}\n', at) + 2);
}

// ------------------------------------------------------------------ attack 1

test('attack 1a: the watch\'s member reads (lastWorkAt, sentMessageSince) over 10 members never run on the loop (main-thread CPU)', async () => {
  const root = scratch('offloop-members-');
  const files = [];
  for (let i = 0; i < 10; i++) files.push(memberFile(root, `m${i}`, { tailPad: i % 2 ? 120 : 0 }));
  const slow = slowSyncReads(root, 150);
  let r;
  try {
    slow.on = true;
    r = await pingWhile(async () => {
      const out = [];
      for (const f of files) out.push([await transcript.lastWorkAtAsync(f), await transcript.sentMessageSinceAsync(f, 0)]);
      return out;
    }, process.pid);
  } finally { slow.on = false; slow.restore(); }
  assert.equal(slow.calls, 0, `${slow.calls} sync reads ran on the loop (${slow.where.join(', ')})`);
  r.cpu.check();
  assert.ok(r.worstCpu < CPU_CEILING_MS, `a cheap route's window used ${Math.round(r.worstCpu)} ms of the main thread's CPU behind the member reads (it waited ${r.worst} ms)`);
  for (const [at, sent] of r.out) { assert.equal(typeof at, 'number'); assert.equal(sent, true); }
});

test('attack 1a: the daemon\'s watch and report tick call only the off-loop readers', () => {
  const watch = body('watchProject');
  assert.doesNotMatch(watch, /\blastWorkAt\(|\bsentMessageSince\(|statSync\(/, 'watchProject reads a transcript on the loop');
  assert.match(watch, /await transcriptLib\.lastWorkAtAsync\(|await lastWorkAtAsync\(/);
  assert.match(watch, /sentMessageSinceAsync\(/);
  assert.match(body('reconcileProjectsPass'), /await watchProject\(/);
  // The tick's re-check of a stalled line: read off the loop before the digest pass, which only looks it up.
  const tick = body('reportTick');
  assert.match(tick, /await stalledWorkAt\(/);
  assert.match(body('deliverDigests'), /liveNotices\([^)]*workAt\)/);
  assert.match(body('liveNotices'), /workAt \? workAt\(/);
});

test('attack 1b: /agents?all=1 over 200 agents reads every head, tail, meta and journal off the loop (main-thread CPU)', async () => {
  const s = agentStore(200);
  agents.resetAgentCaches();
  const slow = slowSyncReads(s.root, 25);
  let r;
  try {
    slow.on = true;
    r = await pingWhile(() => agents.listAgentsAsync(s.dir, NOW, fs, 200, { all: true }), process.pid);
  } finally { slow.on = false; slow.restore(); }
  assert.equal(r.out.length, 200);
  assert.equal(slow.calls, 0, `${slow.calls} sync reads ran on the loop (${slow.where.join(', ')})`);
  r.cpu.check();
  assert.ok(r.worstCpu < CPU_CEILING_MS, `a cheap route's window used ${Math.round(r.worstCpu)} ms of the main thread's CPU behind the listing (it waited ${r.worst} ms)`);
});

test('attack 1c: the graph\'s catch-up (bytes that landed during the pauses) reads off the loop, agents and journal too', async () => {
  const s = graphStore();
  sg.resetCache();
  agents.resetAgentCaches();
  const now = NOW * 1000;
  let grown = 0;
  const grow = () => {
    grown++;
    fs.appendFileSync(s.file, L({ type: 'user', timestamp: iso(NOW - 10 + grown), uuid: `late${grown}`, message: { role: 'user', content: 'late' } }));
    for (const { f } of s.files) {
      fs.appendFileSync(f, L({
        type: 'assistant', timestamp: iso(NOW - 10 + grown), uuid: `${path.basename(f)}-late${grown}`,
        message: { role: 'assistant', model: 'm', content: [{ type: 'text', text: 'late' }], usage: { input_tokens: 3, output_tokens: 1 } },
      }));
    }
    fs.appendFileSync(s.journal, L({ type: grown === 2 ? 'result' : 'started', agentId: s.files[0].id, result: { summary: 'ok' } }));
  };
  // Every pause of the walk proper lands new bytes, so the catch-up has parent, agent and journal bytes to read.
  const pause = () => { if (grown < 4) grow(); return new Promise((r) => setImmediate(r)); };
  const slow = slowSyncReads(s.root, 150);
  let g;
  try {
    slow.on = true;
    g = (await pingWhile(() => sg.sessionGraphAsync(s.file, s.sessionId, { now, pause }))).out;
  } finally { slow.on = false; slow.restore(); }
  assert.ok(grown >= 2, `the walk paused ${grown} times`);
  assert.equal(slow.calls, 0, `${slow.calls} sync reads ran on the loop (${slow.where.join(', ')})`);
  // attack 2: the same answer as a fresh sync walk of the same (final) files.
  sg.resetCache();
  agents.resetAgentCaches();
  assert.deepStrictEqual(g, sg.sessionGraph(s.file, s.sessionId, { now }));
});

// ------------------------------------------------------------------ attack 2

test('attack 2: lastWorkAtAsync and sentMessageSinceAsync answer what the sync readers answer, file for file', async () => {
  const root = scratch('offloop-same-');
  const cases = [
    memberFile(root, 'plain'),
    memberFile(root, 'deep', { tailPad: 120 }),         // the work is past the first 256 KB try
    memberFile(root, 'nosend', { sendAt: -1 }),
    memberFile(root, 'tiny', { records: 1, sendAt: 0 }),
  ];
  const empty = path.join(root, 'empty.jsonl'); fs.writeFileSync(empty, '');
  const junk = path.join(root, 'junk.jsonl'); fs.writeFileSync(junk, 'not json\n{"type":"user"}\n');
  cases.push(empty, junk, path.join(root, 'missing.jsonl'));
  // Each reader gets its own copy: the cache would otherwise hand one the other's answer.
  const twin = (f) => { const t = f.replace(/\.jsonl$/, '.twin.jsonl'); if (fs.existsSync(f)) fs.copyFileSync(f, t); return t; };
  const check = async (label) => {
    for (const f of cases) {
      const t = twin(f);
      assert.strictEqual(await transcript.lastWorkAtAsync(t), transcript.lastWorkAt(f), `lastWorkAt ${path.basename(f)} ${label}`);
      const size = fs.existsSync(f) ? fs.statSync(f).size : 0;
      for (const off of [0, 1000, Math.floor(size / 2), size - 10, size, size + 5, NaN, -1]) {
        assert.strictEqual(await transcript.sentMessageSinceAsync(f, off), transcript.sentMessageSince(f, off),
          `sentMessageSince ${path.basename(f)} @${off} ${label}`);
      }
    }
  };
  await check('as written');
  for (const f of cases.slice(0, 4)) fs.appendFileSync(f, L({ type: 'system', timestamp: iso(NOW + 7), subtype: 'x' }));
  await check('after an append');
  for (const f of cases.slice(0, 4)) fs.truncateSync(f, Math.floor(fs.statSync(f).size / 3));
  await check('after a truncation');
});

test('attack 2: a file cut short or grown while lastWorkAtAsync reads it gives a before or after answer, then the right one', async () => {
  const root = scratch('offloop-midread-');
  const f = memberFile(root, 'mid', { records: 60 });
  const before = transcript.lastWorkAt(memberFile(root, 'mid-before', { records: 60 }));
  const realOpen = fs.promises.open;
  for (const change of ['cut', 'grow']) {
    const g = memberFile(root, `mid-${change}`, { records: 60 });
    fs.promises.open = async (...a) => {
      const fh = await realOpen(...a);
      if (a[0] === g) {
        if (change === 'cut') fs.truncateSync(g, Math.floor(fs.statSync(g).size / 2));
        else fs.appendFileSync(g, L({ type: 'user', timestamp: iso(NOW + 99), message: { role: 'user', content: 'more' } }));
      }
      return fh;
    };
    let got;
    try { got = await transcript.lastWorkAtAsync(g); } finally { fs.promises.open = realOpen; }
    const twin = path.join(root, `mid-${change}-after.jsonl`);
    fs.copyFileSync(g, twin);
    const afterAns = transcript.lastWorkAt(twin);
    assert.ok([before, afterAns, null].includes(got), `${change}: ${got} is neither ${before} nor ${afterAns}`);
    assert.strictEqual(await transcript.lastWorkAtAsync(g), afterAns, `${change}: the next look reads the file as it is now`);
  }
  assert.ok(f);
});

test('attack 2: the async listing equals the sync listing (task heads, last lines, statuses, journal summaries, metas), and after growth', async () => {
  const s = agentStore(30);
  agents.resetAgentCaches();
  const syncRows = agents.listAgents(s.dir, NOW, fs, 200, { all: true });
  agents.resetAgentCaches();
  const asyncRows = await agents.listAgentsAsync(s.dir, NOW, fs, 200, { all: true });
  assert.deepStrictEqual(asyncRows, syncRows);
  assert.ok(asyncRows.some((a) => a.summary) && asyncRows.some((a) => a.status === 'orphan') && asyncRows.some((a) => a.task));
  // Grown files and a grown journal, read through the async caches, against a cold sync listing.
  const one = path.join(s.run, 'agent-a000003.jsonl');
  fs.appendFileSync(one, L({ type: 'assistant', timestamp: iso(NOW - 10), message: { role: 'assistant', model: 'm', content: [{ type: 'text', text: 'Later.' }] } }));
  fs.appendFileSync(path.join(s.run, 'journal.jsonl'), L({ type: 'result', agentId: 'a000003', result: { summary: 'Late result.' } }));
  const asyncRows2 = await agents.listAgentsAsync(s.dir, NOW, fs, 200, { all: true });
  agents.resetAgentCaches();
  assert.deepStrictEqual(asyncRows2, agents.listAgents(s.dir, NOW, fs, 200, { all: true }));
  assert.equal(asyncRows2.find((a) => a.id === 'a000003').summary, 'Late result.');
});

test('attack 2: two async listings overlapping on one cold store answer the same rows as one sync listing', async () => {
  const s = agentStore(24);
  agents.resetAgentCaches();
  const [a, b] = await Promise.all([
    agents.listAgentsAsync(s.dir, NOW, fs, 200, { all: true }),
    agents.listAgentsAsync(s.dir, NOW, fs, 200, { all: true }),
  ]);
  agents.resetAgentCaches();
  const want = agents.listAgents(s.dir, NOW, fs, 200, { all: true });
  assert.deepStrictEqual(a, want);
  assert.deepStrictEqual(b, want);
});

// ------------------------------------------------------------------ attack 3

test('attack 3 (guard): a report tick never runs twice at once; the off-loop reads sit inside its one-at-a-time hold', () => {
  const tick = body('reportTick');
  const hold = tick.indexOf('reportTickBusy = true');
  assert.ok(tick.indexOf('if (reportTickBusy) return') >= 0 && hold > 0, 'the tick holds a busy flag');
  assert.ok(tick.indexOf('await') > hold, 'nothing is awaited before the hold is taken');
  assert.match(tick, /finally \{ reportTickBusy = false; \}/);
  const pass = body('reconcileProjects');
  assert.ok(pass.indexOf('projectsReconcileBusy = true') < pass.indexOf('await reconcileProjectsPass()'));
});

// ------------------------------------------------------------------ attack 4

test('attack 4 (guard): reads in flight at SIGTERM: clean exit, no read on a closed handle, no warning', () => {
  const lib = (m) => JSON.stringify(path.join(__dirname, '..', 'lib', m));
  const code = `
    const fs = require('node:fs'); const path = require('node:path'); const os = require('node:os');
    const transcript = require(${lib('transcript')}); const agents = require(${lib('agents')});
    const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'offloop-exit-'));
    const sub = path.join(dir, 'subagents'); fs.mkdirSync(sub);
    const line = (t, c) => JSON.stringify({ type: t, timestamp: '2026-12-05T10:00:00.000Z', message: { role: t, content: c } }) + '\\n';
    for (let i = 0; i < 30; i++) fs.writeFileSync(path.join(sub, 'agent-a' + i + '.jsonl'), line('user', 'task ' + i) + line('assistant', 'x'.repeat(40000)));
    const member = path.join(dir, 'm.jsonl'); fs.writeFileSync(member, line('user', 'y'.repeat(300000)).repeat(4));
    const realOpen = fs.promises.open; let reads = 0; let late = 0;
    fs.promises.open = async (...a) => {
      const fh = await realOpen(...a); let closed = false;
      return {
        read: async (...r) => {
          if (closed) late++;
          if (++reads === 3) { process.kill(process.pid, 'SIGTERM'); await new Promise((ok) => setTimeout(ok, 300)); }
          return fh.read(...r);
        },
        close: async () => { closed = true; return fh.close(); },
        stat: async () => fh.stat(),
      };
    };
    process.on('SIGTERM', () => { setTimeout(() => { fs.rmSync(dir, { recursive: true, force: true }); process.stdout.write('late=' + late); process.exit(0); }, 50); });
    agents.listAgentsAsync(sub, 1800000000, fs, 200, { all: true }).then(() => process.stdout.write('done;'));
    transcript.lastWorkAtAsync(member).then(() => process.stdout.write('w;'));
    transcript.sentMessageSinceAsync(member, 0).then(() => process.stdout.write('s;'));
  `;
  const r = spawnSync(process.execPath, ['-e', code], { timeout: 30_000, encoding: 'utf8' });
  assert.equal(r.error, undefined, String(r.error));
  assert.equal(r.status, 0, r.stderr);
  assert.equal(r.stderr, '');
  assert.match(r.stdout, /late=0$/);
});

// ------------------------------------------------------------------ attack 5

test('attack 5: the lag logger can name the report tick and the project watch whenever they run, the first run included', () => {
  // assert.ok, not assert.match: a failed match would print the whole daemon source.
  assert.ok(/setInterval\(marked\('reports', \(\) => reportTick\(\)/.test(APPD_SRC), 'the report tick is marked');
  assert.ok(/setInterval\(marked\('projects reconcile', \(\) => reconcileProjects\(\)/.test(APPD_SRC), 'the watch is marked');
  // The first projects pass (the watch) used to run unmarked: a lag line during it said "nothing marked".
  assert.ok(/setTimeout\(marked\('projects reconcile', \(\) => reconcileProjects\(\)/.test(APPD_SRC), 'the first watch is marked');
});
