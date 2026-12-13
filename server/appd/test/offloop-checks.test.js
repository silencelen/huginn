'use strict';
// Hostile checks of "project reports, agent lists and the graph catch-up read
// transcripts off the event loop":
//   1. the readers written once as generators (driveSync / driveAsync) answer
//      what the sync readers answer, on awkward files and while a file is
//      appended or replaced between their reads; 200-agent listings equal;
//   2. journalIndexForAsync's retry: bounded under constant appends, and an
//      older version is never stored over a newer one another call stored;
//   3. the project watch's dry run of watchStep changes nothing it is given and
//      asks exactly what the real step asks;
//   4. a real daemon whose sync reads of agent files are slowed (a preload,
//      offloop-checks-slowfs.js) answers a cheap route within 100 ms during
//      /agents?all=1 and the graph over 200 agents, and exits cleanly on
//      SIGTERM with async reads still out.
// Scratch folders only; the daemon gets a scratch claude dir, state dir and a
// private tmux socket. OFFLOOP_OLD_LIB (a lib/ folder of an earlier commit)
// adds a comparison with that commit's readers; without it that test skips.
const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');
const { spawn, execFileSync } = require('node:child_process');
require('./no-owner-contact');
require('./tmux-cleanup'); // its scratch tmux server and socket go with the process
require('./retry-fetch');
const { stopDaemon } = require('./stop-daemon');
const agents = require('../lib/agents');
const reportsLib = require('../lib/projectreports');

const scratchDirs = [];
const scratch = (prefix) => { const d = fs.mkdtempSync(path.join(os.tmpdir(), prefix)); scratchDirs.push(d); return d; };

const NOW = Math.floor(Date.now() / 1000);
const iso = (s) => new Date(s * 1000).toISOString();
const L = (o) => `${JSON.stringify(o)}\n`;
const ask = (t, text) => L({ type: 'user', timestamp: iso(t), message: { role: 'user', content: text } });
const say = (t, text) => L({ type: 'assistant', timestamp: iso(t), message: { role: 'assistant', model: 'm', content: [{ type: 'text', text }] } });
const call = (t, name, input) => L({ type: 'assistant', timestamp: iso(t), message: { role: 'assistant', model: 'm', content: [{ type: 'tool_use', id: `toolu_${t}`, name, input }] } });
const result = (t, text) => L({ type: 'user', timestamp: iso(t), message: { role: 'user', content: [{ type: 'tool_result', tool_use_id: `toolu_${t}`, content: text }] } });
const request = (t, pad = 0) => L({ type: 'api-request', timestamp: iso(t), requestId: `req_${t}`, pad: 'r'.repeat(pad) });

/** One agent transcript of kind 0-7: plain, a 100 KB head, a cut last line, empty, a bad head, request lines, a cold tail, one huge line. */
function agentBody(i, kind) {
  const t = NOW - 600 + i;
  switch (kind) {
    case 0: return ask(t, `Task ${i}: look at the thing`) + say(t + 1, `Working on ${i}.`)
      + call(t + 2, 'Bash', { command: `echo ${i}` }) + result(t + 2, 'ok') + say(t + 4, `Done ${i}.`);
    case 1: return ask(t, `Long task ${i} ${'w'.repeat(100_000)}`) + say(t + 1, `Read ${i}.`);
    case 2: return ask(t, `Task ${i}`) + say(t + 1, `First ${i}.`) + say(t + 2, `half of ${i} still being written`).slice(0, -12);
    case 3: return '';
    case 4: return `not json ${i}\n${say(t + 1, `After a bad head ${i}.`)}`;
    case 5: {
      let s = ask(t, `Task ${i}`) + call(t + 1, 'Read', { file_path: `/srv/f${i}` });
      for (let k = 0; k < 20; k++) s += request(t + 2 + k);
      return s;
    }
    case 6: {
      let s = ask(t, `Task ${i}`) + say(t + 1, `Prose ${i} ${'p'.repeat(50_000)}`);
      for (let k = 0; k < 30; k++) s += request(t + 2 + k, 10_000);
      return s;
    }
    default: return ask(t, `Task ${i}`) + say(t + 1, `Huge ${i} ${'h'.repeat(300_000)}`);
  }
}

/** n agents under <root>/subagents: a third direct, the rest in four workflow runs with journals; metas of five kinds. */
function agentStore(n, { kinds = 8, root = scratch('offloop-chk-') } = {}) {
  const dir = path.join(root, 'subagents');
  fs.mkdirSync(dir, { recursive: true });
  const runs = new Map();
  const files = [];
  for (let i = 0; i < n; i++) {
    const id = `a${String(i).padStart(6, '0')}`;
    const run = i % 3 === 0 ? null : `wf_${i % 4}`;
    const where = run ? path.join(dir, 'workflows', run) : dir;
    fs.mkdirSync(where, { recursive: true });
    const file = path.join(where, `agent-${id}.jsonl`);
    fs.writeFileSync(file, agentBody(i, i % kinds));
    const metaFile = file.replace(/\.jsonl$/, '.meta.json');
    if (i % 5 === 0) fs.writeFileSync(metaFile, JSON.stringify({ agentType: 'general-purpose', description: `Agent ${i}`, toolUseId: `toolu_m${i}` }));
    if (i % 5 === 2) fs.writeFileSync(metaFile, '{"agentType":');
    if (i % 5 === 3) fs.writeFileSync(metaFile, JSON.stringify({ agentType: 'Explore', description: `Long ${i} ${'d'.repeat(300)}` }));
    if (i % 5 === 4) fs.mkdirSync(metaFile);
    if (run) { if (!runs.has(run)) runs.set(run, []); runs.get(run).push({ i, id }); }
    const age = i % 6 === 0 ? 3 * 3600 : i % 60;
    fs.utimesSync(file, NOW - age, NOW - age);
    files.push(file);
  }
  const journals = [];
  for (const [run, list] of runs) {
    let j = '';
    for (const { i, id } of list) {
      j += L({ type: 'started', key: `v2:${id}`, agentId: id });
      if (i % 4 === 1) j += L({ type: 'result', key: `v2:${id}`, agentId: id, result: { summary: `Summary of ${i}.` } });
      if (i % 4 === 2) j += L({ type: 'failed', key: `v2:${id}`, agentId: id });
    }
    if (run === 'wf_1') j += '{"type":"result","agentId":"a0';   // a line still being written
    const jf = path.join(dir, 'workflows', run, 'journal.jsonl');
    fs.writeFileSync(jf, j);
    journals.push(jf);
  }
  return { root, dir, files, journals };
}

/** fs.promises whose file handles call `onRead(reads so far, file)` after each read resolves; `opens` counts opens. */
function hookedFsp(onRead) {
  const fsp = Object.create(fs.promises);
  let reads = 0;
  fsp.opens = 0;
  fsp.open = async (file, flags) => {
    const fh = await fs.promises.open(file, flags);
    fsp.opens++;
    return {
      read: async (...a) => { const r = await fh.read(...a); onRead(++reads, file); return r; },
      close: () => fh.close(),
      stat: (...a) => fh.stat(...a),
    };
  };
  return fsp;
}


// ------------------------------------------------------------------ attack 2

test('attack 2: 200 awkward agents: every async reader equals its sync reader, cold, file by file and as a listing', async () => {
  const s = agentStore(200);
  for (const opts of [{ all: true, max: 200 }, { all: false, max: 24 }]) {
    agents.resetAgentCaches();
    const want = agents.listAgents(s.dir, NOW, fs, opts.max, opts);
    agents.resetAgentCaches();
    const got = await agents.listAgentsAsync(s.dir, NOW, fs, opts.max, opts);
    assert.deepStrictEqual(got, want, `listing ${JSON.stringify(opts)}`);
    // Warm: the async caches answer what a cold sync listing answers.
    const warm = await agents.listAgentsAsync(s.dir, NOW, fs, opts.max, opts);
    assert.deepStrictEqual(warm, want, `warm listing ${JSON.stringify(opts)}`);
  }
  for (const f of s.files) {
    const st = fs.statSync(f);
    const name = path.basename(f);
    agents.resetAgentCaches();
    const line = agents.agentLastLine(f, fs, st.size);
    assert.strictEqual(await agents.agentLastLineAsync(f, fs.promises, st), line, `last line of ${name}`);
    agents.resetAgentCaches();
    const task = agents.agentTaskCached(f, st);
    agents.resetAgentCaches();
    assert.strictEqual(await agents.agentTaskCachedAsync(f, st), task, `task head of ${name}`);
    agents.resetAgentCaches();
    const meta = agents.agentMetaCached(f);
    agents.resetAgentCaches();
    assert.deepStrictEqual(await agents.agentMetaCachedAsync(f), meta, `meta of ${name}`);
  }
  for (const j of s.journals) {
    agents.resetAgentCaches();
    const want = agents.journalIndexCached(j);
    agents.resetAgentCaches();
    assert.deepStrictEqual(await agents.journalIndexCachedAsync(j), want, `journal ${j}`);
    assert.deepStrictEqual(want, agents.journalIndex(j));
  }
});

test('attack 2: a file appended or replaced between the async reader\'s reads answers what the sync reader answers on the file its stat saw', async () => {
  const s = agentStore(8);
  const snaps = scratch('offloop-chk-snap-');
  for (const [k, f] of s.files.entries()) {
    const st = fs.statSync(f);
    const snap = path.join(snaps, `${k}.jsonl`);
    fs.copyFileSync(f, snap);
    agents.resetAgentCaches();
    const line = agents.agentLastLine(snap, fs, st.size);
    agents.resetAgentCaches();
    const task = agents.agentTaskCached(snap, fs.statSync(snap));
    const appendAfterFirst = hookedFsp((n) => { if (n === 1) fs.appendFileSync(f, say(NOW, `landed between reads ${k}`)); });
    agents.resetAgentCaches();
    assert.strictEqual(await agents.agentLastLineAsync(f, appendAfterFirst, st), line, `last line, kind ${k}, appended`);
    agents.resetAgentCaches();
    assert.strictEqual(await agents.agentTaskCachedAsync(f, st, appendAfterFirst), task, `task head, kind ${k}, appended`);
    if (k >= 6) continue;   // a cold tail's last resort reads the path again: not this reader's question
    fs.copyFileSync(snap, f);
    const st2 = fs.statSync(f);
    const replaceAfterFirst = hookedFsp((n) => {
      if (n !== 1) return;
      const tmp = `${f}.new`;
      fs.writeFileSync(tmp, ask(NOW, 'another session') + say(NOW, 'Replaced.'));
      fs.renameSync(tmp, f);
    });
    agents.resetAgentCaches();
    assert.strictEqual(await agents.agentLastLineAsync(f, replaceAfterFirst, st2), line, `last line, kind ${k}, replaced`);
  }
});

test('attack 2: a 200-agent async listing whose files are appended mid-listing equals the sync listing of the files as listed', async () => {
  const s = agentStore(200);
  // The sync listing of the files as listed, taken before anything is appended.
  // It was taken from a copy, and a copy is born when it is copied
  // (preserveTimestamps carries only mtime and atime): its rows' startedAt made
  // this test red whenever the store and its copy straddled a second.
  agents.resetAgentCaches();
  const want = agents.listAgents(s.dir, NOW, fs, 200, { all: true });
  const fsp = hookedFsp((n, file) => {
    if (/agent-[^/]+\.jsonl$/.test(file)) fs.appendFileSync(file, say(NOW, 'landed mid-listing'));
  });
  const fsImpl = Object.defineProperty(Object.create(fs), 'promises', { value: fsp });
  agents.resetAgentCaches();
  const got = await agents.listAgentsAsync(s.dir, NOW, fsImpl, 200, { all: true });
  assert.deepStrictEqual(got, want);
});

test('attack 2 (OFFLOOP_OLD_LIB): the base commit\'s readers answer what these answer on the same 200 agents', { skip: !process.env.OFFLOOP_OLD_LIB }, async () => {
  const old = require(path.join(process.env.OFFLOOP_OLD_LIB, 'agents'));
  const s = agentStore(200);
  for (const opts of [{ all: true, max: 200 }, { all: false, max: 24 }]) {
    old.resetAgentCaches();
    agents.resetAgentCaches();
    assert.deepStrictEqual(agents.listAgents(s.dir, NOW, fs, opts.max, opts), old.listAgents(s.dir, NOW, fs, opts.max, opts));
    agents.resetAgentCaches();
    assert.deepStrictEqual(await agents.listAgentsAsync(s.dir, NOW, fs, opts.max, opts), old.listAgents(s.dir, NOW, fs, opts.max, opts));
  }
  for (const f of s.files) {
    const st = fs.statSync(f);
    assert.strictEqual(agents.agentLastLine(f, fs, st.size), old.agentLastLine(f, fs, st.size), path.basename(f));
  }
});

// ------------------------------------------------------------------ attack 3

const jline = (k) => L({ type: 'result', agentId: `a${k}`, result: { summary: `s${k}` } });

test('attack 3 (guard): under constant appends with the shared entry moved at every read, journalIndexForAsync opens the file at most three times', async () => {
  const j = path.join(scratch('offloop-chk-j-'), 'journal.jsonl');
  fs.writeFileSync(j, jline(0) + jline(1));
  agents.resetAgentCaches();
  agents.journalIndexCached(j);
  fs.appendFileSync(j, jline(2));
  let k = 3;
  const fsp = hookedFsp(() => {
    fs.appendFileSync(j, jline(k++));
    agents.journalIndexCached(j);          // another call moves the shared entry
    fs.appendFileSync(j, jline(k++));      // and the file grows again
  });
  const idx = await agents.journalIndexCachedAsync(j, fsp);
  assert.ok(fsp.opens <= 3, `${fsp.opens} reads of one journal`);
  // Whatever version it answered is a whole prefix of the file.
  const ids = [...idx.summaries.keys()];
  assert.deepStrictEqual(ids, ids.map((_, i) => `a${i}`));
});

test('attack 3: a retry that read an older version never stores it over the newer one another call stored meanwhile', async () => {
  const j = path.join(scratch('offloop-chk-j-'), 'journal.jsonl');
  fs.writeFileSync(j, jline(0) + jline(1));
  agents.resetAgentCaches();
  agents.journalIndexCached(j);
  fs.appendFileSync(j, jline(2));          // grown: the async call has to read
  let k = 3;
  const fsp = hookedFsp((n) => {
    fs.appendFileSync(j, jline(k++));
    agents.journalIndexCached(j);          // stores the newest version
    if (n < 3) fs.appendFileSync(j, jline(k++));   // grown again, so the retry reads; not after the third
  });
  await agents.journalIndexCachedAsync(j, fsp);
  assert.equal(fsp.opens, 3, 'the call should have reached its third, unchecked try');
  // The file has not changed since the newest version was stored: a look at it reads nothing.
  let opens = 0;
  const counting = Object.assign(Object.create(fs), { openSync: (...a) => { opens++; return fs.openSync(...a); } });
  const idx = agents.journalIndexCached(j, counting);
  assert.deepStrictEqual(idx, agents.journalIndex(j), 'the answer is still the whole file');
  assert.equal(opens, 0, 'an older version was stored over the newer one: the unchanged journal is read again');
});

// ------------------------------------------------------------------ attack 1

test('attack 1 (guard): the watch\'s dry run of watchStep changes nothing it is given, on every branch, and asks what the real step asks', () => {
  const now = 10_000_000;
  const opts = { now, quietMs: 60_000, stallMs: 120_000, waitingMs: 90_000 };
  const key = (r) => `p1\t${r}`;
  const row = (extra) => ({ state: 'idle', since: now - 1000, runAt: null, runOffset: null, said: null, born: null, fresh: false, ...extra });
  const prev = new Map([
    [key('quiet'), row({ state: 'idle', since: now - 120_000, runAt: now - 180_000, runOffset: 100, born: 5, seenAt: now - 1000, seenSize: 200, transcriptId: 't-quiet' })],
    [key('stall'), row({ state: 'running', since: now - 900_000, runAt: now - 900_000, runOffset: 0, born: 6, seenAt: now - 1000, seenSize: 300, transcriptId: 't-stall' })],
    [key('wait'), row({ state: 'attention', since: now - 200_000, born: 7, seenAt: now - 1000, seenSize: 10, transcriptId: 't-wait' })],
    [key('lost'), row({ state: 'running', born: 8 })],
    [key('kept'), row({ state: 'running', born: 9 })],
    [key('reseen'), row({ state: 'idle', since: now - 5000, runAt: now - 9000, runOffset: 50, born: 10, seenAt: now - 1000, seenSize: 999, transcriptId: 't-old' })],
    [key('turned'), row({ state: 'idle', since: now - 5000, born: 11, seenAt: now - 700, seenSize: 400, transcriptId: 't-turned' })],
    [key('done'), row({ state: 'idle', since: now - 120_000, runAt: now - 180_000, runOffset: 5, said: 'quiet', born: 12 })],
  ]);
  const m = (role, extra) => ({
    key: key(role), role, name: `s-${role}`, claudeName: role, state: 'idle', workAt: null, transcriptSize: null,
    transcript: `/srv/t/${role}.jsonl`, transcriptId: `t-${role}`, born: null, fromStart: false, startAt: null, lost: null, ...extra,
  });
  const members = [
    m('quiet', { born: 5, transcriptSize: 250 }),
    m('stall', { state: 'running', born: 6, workAt: now - 360_000, transcriptSize: 300 }),
    m('wait', { state: 'attention', born: 7, transcriptSize: 10 }),
    m('lost', { state: null, born: 8, lost: { at: 77, state: 'returning' } }),
    m('kept', { state: null, born: 9, lost: { at: 78, state: 'kept' } }),
    m('reseen', { born: 10, transcriptId: 't-new', transcriptSize: 20 }),
    m('turned', { state: 'running', born: 11, transcriptSize: 450, workAt: now - 1000 }),
    m('done', { born: 12 }),
    m('new', { state: 'running', born: 13, fromStart: true, startAt: now - 5000 }),
  ];
  const before = JSON.stringify([...prev]);
  const mbefore = JSON.stringify(members);
  const asked = [];
  const dry = reportsLib.watchStep(prev, members, { ...opts, contactSince: (mm, r) => { asked.push([mm.key, r.runOffset]); return null; } });
  assert.equal(JSON.stringify([...prev]), before, 'the dry run changed a row it was given');
  assert.equal(JSON.stringify(members), mbefore, 'the dry run changed a member');
  for (const [k, r] of dry.rows) assert.notStrictEqual(r, prev.get(k), `the dry run handed back ${k}'s own row`);
  assert.ok(asked.length > 0, 'the quiet branch was not reached');
  for (const answer of [false, true, null]) {
    const again = [];
    const real = reportsLib.watchStep(prev, members, { ...opts, contactSince: (mm, r) => { again.push([mm.key, r.runOffset]); return answer; } });
    assert.deepStrictEqual(again, asked, `the real step (answer ${answer}) asked something the dry run did not`);
    assert.equal(JSON.stringify([...prev]), before);
    const kinds = real.notices.map((n) => `${n.role}:${n.kind}`).sort();
    assert.deepStrictEqual(kinds.filter((x) => !x.startsWith('quiet:')), ['kept:kept', 'lost:lost', 'stall:stalled', 'wait:waiting']);
    assert.equal(kinds.includes('quiet:quiet'), answer === false);
    // The next look, from the real step's rows, says nothing twice.
    const next = reportsLib.watchStep(real.rows, members, { ...opts, now: now + 1000, contactSince: () => false });
    const repeated = next.notices.filter((n) => real.notices.some((o) => o.key === n.key && o.kind === n.kind));
    assert.deepStrictEqual(repeated, [], `said twice (answer ${answer})`);
  }
});

// ------------------------------------------------------------------ attacks 5 and 6: a real daemon

let PORT = 17140 + (process.pid % 20);
let BASE = `http://127.0.0.1:${PORT}`;
const { freePortInBlock, ownDaemon } = require('./daemon-port');   // the start moves PORT to a free port of its block
const SESS = `offchk_${process.pid}`;
const CLAUDE_ID = `offchk-${process.pid}-0000`;
const TMUX_SOCK = `huginn-test-${process.pid}`;
const daemonRun = { child: null, tmp: null, token: '', stdout: '', stderr: '', slowLog: '', gate: '' };
const wait = (ms) => new Promise((ok) => setTimeout(ok, ms));

async function api(p) {
  const r = await fetch(BASE + p, { headers: { Authorization: `Bearer ${daemonRun.token}` } });
  const text = await r.text();
  let body = text;
  try { body = JSON.parse(text); } catch { /* not JSON */ }
  return { status: r.status, body };
}

function tmux(args) { return execFileSync('tmux', ['-L', TMUX_SOCK, ...args], { encoding: 'utf8' }).trim(); }

async function startDaemon() {
  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'offloop-chk-d-'));
  daemonRun.tmp = tmp;
  daemonRun.token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), daemonRun.token, { mode: 0o600 });
  for (const d of ['data', 'state', 'claude']) fs.mkdirSync(path.join(tmp, d));
  const projects = path.join(tmp, 'projects');
  const store = agentStore(200, { kinds: 6, root: path.join(projects, CLAUDE_ID) });   // no cold tails: their last resort is declared sync
  const parent = path.join(projects, `${CLAUDE_ID}.jsonl`);
  let p = ask(NOW - 700, 'Fan out over the store.');
  for (let i = 0; i < 40; i++) p += call(NOW - 690 + i, 'Task', { description: `Agent ${i}`, prompt: `Task ${i}` });
  fs.writeFileSync(parent, p + say(NOW - 100, 'Waiting on the agents.'));
  tmux(['new-session', '-d', '-s', SESS, '-c', tmp, '-x', '80', '-y', '24', 'cat >/dev/null']);
  fs.writeFileSync(path.join(tmp, 'state', SESS), JSON.stringify({
    state: 'idle', sessionId: CLAUDE_ID, transcript: parent, cwd: tmp, ts: Math.floor(Date.now() / 1000),
  }));
  daemonRun.slowLog = path.join(tmp, 'slow.log');
  daemonRun.gate = path.join(tmp, 'async.gate');
  fs.writeFileSync(daemonRun.slowLog, '');
  PORT = await freePortInBlock(17140, PORT);   // another run of this file may hold the block's pick
  BASE = `http://127.0.0.1:${PORT}`;
  const child = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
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
      NODE_OPTIONS: `--require ${path.join(__dirname, 'offloop-checks-slowfs.js')}`,
      OFFLOOP_SLOW_ROOT: store.dir,
      OFFLOOP_SLOW_MS: '150',
      OFFLOOP_SLOW_LOG: daemonRun.slowLog,
      OFFLOOP_ASYNC_GATE: daemonRun.gate,
      OFFLOOP_ASYNC_MS: '4000',
    },
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  daemonRun.child = child;
  child.stdout.on('data', (b) => { daemonRun.stdout += b; });
  child.stderr.on('data', (b) => { daemonRun.stderr += b; });
  for (let i = 0; i < 300; i++) {
    try { if ((await api('/v1/ping')).status === 200) break; } catch { /* not up */ }
    await wait(100);
  }
  await ownDaemon(child, () => daemonRun.stdout + daemonRun.stderr, PORT);   // what answered is this daemon, or the error says what it printed
  const own = await api('/v1/scratchpads');
  if (own.status === 401) throw new Error(`port ${PORT} is held by another huginn-appd (ss -ltnp | grep ${PORT})`);
}

after(async () => {
  await stopDaemon(daemonRun.child);
  try { tmux(['kill-server']); } catch { /* no server */ }
  if (daemonRun.tmp) fs.rmSync(daemonRun.tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
  for (const d of scratchDirs) fs.rmSync(d, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

/** `work` while /v1/ping is asked every 20 ms; the slowest answer, and the slowed sync reads logged meanwhile. */
async function pingDuring(work) {
  fs.writeFileSync(daemonRun.slowLog, '');
  let worst = 0;
  let pings = 0;
  let done = false;
  const pinger = (async () => {
    while (!done) {
      const t0 = Date.now();
      const r = await api('/v1/ping');
      if (r.status === 200) { pings++; worst = Math.max(worst, Date.now() - t0); }
      await wait(20);
    }
  })();
  let out;
  try { out = await work(); } finally { done = true; await pinger; }
  return { out, worst, pings, slow: fs.readFileSync(daemonRun.slowLog, 'utf8').trim() };
}

test('attack 5 (daemon): /agents?all=1 and the graph over 200 agents read no agent file on the loop; a cheap route answers within 100 ms', async (t) => {
  await startDaemon();
  const list = await pingDuring(() => api(`/v1/sessions/${SESS}/agents?all=1`));
  assert.equal(list.out.status, 200, JSON.stringify(list.out.body).slice(0, 300));
  assert.equal(list.out.body.agents.length, 200);
  const graph = await pingDuring(() => api(`/v1/sessions/${SESS}/graph`));
  assert.equal(graph.out.status, 200, JSON.stringify(graph.out.body).slice(0, 300));
  t.diagnostic(`/agents?all=1: slowest ping ${list.worst} ms of ${list.pings}; graph: ${graph.worst} ms of ${graph.pings}`);
  assert.equal(list.slow, '', `sync reads of agent files on the loop during /agents?all=1:\n${list.slow}`);
  assert.equal(graph.slow, '', `sync reads of agent files on the loop during the graph:\n${graph.slow}`);
  // What the daemon's own lag logger said held the loop, for the message.
  const lag = `${daemonRun.stdout}\n${daemonRun.stderr}`.split('\n').filter((l) => /lag|held/i.test(l)).slice(-6).join('\n');
  assert.ok(list.pings > 3 && list.worst < 100, `/v1/ping waited ${list.worst} ms behind /agents?all=1 (${list.pings} pings)\n${lag}`);
  assert.ok(graph.worst < 100, `/v1/ping waited ${graph.worst} ms behind the graph (${graph.pings} pings; /agents?all=1: ${list.worst} ms)\n${lag}`);
});

test('attack 6 (daemon, guard): SIGTERM with the listing\'s async reads still out: a clean exit, nothing on stderr about a handle', async (t) => {
  if (!daemonRun.child || daemonRun.child.exitCode !== null) { t.skip('no daemon'); return; }
  fs.writeFileSync(daemonRun.gate, '');
  const pending = api(`/v1/sessions/${SESS}/agents?all=1`).catch(() => null);
  await wait(500);
  const exited = new Promise((ok) => daemonRun.child.once('exit', (code, signal) => ok({ code, signal })));
  daemonRun.child.kill('SIGTERM');
  const r = await Promise.race([exited, wait(15_000).then(() => null)]);
  await pending;
  assert.ok(r, 'still running 15 s after SIGTERM');
  assert.equal(r.code, 0, `exit ${JSON.stringify(r)}; stderr: ${daemonRun.stderr.slice(-800)}`);
  assert.doesNotMatch(daemonRun.stderr, /EBADF|Unhandled|TypeError|ReferenceError|Warning: Closing file descriptor/);
});
