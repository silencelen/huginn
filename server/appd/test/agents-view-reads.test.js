'use strict';

// Viewing ONE session whose agents folder is big must not re-read that folder.
//
// Measured on a live daemon: a session with 323 finished agent transcripts
// (508 MB) open in the app, and the daemon read about 2 GB a minute, every
// sampled read one of those agent files, while the files had not changed for
// hours. Each agent file's facts are remembered per version, so an unchanged
// file must cost a stat at most, and a grown one only its new bytes.
//
// The bytes are the DAEMON'S OWN: `rchar` in /proc/<pid>/io, every byte its
// threads read (the loop's and libuv's pool's), around one request at a time.
// The budgets are a small part of one agents folder, so a call that walks the
// folder again is over them by far and a call that reads a page of the parent,
// a pane, or a state file is well under.
//
// GUARDS: a finished agent's description, status and numbers are the same on
// every call; a growing agent is seen growing, for its new bytes only; a new
// agent appears; a removed one leaves.

require('./no-owner-contact'); // before any daemon is spawned
require('./tmux-cleanup');

const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');

let PORT = 18240 + (process.pid % 20);
let BASE = `http://127.0.0.1:${PORT}`;
const { freePortInBlock, ownDaemon } = require('./daemon-port');   // the start moves PORT to a free port of its block
require('./retry-fetch');
const { stopDaemon } = require('./stop-daemon');

const SESS = `agvr_${process.pid}`;
const PROJECT = crypto.randomUUID();
const CLAUDE_ID = `agvr-${process.pid}-0000`;
const TMUX_SOCK = `huginn-test-${process.pid}`;

/** Agents in the folder, each about ROUNDS x PAD bytes: ~30 MB in all. */
const N = 300;
const ROUNDS = 10;
const PAD = 'p'.repeat(10 * 1024);
/** What one repeated call may read, all files together. */
const BUDGET = 1024 * 1024;

let tmp, token, daemon, agentsDir, parent, folderBytes = 0;
const ids = [];

async function api(pathname) {
  const res = await fetch(BASE + pathname, { headers: { authorization: `Bearer ${token}` } });
  let body = null;
  try { body = await res.json(); } catch { /* no body */ }
  return { status: res.status, body };
}
const wait = (ms) => new Promise((r) => setTimeout(r, ms));

function sh(cmd, args) {
  if (cmd === 'tmux') args = ['-L', TMUX_SOCK, ...args];
  return execFileSync(cmd, args, { encoding: 'utf8' }).trim();
}

/** Every byte the daemon's threads have read so far. */
function rchar() {
  const m = /^rchar:\s*(\d+)/m.exec(fs.readFileSync(`/proc/${daemon.pid}/io`, 'utf8'));
  return Number(m[1]);
}

/** One request, and the bytes the daemon read while it was answered. */
async function measured(pathname) {
  const from = rchar();
  const r = await api(pathname);
  return { ...r, bytes: rchar() - from };
}

const ts = (base, s) => new Date(base + s * 1000).toISOString();
const line = (o) => `${JSON.stringify(o)}\n`;

function assistantLine(id, k, at) {
  return line({
    type: 'assistant', isSidechain: true, agentId: id, timestamp: at,
    message: {
      id: `msg_${id}_${k}`, model: 'claude-haiku-4-5', role: 'assistant',
      content: [{ type: 'tool_use', id: `toolu_${id}_${k}`, name: 'Bash', input: { command: `echo ${k}` } }],
      usage: { input_tokens: 10, output_tokens: 5, cache_creation_input_tokens: 0, cache_read_input_tokens: 100 },
    },
  });
}

function resultLine(id, k, at) {
  return line({
    type: 'user', isSidechain: true, agentId: id, timestamp: at,
    message: { role: 'user', content: [{ type: 'tool_result', tool_use_id: `toolu_${id}_${k}`, content: PAD }] },
  });
}

/** One finished agent: its task, ROUNDS tool calls with their results, a closing line. */
function writeAgent(id, i, t0, { mtime = null } = {}) {
  let text = line({
    parentUuid: null, isSidechain: true, agentId: id, type: 'user', timestamp: ts(t0, 0), sessionId: CLAUDE_ID,
    message: { role: 'user', content: `Task number ${i}: look at the thing` },
  });
  for (let k = 0; k < ROUNDS; k++) text += assistantLine(id, k, ts(t0, 2 * k + 1)) + resultLine(id, k, ts(t0, 2 * k + 2));
  text += line({
    type: 'assistant', isSidechain: true, agentId: id, timestamp: ts(t0, 2 * ROUNDS + 1),
    message: {
      id: `msg_${id}_end`, model: 'claude-haiku-4-5', role: 'assistant',
      content: [{ type: 'text', text: `Finished task ${i}.` }],
      usage: { input_tokens: 10, output_tokens: 5, cache_creation_input_tokens: 0, cache_read_input_tokens: 100 },
    },
  });
  const file = path.join(agentsDir, `agent-${id}.jsonl`);
  fs.writeFileSync(file, text);
  fs.writeFileSync(path.join(agentsDir, `agent-${id}.meta.json`), JSON.stringify({
    agentType: 'general-purpose', description: `Agent ${i}`, toolUseId: `toolu_spawn_${i}`, spawnDepth: 1,
  }));
  if (mtime) {
    fs.utimesSync(file, mtime, mtime);
    fs.utimesSync(path.join(agentsDir, `agent-${id}.meta.json`), mtime, mtime);
  }
  return text.length;
}

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-agvr-'));
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  for (const d of ['data', 'state', 'claude']) fs.mkdirSync(path.join(tmp, d));
  const projects = path.join(tmp, 'projects');
  agentsDir = path.join(projects, CLAUDE_ID, 'subagents');
  fs.mkdirSync(agentsDir, { recursive: true });
  parent = path.join(projects, `${CLAUDE_ID}.jsonl`);

  // Three hours ago, and finished: every agent's spawn and its result are in the parent.
  const t0 = Date.now() - 3 * 60 * 60 * 1000;
  const old = new Date(t0 + 60 * 1000);
  let p = line({ type: 'user', timestamp: ts(t0, 0), sessionId: CLAUDE_ID, message: { role: 'user', content: 'Fan out, please.' } });
  for (let i = 0; i < N; i++) {
    const id = `a${crypto.randomBytes(8).toString('hex')}`;
    ids.push(id);
    folderBytes += writeAgent(id, i, t0, { mtime: old });
    p += line({
      type: 'assistant', timestamp: ts(t0, 1), sessionId: CLAUDE_ID,
      message: {
        id: `msg_spawn_${i}`, model: 'claude-opus-4-1', role: 'assistant',
        content: [{ type: 'tool_use', id: `toolu_spawn_${i}`, name: 'Agent', input: { description: `Agent ${i}`, subagent_type: 'general-purpose', prompt: `Task number ${i}` } }],
        usage: { input_tokens: 1, output_tokens: 1, cache_creation_input_tokens: 0, cache_read_input_tokens: 0 },
      },
    });
    p += line({
      type: 'user', timestamp: ts(t0, 50), sessionId: CLAUDE_ID,
      message: { role: 'user', content: [{ type: 'tool_result', tool_use_id: `toolu_spawn_${i}`, content: `done ${i}` }] },
    });
  }
  p += line({
    type: 'assistant', timestamp: ts(t0, 55), sessionId: CLAUDE_ID,
    message: { id: 'msg_last', model: 'claude-opus-4-1', role: 'assistant', content: [{ type: 'text', text: 'All done.' }],
      usage: { input_tokens: 1, output_tokens: 1, cache_creation_input_tokens: 0, cache_read_input_tokens: 0 } },
  });
  fs.writeFileSync(parent, p);
  fs.utimesSync(parent, old, old);
  // Agent 0, the one the guards look at, a second newer than the rest: `/agents?all=1` keeps the newest 200, and with
  // every mtime equal which 200 those were followed readdir's order of random ids (agent 0 missing about one run in 3).
  const newer = new Date(old.getTime() + 1000);
  fs.utimesSync(path.join(agentsDir, `agent-${ids[0]}.jsonl`), newer, newer);
  fs.utimesSync(path.join(agentsDir, `agent-${ids[0]}.meta.json`), newer, newer);

  // A project whose lead is this session: its dashboard rolls the session up.
  fs.mkdirSync(path.join(tmp, 'data', 'projects'), { recursive: true });
  const now = Math.floor(Date.now() / 1000);
  fs.writeFileSync(path.join(tmp, 'data', 'projects', `${PROJECT}.json`), JSON.stringify({
    id: PROJECT, name: 'Fan-out', slug: 'agvrdash', kind: 'software', status: 'active', cwd: tmp,
    lead: { role: 'lead', name: SESS, claudeName: 'agvrdash/lead', sessionId: CLAUDE_ID },
    members: [], manifest: { tag: 'agvrdash', rev: 1, sessions: [] },
    createdAt: now, updatedAt: now, rev: 1,
  }, null, 2));

  sh('tmux', ['new-session', '-d', '-s', SESS, '-c', tmp, '-x', '80', '-y', '24', 'cat >/dev/null']);
  fs.writeFileSync(path.join(tmp, 'state', SESS), JSON.stringify({
    state: 'idle', sessionId: CLAUDE_ID, transcript: parent, cwd: tmp, ts: Math.floor(Date.now() / 1000),
  }));

  PORT = await freePortInBlock(18240, PORT);   // another run of this file may hold the block's pick
  BASE = `http://127.0.0.1:${PORT}`;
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
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  let saidByDaemon = '';   // what this daemon prints, for ownDaemon
  daemon.stdout.on('data', (b) => { saidByDaemon += b; });
  daemon.stderr.on('data', (b) => { saidByDaemon += b; });
  daemon.on('error', (e) => { throw e; });
  for (let i = 0; i < 300; i++) {
    try { if ((await api('/v1/ping')).status === 200) break; } catch { /* not up */ }
    await wait(100);
  }
  await ownDaemon(daemon, () => saidByDaemon, PORT);   // what answered is this daemon, or the error says what it printed
  const own = await api('/v1/scratchpads');
  if (own.status === 401) {
    throw new Error(`port ${PORT} is held by another huginn-appd (an earlier run's?): ss -ltnp | grep ${PORT}`);
  }
});

after(async () => {
  if (daemon) await stopDaemon(daemon);
  try { sh('tmux', ['kill-session', '-t', `=${SESS}`]); } catch { /* gone */ }
  try { sh('tmux', ['kill-server']); } catch { /* no server */ }
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

const S = () => `/v1/sessions/${SESS}`;

/** The routes the app polls while it shows a session, and the walks behind the session's map. */
function routes(cursor) {
  return [
    ['screen', `${S()}/screen`],
    ['transcript', `${S()}/transcript`],
    ['transcript/index', `${S()}/transcript/index`],
    ['agent-requests', `${S()}/agent-requests`],
    ['agents', `${S()}/agents`],
    ['agents?all=1', `${S()}/agents?all=1`],
    ['overview', `${S()}/overview`],
    ['graph', `${S()}/graph`],
    ['graph (cursored)', `${S()}/graph?size=${cursor.size}&agentBytes=${cursor.agentBytes}`],
  ];
}

test('a repeated call with nothing changed reads no agent transcript bytes, on every route', async (t) => {
  const first = await measured(`${S()}/graph`);
  assert.strictEqual(first.status, 200);
  assert.strictEqual(first.body.agents.length, N);
  t.diagnostic(`agents folder ${folderBytes} bytes; the first /graph read ${first.bytes}`);
  const over = [];
  for (const [name, p] of routes(first.body.cursor)) {
    const warm = await measured(p);
    assert.ok(warm.status === 200, `${name}: ${warm.status} ${JSON.stringify(warm.body).slice(0, 200)}`);
    const again = [];
    for (let k = 0; k < 3; k++) again.push((await measured(p)).bytes);
    t.diagnostic(`${name}: first ${warm.bytes}, then ${again.join(', ')} bytes`);
    if (Math.max(...again) > BUDGET) over.push(`${name} read ${again.join('/')} bytes`);
  }
  assert.deepStrictEqual(over, [], `repeated calls over the ${BUDGET}-byte budget (the folder is ${folderBytes})`);
});

test('the project dashboard of an active member reads only what the member wrote', async (t) => {
  // The live case: the lead writes between two polls, so the rollup asks for
  // the member's overview again on every poll.
  const polls = [];
  for (let k = 0; k < 6; k++) {
    const add = line({ type: 'user', timestamp: new Date().toISOString(), sessionId: CLAUDE_ID, message: { role: 'user', content: `poll ${k}` } });
    fs.appendFileSync(parent, add);
    let r = await measured(`/v1/projects/${PROJECT}/dashboard`);
    let bytes = r.bytes;
    assert.strictEqual(r.status, 200, JSON.stringify(r.body).slice(0, 300));
    // A poll that left before its walk finished: the walk goes on behind it.
    for (let w = 0; w < 50 && JSON.stringify(r.body).includes('"pending":true'); w++) {
      await wait(100);
      r = await measured(`/v1/projects/${PROJECT}/dashboard`);
      bytes += r.bytes;
    }
    polls.push(bytes);
  }
  t.diagnostic(`dashboard polls read ${polls.join(', ')} bytes (the folder is ${folderBytes})`);
  assert.ok(Math.max(...polls.slice(1)) <= BUDGET, `a dashboard poll read ${Math.max(...polls.slice(1))} bytes`);
});

/** Agent 0's numbers and words on /graph, and its row on /agents?all=1. */
async function agentZero() {
  const g = (await api(`${S()}/graph`)).body;
  const a = (await api(`${S()}/agents?all=1`)).body;
  return { g: g.agents.find((x) => x.id === ids[0]), a: a.agents.find((x) => x.id === ids[0]), graph: g, list: a };
}

test('GUARD: a finished agent says the same thing on every call', async () => {
  const one = await agentZero();
  assert.strictEqual(one.g.description, 'Agent 0');
  assert.strictEqual(one.g.status, 'done');
  assert.strictEqual(one.g.toolCalls, ROUNDS);
  assert.strictEqual(one.g.tokens.output, 5 * (ROUNDS + 1));
  assert.strictEqual(one.a.description, 'Agent 0');
  assert.strictEqual(one.a.task, 'Task number 0: look at the thing');
  assert.strictEqual(one.a.lastLine, 'Finished task 0.');
  const two = await agentZero();
  assert.deepStrictEqual(two.g, one.g);
  assert.deepStrictEqual(two.a, one.a);
  assert.deepStrictEqual(two.graph.agents, one.graph.agents);
});

test('a growing agent is seen growing, and overlapping walks read only its new bytes', async (t) => {
  // A running agent beside the finished ones, written to while the session is
  // watched: the walks of /graph and /overview overlap, each with the agents'
  // listing it took when it began.
  const id = ids[1];
  const file = path.join(agentsDir, `agent-${id}.jsonl`);
  const big = `${'q'.repeat(512 * 1024)}`;
  let grown = '';
  for (let k = 0; k < 16; k++) grown += resultLine(id, 100 + k, new Date().toISOString()).replace(PAD, big);
  fs.appendFileSync(file, grown);
  const before = (await agentZero()).graph.agents.find((x) => x.id === id);
  const size0 = fs.statSync(file).size;
  t.diagnostic(`the growing agent holds ${size0} bytes`);
  let calls = 0;
  let worst = 0;
  for (let round = 0; round < 6; round++) {
    const add = assistantLine(id, 200 + round, new Date().toISOString()) + resultLine(id, 200 + round, new Date().toISOString());
    const from = rchar();
    const batch = [];
    for (let k = 0; k < 3; k++) {
      batch.push(api(`${S()}/graph`), api(`${S()}/overview`));
      fs.appendFileSync(file, add);
      calls += 2;
    }
    const answers = await Promise.all(batch);
    for (const r of answers) assert.strictEqual(r.status, 200);
    const read = rchar() - from;
    worst = Math.max(worst, read);
    t.diagnostic(`round ${round}: ${read} bytes for 6 overlapping walks (${3 * add.length} bytes appended)`);
  }
  const after = (await api(`${S()}/graph`)).body.agents.find((x) => x.id === id);
  assert.strictEqual(after.toolCalls, before.toolCalls + 6 * 3, 'every appended call counted once');
  assert.strictEqual(after.tokens.output, before.tokens.output + 6 * 3 * 5);
  assert.ok(worst < size0 / 2, `a round of overlapping walks read ${worst} bytes: the growing agent (${size0}) was walked again from its start`);
});

test('overlapping walks of a cold session read its bytes once', async (t) => {
  // The live storm: a session nobody had walked since the daemon came up was
  // opened in the app, and the map's polls kept coming while its cold walk ran.
  // Every poll began a walk of the same cache entry, and every walk read each
  // step before it found the cursor moved, so N overlapping walks read the
  // whole session N times over (2 GB in 14 s for one 0.69 GB session, four
  // requests, on a copy of the live one), each walk N times slower for it.
  const sess = `agvr2_${process.pid}`;
  const claudeId = `agvr2-${process.pid}-0001`;
  const projects = path.join(tmp, 'projects');
  const dir = path.join(projects, claudeId, 'subagents');
  fs.mkdirSync(dir, { recursive: true });
  const file = path.join(projects, `${claudeId}.jsonl`);
  const t0 = Date.now() - 2 * 60 * 60 * 1000;
  const old = new Date(t0 + 60 * 1000);
  const big = 'b'.repeat(64 * 1024);
  const usage = { input_tokens: 1, output_tokens: 1, cache_creation_input_tokens: 0, cache_read_input_tokens: 0 };
  let bytes = 0;
  let p = line({ type: 'user', timestamp: ts(t0, 0), sessionId: claudeId, message: { role: 'user', content: 'Fan out again.' } });
  for (let i = 0; i < 24; i++) {
    // About 1 MB each: one step of a walk, and its head a small part of it.
    const id = `a${crypto.randomBytes(8).toString('hex')}`;
    let text = line({
      parentUuid: null, isSidechain: true, agentId: id, type: 'user', timestamp: ts(t0, 0), sessionId: claudeId,
      message: { role: 'user', content: `Cold task ${i}` },
    });
    for (let k = 0; k < 16; k++) {
      text += assistantLine(id, k, ts(t0, 2 * k + 1));
      text += line({
        type: 'user', isSidechain: true, agentId: id, timestamp: ts(t0, 2 * k + 2),
        message: { role: 'user', content: [{ type: 'tool_result', tool_use_id: `toolu_${id}_${k}`, content: big }] },
      });
    }
    const f = path.join(dir, `agent-${id}.jsonl`);
    fs.writeFileSync(f, text);
    fs.writeFileSync(path.join(dir, `agent-${id}.meta.json`), JSON.stringify({
      agentType: 'general-purpose', description: `Cold ${i}`, toolUseId: `toolu_cold_${i}`, spawnDepth: 1,
    }));
    fs.utimesSync(f, old, old);
    bytes += text.length;
    p += line({
      type: 'assistant', timestamp: ts(t0, 1), sessionId: claudeId,
      message: { id: `msg_cold_${i}`, model: 'claude-opus-4-1', role: 'assistant', usage,
        content: [{ type: 'tool_use', id: `toolu_cold_${i}`, name: 'Agent', input: { description: `Cold ${i}`, subagent_type: 'general-purpose', prompt: `Cold task ${i}` } }] },
    });
    p += line({
      type: 'user', timestamp: ts(t0, 50), sessionId: claudeId,
      message: { role: 'user', content: [{ type: 'tool_result', tool_use_id: `toolu_cold_${i}`, content: `done ${i} ${big}` }] },
    });
  }
  fs.writeFileSync(file, p);
  fs.utimesSync(file, old, old);
  bytes += p.length;
  sh('tmux', ['new-session', '-d', '-s', sess, '-c', tmp, '-x', '80', '-y', '24', 'cat >/dev/null']);
  fs.writeFileSync(path.join(tmp, 'state', sess), JSON.stringify({
    state: 'idle', sessionId: claudeId, transcript: file, cwd: tmp, ts: Math.floor(Date.now() / 1000),
  }));
  const s2 = `/v1/sessions/${sess}`;
  try {
    const from = rchar();
    const answers = await Promise.all([api(`${s2}/graph`), api(`${s2}/graph`), api(`${s2}/overview`), api(`${s2}/graph`)]);
    const read = rchar() - from;
    t.diagnostic(`four overlapping walks of a cold session of ${bytes} bytes read ${read}`);
    for (const r of answers) assert.strictEqual(r.status, 200, JSON.stringify(r.body).slice(0, 200));
    // GUARD: the same answer from every walk, and from a warm one after.
    const graphs = [answers[0], answers[1], answers[3]].map((r) => r.body.agents);
    assert.strictEqual(graphs[0].length, 24);
    assert.deepStrictEqual(graphs[1], graphs[0]);
    assert.deepStrictEqual(graphs[2], graphs[0]);
    const warm = await measured(`${s2}/graph`);
    assert.deepStrictEqual(warm.body.agents, graphs[0], 'the warm answer is the cold one');
    assert.ok(warm.bytes <= BUDGET, `a warm /graph read ${warm.bytes} bytes`);
    const zero = graphs[0].find((a) => a.description === 'Cold 0');
    assert.strictEqual(zero.toolCalls, 16);
    assert.strictEqual(zero.tokens.output, 5 * 16);
    assert.ok(read < 2 * bytes, `four overlapping walks read ${read} bytes for a session of ${bytes}: each walk read it again`);
  } finally {
    try { sh('tmux', ['kill-session', '-t', `=${sess}`]); } catch { /* gone */ }
  }
});
