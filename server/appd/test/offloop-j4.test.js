'use strict';
// Train J part 2, J4: the synchronous reads still on the daemon's main thread.
//
// A sampler on a live daemon found its main thread waiting on the disk in
// pread64 of SUBAGENT transcripts (<project>/<session>/subagents/agent-*.jsonl);
// on a busy disk the same kind of call held the loop for seconds. Beside them:
// Claude Code's session registry (<claude dir>/sessions/*.json, a directory
// read and a file read per row whenever the 2 s memo is stale) and an
// existsSync of every session's transcript per row of the session list.
//
// One daemon runs with a preload (offloop-j4-slowfs.js): while a gate file
// exists, each of those synchronous calls made on the MAIN THREAD holds it 2 s
// and is logged with the daemon frames that made it. A FINDING asserts the log
// is empty for its paths, and that what it checks was really read while the
// gate was open: nothing is timed, so a loaded box can neither pass nor fail it.
// A GUARD asserts an answer is the one the synchronous code gives. Every request
// has its own connection and no second try. Scratch folders only; the daemon
// gets a scratch claude dir, data and state dirs and a private tmux socket.
//
// FINDINGs 9-12 are the bounds on a read that never settles (the usage sweep,
// the registry) and the stall noted once: in process, on the daemon's own code.
// Their ticks have no knob for their clocks, so noteStall and the registry
// readers are taken from huginn-appd.js and run with the calls they make stubbed.
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const http = require('node:http');
const vm = require('node:vm');
const util = require('node:util');
const crypto = require('node:crypto');
const { spawn, execFileSync } = require('node:child_process');
require('./no-owner-contact');
require('./tmux-cleanup');
const { stopDaemon } = require('./stop-daemon');
const sg = require('../lib/sessiongraph');
const ledgerLib = require('../lib/usageledger');

const APPD = path.join(__dirname, '..', 'huginn-appd.js');
let PORT = 18360 + (process.pid % 20);   // the block's pick; before() moves to a free port of it (./daemon-port)
const { freePortInBlock, ownDaemon } = require('./daemon-port');
const SESS = `jfour_${process.pid}`;
const SESS_GONE = `jfourgone_${process.pid}`;
const HEX = String(process.pid).padStart(12, '0');
const CLAUDE_ID = `0f4e0000-0000-4000-8000-${HEX}`;
const GONE_ID = `0f4e0000-0000-4000-8001-${HEX}`;
const TMUX_SOCK = `huginn-test-j4-${process.pid}`;
const SLOW_MS = 2000;
const PEER = 'j4-peer-name';

const run = { child: null, tmp: null, token: '', out: '', log: '', gate: '', claude: '', parent: '', agentOne: '' };
const wait = (ms) => new Promise((ok) => setTimeout(ok, ms));
const ticks = async (n = 20) => { for (let i = 0; i < n; i++) await new Promise((ok) => setImmediate(ok)); };
const iso = (ms) => new Date(ms).toISOString();
const L = (o) => `${JSON.stringify(o)}\n`;
const usage = (i, o) => ({ input_tokens: i, output_tokens: o, cache_creation_input_tokens: 0, cache_read_input_tokens: 0 });
const user = (ms, content) => L({ type: 'user', timestamp: iso(ms), message: { role: 'user', content } });
const asst = (ms, id, content, u) => L({
  type: 'assistant', timestamp: iso(ms), requestId: `req_j4_${id}`,
  message: { id: `msg_j4_${id}`, role: 'assistant', model: 'claude-opus-4-1', content, usage: u },
});

/**
 * One request on its own connection, and no second try: a connection the
 * daemon dropped, or a daemon that died, fails the test instead of being
 * retried around.
 */
function api(p) {
  return new Promise((resolve, reject) => {
    const t0 = Date.now();
    const req = http.request({
      host: '127.0.0.1', port: PORT, path: p, method: 'GET', agent: false,
      headers: { Authorization: `Bearer ${run.token}` },
    }, (res) => {
      let text = '';
      res.setEncoding('utf8');
      res.on('data', (c) => { text += c; });
      res.on('end', () => {
        let body = text;
        try { body = JSON.parse(text); } catch { /* not JSON */ }
        resolve({ status: res.statusCode, body, ms: Date.now() - t0 });
      });
      res.on('error', reject);
    });
    req.on('error', reject);
    req.end();
  });
}

function tmux(args) { return execFileSync('tmux', ['-L', TMUX_SOCK, ...args], { encoding: 'utf8' }).trim(); }

/** A session with two agents: one spawned by a Task call it names, one with only a meta file and a first prompt. */
function fixture(claude) {
  const proj = path.join(claude, 'projects', '-tmp-j4-work');
  const sub = path.join(proj, CLAUDE_ID, 'subagents');
  fs.mkdirSync(sub, { recursive: true });
  const t0 = Date.now() - 20 * 60 * 1000;
  const parent = path.join(proj, `${CLAUDE_ID}.jsonl`);
  fs.writeFileSync(parent, user(t0, 'Look at two things.')
    + asst(t0 + 1000, 'p1', [{ type: 'tool_use', id: 'toolu_j4_spawn1', name: 'Task', input: { description: 'First look', prompt: 'Look at the first thing.', subagent_type: 'Explore' } }], usage(50, 10))
    + asst(t0 + 60_000, 'p2', [{ type: 'text', text: 'Both looked at.' }], usage(60, 12)));
  fs.writeFileSync(path.join(sub, 'agent-aj4one.jsonl'), user(t0 + 2000, 'Look at the first thing.')
    + asst(t0 + 3000, 'a1x', [{ type: 'tool_use', id: 'toolu_j4_a1', name: 'Bash', input: { command: 'ls' } }], usage(100, 20))
    + user(t0 + 4000, [{ type: 'tool_result', tool_use_id: 'toolu_j4_a1', content: 'ok' }])
    + asst(t0 + 5000, 'a1y', [{ type: 'text', text: 'First thing done.' }], usage(110, 30)));
  fs.writeFileSync(path.join(sub, 'agent-aj4one.meta.json'), JSON.stringify({ agentType: 'Explore', spawnDepth: 1, toolUseId: 'toolu_j4_spawn1', description: 'First look' }));
  fs.writeFileSync(path.join(sub, 'agent-aj4two.jsonl'), user(t0 + 2500, 'Check the second thing carefully.')
    + asst(t0 + 3500, 'a2x', [{ type: 'text', text: 'Second thing checked.' }], usage(70, 15)));
  fs.writeFileSync(path.join(sub, 'agent-aj4two.meta.json'), JSON.stringify({ agentType: 'general-purpose', spawnDepth: 2 }));
  // Claude Code's registry: this session's row (its own name differs from the tmux name) and three others.
  const reg = path.join(claude, 'sessions');
  fs.mkdirSync(reg);
  fs.writeFileSync(path.join(reg, `${process.pid}.json`), JSON.stringify({
    pid: process.pid, sessionId: CLAUDE_ID, name: PEER, nameSource: 'user', entrypoint: 'cli', kind: 'interactive', status: 'idle', cwd: '/tmp',
  }));
  for (let i = 1; i <= 3; i++) {
    fs.writeFileSync(path.join(reg, `${900000 + i}.json`), JSON.stringify({
      pid: 900000 + i, sessionId: `0f4e0000-0000-4000-8002-00000000000${i}`, name: `other-${i}`, entrypoint: 'cli', status: 'idle',
    }));
  }
  return parent;
}

before(async () => {
  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'offloop-j4-'));
  run.tmp = tmp;
  run.token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), run.token, { mode: 0o600 });
  for (const d of ['data', 'state', 'claude']) fs.mkdirSync(path.join(tmp, d));
  run.claude = path.join(tmp, 'claude');
  run.parent = fixture(run.claude);
  run.agentOne = path.join(run.claude, 'projects', '-tmp-j4-work', CLAUDE_ID, 'subagents', 'agent-aj4one.jsonl');
  tmux(['new-session', '-d', '-s', SESS, '-c', tmp, '-x', '80', '-y', '24', 'cat >/dev/null']);
  tmux(['new-session', '-d', '-s', SESS_GONE, '-c', tmp, '-x', '80', '-y', '24', 'cat >/dev/null']);
  const now = Math.floor(Date.now() / 1000);
  fs.writeFileSync(path.join(tmp, 'state', SESS), JSON.stringify({ state: 'idle', sessionId: CLAUDE_ID, transcript: run.parent, cwd: tmp, ts: now }));
  fs.writeFileSync(path.join(tmp, 'state', SESS_GONE), JSON.stringify({
    state: 'idle', sessionId: GONE_ID, transcript: path.join(run.claude, 'projects', '-tmp-j4-work', `${GONE_ID}.jsonl`), cwd: tmp, ts: now,
  }));
  run.log = path.join(tmp, 'slow.log');
  run.gate = path.join(tmp, 'slow.gate');
  fs.writeFileSync(run.log, '');
  // Another run of this file (another clone, on the same box) may hold this
  // port: the daemon could not listen, and the setup read another's answers.
  PORT = await freePortInBlock(18360, PORT);
  const child = spawn(process.execPath, [APPD], {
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
      HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
      NODE_OPTIONS: `--require ${path.join(__dirname, 'offloop-j4-slowfs.js')}`,
      J4_SLOW_ROOT: run.claude,
      J4_SLOW_MS: String(SLOW_MS),
      J4_SLOW_LOG: run.log,
      J4_SLOW_GATE: run.gate,
    },
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  const from = run.out.length;   // nothing of this child is read yet: what it prints starts here
  run.child = child;
  child.stdout.on('data', (b) => { run.out += b; });
  child.stderr.on('data', (b) => { run.out += b; });
  for (let i = 0; i < 300; i++) {
    try { if ((await api('/v1/ping')).status === 200) break; } catch { /* not up yet */ }
    await wait(100);
  }
  await ownDaemon(child, () => run.out.slice(from), PORT);   // what answered is this daemon, or the error says what it printed
  if ((await api('/v1/scratchpads')).status === 401) throw new Error(`port ${PORT} is held by another huginn-appd`);
});

after(async () => {
  await stopDaemon(run.child);
  try { tmux(['kill-server']); } catch { /* no server */ }
  if (run.tmp) fs.rmSync(run.tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

/** [work] with the slow disk on; the targeted calls the main thread made meanwhile, one line each. */
async function slowDuring(work) {
  fs.writeFileSync(run.log, '');
  fs.writeFileSync(run.gate, '');
  let out;
  try { out = await work(); } finally { fs.rmSync(run.gate, { force: true }); }
  return { out, lines: fs.readFileSync(run.log, 'utf8').split('\n').filter(Boolean) };
}
const agentReads = (lines) => lines.filter((l) => /^(readSync|readFileSync) \S*[\\/]subagents[\\/]/.test(l));
const registryReads = (lines) => lines.filter((l) => /^(readdirSync|readFileSync|readSync) sessions\b/.test(l));
const transcriptChecks = (lines) => lines.filter((l) => /^existsSync /.test(l));

async function sweptUsage(ms = 120_000) {
  const end = Date.now() + ms;
  let r;
  do {
    r = await api('/v1/usage');
    if (r.status === 200 && r.body && r.body.computedAt && !r.body.stale) return r;
    await wait(250);
  } while (Date.now() < end);
  return r;
}

/** /v1/usage once it equals what a sweep in this process makes of the transcripts as they are now. */
async function usageAsFiles(ms = 180_000) {
  const end = Date.now() + ms;
  let r;
  do {
    const ledger = ledgerLib.emptyLedger();
    await ledgerLib.sweep(ledger, [path.join(run.claude, 'projects')], { backfillMs: 7 * 86_400_000 });
    const want = JSON.parse(JSON.stringify(ledgerLib.summarize(ledger)));
    r = await api('/v1/usage');
    if (r.status === 200 && r.body && util.isDeepStrictEqual(r.body.data, want)) return { ...r, same: true };
    await wait(250);
  } while (Date.now() < end);
  return { ...r, same: false };
}

test('FINDING 1 (subagent reads): the usage sweep a request starts reads no subagent transcript on the main thread', async (t) => {
  // Not vacuous when the daemon answered its first ping after its 20 s startup
  // sweep had read every transcript: a record is added to a subagent transcript
  // with the gate OPEN, and the test waits until the daemon has counted it, so
  // a sweep read that file while the gate was open.
  const { out, lines } = await slowDuring(async () => {
    fs.appendFileSync(run.agentOne, asst(Date.now() - 60_000, 'a1z', [{ type: 'text', text: 'One more line, written while the disk is slow.' }], usage(5, 1)));
    return usageAsFiles();
  });
  t.diagnostic(`usage ${out.status}, computedAt ${out.body && out.body.computedAt}; logged:\n${lines.join('\n')}`);
  assert.equal(out.same, true, 'the daemon never counted the record written while the gate was open');
  assert.deepEqual(agentReads(lines), [], 'subagent transcripts read on the main thread');
});

test('GUARD 2 (the polls): /graph, /overview and /agents?all=1 of a session with agents read no subagent transcript on the main thread', async (t) => {
  const { out, lines } = await slowDuring(async () => [
    await api(`/v1/sessions/${SESS}/graph`), await api(`/v1/sessions/${SESS}/overview`), await api(`/v1/sessions/${SESS}/agents?all=1`),
  ]);
  t.diagnostic(`statuses ${out.map((r) => r.status).join(' ')}; logged:\n${lines.join('\n')}`);
  assert.deepEqual(out.map((r) => r.status), [200, 200, 200]);
  assert.deepEqual(agentReads(lines), [], 'subagent transcripts read on the main thread');
});

test('FINDING 3 (registry): the session list reads Claude Code\'s session registry off the main thread', async (t) => {
  // The REQUEST must be the one that reads: a tick that refreshed the memo just
  // before it leaves nothing to see. Tried until the log shows a registry read
  // made under handleRequest (on either thread).
  let seen = null;
  for (let i = 0; i < 8 && !seen; i++) {
    await wait(2200);   // the registry memo (2 s) is stale
    const got = await slowDuring(async () => { const r = await api('/v1/sessions'); await wait(300); return r; });
    assert.equal(got.out.status, 200);
    if (got.lines.some((l) => / sessions :: .*handleRequest/.test(l))) seen = got;
  }
  assert.ok(seen, 'no try saw the request itself read the registry');
  t.diagnostic(`/v1/sessions ${seen.out.status} in ${seen.out.ms} ms; logged:\n${seen.lines.join('\n')}`);
  assert.deepEqual(registryReads(seen.lines), [], 'the registry read on the main thread');
});

test('FINDING 4 (per-row check): the session list checks each row\'s transcript off the main thread', async (t) => {
  const { out, lines } = await slowDuring(() => api('/v1/sessions'));
  t.diagnostic(`/v1/sessions ${out.status} in ${out.ms} ms; logged:\n${lines.join('\n')}`);
  assert.equal(out.status, 200);
  assert.deepEqual(transcriptChecks(lines), [], 'a transcript checked on the main thread');
});

test('FINDING 5 (per-request check): /transcript and /transcript/index check the transcript off the main thread', async (t) => {
  const { out, lines } = await slowDuring(async () => [await api(`/v1/sessions/${SESS}/transcript`), await api(`/v1/sessions/${SESS}/transcript/index`)]);
  t.diagnostic(`statuses ${out.map((r) => r.status).join(' ')}; logged:\n${lines.join('\n')}`);
  assert.deepEqual(out.map((r) => r.status), [200, 200]);
  assert.deepEqual(transcriptChecks(lines), [], 'a transcript checked on the main thread');
});

test('GUARD 6 (rows): the session list says which session has its transcript, and Claude Code\'s own name from the registry', async () => {
  await wait(2200);
  const r = await api('/v1/sessions');
  assert.equal(r.status, 200);
  const rows = Array.isArray(r.body) ? r.body : (r.body.sessions || r.body.items || []);
  const pick = (n) => { const x = rows.find((s) => s.name === n); return x ? { hasTranscript: x.hasTranscript, peerName: x.peerName, claudeSessionId: x.claudeSessionId } : null; };
  assert.deepEqual({ live: pick(SESS), gone: pick(SESS_GONE) }, {
    live: { hasTranscript: true, peerName: PEER, claudeSessionId: CLAUDE_ID },
    gone: { hasTranscript: false, peerName: null, claudeSessionId: GONE_ID },
  });
});

test('GUARD 7 (graph, overview): the agents of a session with subagents are the synchronous walk\'s: task, description, meta, counts', async () => {
  const g = await api(`/v1/sessions/${SESS}/graph`);
  const o = await api(`/v1/sessions/${SESS}/overview`);
  assert.deepEqual([g.status, o.status], [200, 200]);
  const fields = (a) => ({ id: a.id, agentType: a.agentType, description: a.description, depth: a.depth, toolCalls: a.toolCalls, tokens: a.tokens });
  const want = sg.sessionGraph(run.parent, CLAUDE_ID);
  const got = (g.body.graph || g.body).agents.map(fields).sort((a, b) => a.id.localeCompare(b.id));
  assert.deepEqual(got, want.agents.map(fields).sort((a, b) => a.id.localeCompare(b.id)));
  assert.deepEqual(got.map((a) => [a.id, a.agentType, a.description, a.depth, a.toolCalls]), [
    ['aj4one', 'Explore', 'First look', 1, 1],
    ['aj4two', 'general-purpose', 'Check the second thing carefully.', 2, 0],
  ]);
  // The counts sit at the top of the answer or one level down (the header's totals).
  const counted = (x) => [x, ...Object.values(x || {})].find((v) => v && typeof v === 'object' && 'agentCount' in v) || {};
  const head = counted(sg.sessionOverview(run.parent, CLAUDE_ID));
  const ov = counted(o.body);
  assert.deepEqual({ agentCount: ov.agentCount, agentTokens: ov.agentTokens }, { agentCount: head.agentCount, agentTokens: head.agentTokens });
  assert.equal(ov.agentCount, 2);
});

test('GUARD 8 (usage): the ledger the daemon swept is the one the same sweep gives in process', async () => {
  const r = await sweptUsage();
  assert.equal(r.status, 200);
  const ledger = ledgerLib.emptyLedger();
  await ledgerLib.sweep(ledger, [path.join(run.claude, 'projects')], { backfillMs: 7 * 86_400_000 });
  const want = ledgerLib.summarize(ledger);
  assert.deepEqual(r.body.data, JSON.parse(JSON.stringify(want)));
  assert.ok(JSON.stringify(want).includes('"input"') || JSON.stringify(want).length > 40, 'the fixture was counted');
});

test('FINDING 9 (sweep bound): a read the disk never answers gives that file up for the pass, and the ledger after the next sweep is one clean sweep\'s, even when that read answers late', { timeout: 60_000 }, async () => {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'offloop-j4-sweep-'));
  const realOpen = fs.promises.open;
  try {
    const proj = path.join(root, '-tmp-j4-sweep');
    fs.mkdirSync(proj, { recursive: true });
    const old = Date.now() - 2 * 86_400_000;   // the big file's records, on a day of their own
    const big = path.join(proj, 'big.jsonl');
    let text = '';
    for (let i = 0; text.length < 300 * 1024; i++) text += asst(old + i * 100, `big${i}`, [{ type: 'text', text: 'x'.repeat(700) }], usage(10 + i, 1));
    fs.writeFileSync(big, text);   // more than one read's worth (256 KB)
    fs.writeFileSync(path.join(proj, 'small.jsonl'), asst(Date.now() - 3_600_000, 'small1', [{ type: 'text', text: 'Small.' }], usage(7, 2)));
    const opts = { backfillMs: 7 * 86_400_000 };
    const clean = ledgerLib.emptyLedger();
    await ledgerLib.sweep(clean, [root], opts);
    // The big file's SECOND read (after a first one was counted) is held until let go.
    let letGo = null;
    fs.promises.open = async function open(p, ...a) {
      const fh = await realOpen.call(this, p, ...a);
      if (p !== big) return fh;
      let reads = 0;
      return new Proxy(fh, {
        get(target, k) {
          if (k === 'read') {
            return (buf, off, len, pos) => {
              if (++reads !== 2) return target.read(buf, off, len, pos);
              const fd = fs.openSync(big, 'r');
              const n = fs.readSync(fd, buf, off, len, pos);
              fs.closeSync(fd);
              return new Promise((ok) => { letGo = () => ok({ bytesRead: n, buffer: buf }); });
            };
          }
          const v = Reflect.get(target, k);
          return typeof v === 'function' ? v.bind(target) : v;
        },
      });
    };
    const held = ledgerLib.emptyLedger();
    const r1 = await ledgerLib.sweep(held, [root], { ...opts, readMs: 1000 });
    fs.promises.open = realOpen;
    assert.equal(r1.stuck, big, 'the sweep gave up at the read that did not answer, and ended');
    assert.equal(held.files[big], undefined, 'its offset and seen ring are as they were');
    assert.equal(held.days[ledgerLib.localDay(new Date(old))], undefined, 'nothing read before the stuck read is counted');
    assert.equal(ledgerLib.stuckReads(), 1, 'the read given up is still out');
    // The next sweep, while that read is still out, passes the file by: no new read on a disk that did not answer.
    const r2 = await ledgerLib.sweep(held, [root], { ...opts, readMs: 1000 });
    assert.equal(r2.stuck, undefined);
    assert.deepEqual(r2.skipped, [big], 'passed by while the read given up is out');
    assert.equal(held.files[big], undefined, 'and kept as it was');
    letGo();   // the stuck read answers, late
    await ticks();
    assert.equal(ledgerLib.stuckReads(), 0);
    const r3 = await ledgerLib.sweep(held, [root], { ...opts, readMs: 1000 });   // the read answered: this pass reads the file
    assert.deepEqual([r3.stuck, r3.skipped], [undefined, undefined]);
    assert.deepEqual(ledgerLib.summarize(held), ledgerLib.summarize(clean));
    assert.deepEqual({ offset: held.files[big].offset, seen: held.files[big].seen }, { offset: clean.files[big].offset, seen: clean.files[big].seen });
  } finally {
    fs.promises.open = realOpen;
    fs.rmSync(root, { recursive: true, force: true });
  }
});

// noteStall as the daemon has it, run on its own with the calls it makes stubbed.
const FOUND = { at: 1_000, window: 'session', resetsAt: 9_000, resetsAtSource: 'text' };
const UNREAD = Symbol('unread');
const UNDECIDED = new WeakSet();
function noteStallWith(stubs) {
  const src = fs.readFileSync(APPD, 'utf8');
  const a = src.indexOf('async function noteStall(');
  const b = src.indexOf('\n}\n', a) + 3;
  const seen = { pushes: 0, logs: [] };
  const ctx = vm.createContext({
    transcriptPath: (n) => `/nowhere/${n}.jsonl`,
    tailRecords: () => [{ type: 'assistant' }],
    resumeLib: { stallOf: () => ({ ...FOUND }), recordsAfterStall: () => [], nativeArmed: ({ registryEntry }) => !!registryEntry },
    blankStall: () => ({ at: null }),
    loadRegistry: () => ({}),
    log: (m) => seen.logs.push(String(m)),
    windowWords: () => '5-hour',
    clockOf: () => 'soon',
    deliverPush: async () => { seen.pushes += 1; return { sent: true }; },
    deliverTelegram: async () => { seen.pushes += 1; },
    GLYPH: { error: '!' },
    REGISTRY_UNREAD: UNREAD,
    stallUndecided: UNDECIDED,
    ...stubs,
  });
  vm.runInContext(`${src.slice(a, b)}\nthis.noteStall = noteStall;`, ctx);
  return { noteStall: ctx.noteStall, seen };
}

test('FINDING 10 (one push per stall): the minute tick and the ten-second poll noting one stall while a registry read is out note it once', async () => {
  let letGo;
  const slow = new Promise((ok) => { letGo = ok; });
  const { noteStall, seen } = noteStallWith({ nativeRegistryEntry: async () => { await slow; return { sessionId: 'S', entrypoint: 'cli' }; } });
  const rec = {};
  const s = { name: 'j4stall', claudeSessionId: 'S' };
  const poll = noteStall(rec, s, {}, {}, 5_000);   // waits on the registry
  const tick = noteStall(rec, s, {}, {}, 5_000);   // the same session, the same stall, meanwhile
  letGo();
  await Promise.all([poll, tick]);
  assert.deepEqual({ noted: seen.logs.filter((l) => l.includes('stalled on the')).length, pushes: seen.pushes, at: rec.stall && rec.stall.at },
    { noted: 1, pushes: 1, at: FOUND.at });
});

test('FINDING 11 (no fresh registry read): the resume decision notes nothing, pushes nothing and is passed by until a read comes back', async () => {
  let fresh = false;
  const { noteStall, seen } = noteStallWith({
    nativeRegistryEntry: async (id, o) => (fresh ? { sessionId: 'S', entrypoint: 'cli' } : (o && o.unread !== undefined ? o.unread : null)),
  });
  const rec = {};
  const s = { name: 'j4stall', claudeSessionId: 'S' };
  await noteStall(rec, s, {}, {}, 5_000);
  assert.deepEqual({ stall: rec.stall, pushes: seen.pushes, passedBy: UNDECIDED.has(rec) }, { stall: undefined, pushes: 0, passedBy: true });
  fresh = true;
  await noteStall(rec, s, {}, {}, 6_000);
  assert.deepEqual({ at: rec.stall.at, armed: rec.stall.nativeArmed, pushes: seen.pushes, passedBy: UNDECIDED.has(rec) },
    { at: FOUND.at, armed: true, pushes: 1, passedBy: false });
  const src = fs.readFileSync(APPD, 'utf8');
  const at = src.indexOf('async function applyResumes(');
  assert.match(src.slice(at, src.indexOf('\n}\n', at)), /stallUndecided\.has\(rec\)\) continue;/, 'applyResumes passes an undecided session by');
});

test('FINDING 12 (registry bound): a registry read that never settles holds nobody past the bound; one fresh read beside it, never a third, said once each', { timeout: 30_000 }, async () => {
  const src = fs.readFileSync(APPD, 'utf8');
  const a = src.indexOf('const NATIVE_REGISTRY_MEMO_MS');
  const b = src.indexOf('\n}\n', src.indexOf('async function readNativeRegistryAsync(')) + 3;
  const logs = [];
  const held = [];
  let hold = true;
  const row = { pid: 1, sessionId: 'S1', name: 'one', entrypoint: 'cli' };
  const fsx = {
    readdirSync: () => ['1.json'],
    readFileSync: () => JSON.stringify(row),
    promises: {
      readdir: () => (hold ? new Promise((ok) => held.push(ok)) : Promise.resolve(['1.json'])),
      readFile: async () => JSON.stringify(row),
    },
  };
  const ctx = vm.createContext({
    fs: fsx, path, CLAUDE_DIR: '/nowhere', pidLive: () => true, log: (m) => logs.push(String(m)),
    stateFileLib: { RETRY_AFTER_MS: 1000 }, setTimeout, clearTimeout,
  });
  vm.runInContext(`${src.slice(a, b)}\nthis.reg = { readNativeRegistry, readNativeRegistryAsync, out: () => nativeRegistryReads.length };`, ctx);
  const { reg } = ctx;
  const json = (x) => JSON.parse(JSON.stringify(x));
  const listing = reg.readNativeRegistryAsync();                            // the memo is stale: it starts a read
  const decision = reg.readNativeRegistryAsync(Date.now(), { force: true });  // the resume decision, waiting on it
  assert.deepEqual(json(await listing), [], 'past the bound a listing answers the memo\'s rows (none yet)');
  assert.equal(await decision, null, 'past the bound a forced read has no fresh rows to decide on');
  assert.equal(held.length, 2, 'one fresh read started beside the stuck one');
  await wait(1500);   // the fresh read is stuck too
  assert.equal(reg.out(), 2);
  assert.deepEqual(json(await reg.readNativeRegistryAsync()), [], 'both stuck: answered at once');
  assert.equal(await reg.readNativeRegistryAsync(Date.now(), { force: true }), null);
  assert.equal(held.length, 2, 'never a third read');
  assert.equal(logs.filter((l) => l.includes('has not returned')).length, 2, 'said once per stuck read');
  hold = false;
  for (const ok of held) ok(['1.json']);
  await ticks();
  const back = await reg.readNativeRegistryAsync(Date.now(), { force: true });
  assert.deepEqual(json(back), json(reg.readNativeRegistry(Date.now(), { force: true })), 'the synchronous read\'s rows');
  assert.equal(back.length, 1);
});
