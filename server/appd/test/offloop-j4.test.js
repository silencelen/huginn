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
// is empty for its paths: nothing is timed, so a loaded box can neither pass nor
// fail it. A GUARD asserts an answer is the one the synchronous code gives.
// Scratch folders only; the daemon gets a scratch claude dir, data and state
// dirs and a private tmux socket.

const { test, before, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');
const { spawn, execFileSync } = require('node:child_process');
require('./no-owner-contact');
require('./tmux-cleanup');
const { stopDaemon } = require('./stop-daemon');
const sg = require('../lib/sessiongraph');
const ledgerLib = require('../lib/usageledger');

const PORT = 18360 + (process.pid % 20);
const BASE = `http://127.0.0.1:${PORT}`;
const SESS = `jfour_${process.pid}`;
const SESS_GONE = `jfourgone_${process.pid}`;
const HEX = String(process.pid).padStart(12, '0');
const CLAUDE_ID = `0f4e0000-0000-4000-8000-${HEX}`;
const GONE_ID = `0f4e0000-0000-4000-8001-${HEX}`;
const TMUX_SOCK = `huginn-test-j4-${process.pid}`;
const SLOW_MS = 2000;
const PEER = 'j4-peer-name';

const run = { child: null, tmp: null, token: '', out: '', log: '', gate: '', claude: '', parent: '' };
const wait = (ms) => new Promise((ok) => setTimeout(ok, ms));
const iso = (ms) => new Date(ms).toISOString();
const L = (o) => `${JSON.stringify(o)}\n`;
const usage = (i, o) => ({ input_tokens: i, output_tokens: o, cache_creation_input_tokens: 0, cache_read_input_tokens: 0 });
const user = (ms, content) => L({ type: 'user', timestamp: iso(ms), message: { role: 'user', content } });
const asst = (ms, id, content, u) => L({
  type: 'assistant', timestamp: iso(ms), requestId: `req_j4_${id}`,
  message: { id: `msg_j4_${id}`, role: 'assistant', model: 'claude-opus-4-1', content, usage: u },
});

async function api(p) {
  const t0 = Date.now();
  // One more try on a connection the daemon closed while it was held (a kept-alive socket it timed out).
  const ask = () => fetch(BASE + p, { headers: { Authorization: `Bearer ${run.token}` } });
  const r = await ask().catch(() => ask());
  const text = await r.text();
  let body = text;
  try { body = JSON.parse(text); } catch { /* not JSON */ }
  return { status: r.status, body, ms: Date.now() - t0 };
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
      HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
      NODE_OPTIONS: `--require ${path.join(__dirname, 'offloop-j4-slowfs.js')}`,
      J4_SLOW_ROOT: run.claude,
      J4_SLOW_MS: String(SLOW_MS),
      J4_SLOW_LOG: run.log,
      J4_SLOW_GATE: run.gate,
    },
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  run.child = child;
  child.stdout.on('data', (b) => { run.out += b; });
  child.stderr.on('data', (b) => { run.out += b; });
  for (let i = 0; i < 300; i++) {
    try { if ((await api('/v1/ping')).status === 200) break; } catch { /* not up */ }
    await wait(100);
  }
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

test('FINDING 1 (subagent reads): the usage sweep a request starts reads no subagent transcript on the main thread', async (t) => {
  const { out, lines } = await slowDuring(() => sweptUsage());
  t.diagnostic(`usage ${out.status}, computedAt ${out.body && out.body.computedAt}; logged:\n${lines.join('\n')}`);
  assert.equal(out.status, 200);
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
  await wait(2200);   // the registry memo (2 s) is stale
  const { out, lines } = await slowDuring(async () => { const r = await api('/v1/sessions'); await wait(300); return r; });
  t.diagnostic(`/v1/sessions ${out.status} in ${out.ms} ms; logged:\n${lines.join('\n')}`);
  assert.equal(out.status, 200);
  assert.deepEqual(registryReads(lines), [], 'the registry read on the main thread');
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
