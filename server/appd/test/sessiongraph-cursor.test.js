'use strict';
// An unchanged graph poll is cheap, and never wrong.
//
// A cursored /graph poll asks one question: has this session's transcript, or
// any of its agent transcripts, grown since the cursor the client holds? It used
// to answer by walking the whole session — every agent file stat'd twice, the
// whole wire built — and only then comparing. On a session with ~2,800 agent
// files that was 323-479 ms for a 134-byte answer.
//
// The cheap answer keeps each session's agent listing and sizes, and keeps them
// only while the kernel reports nothing changed in their directories. These
// tests are the attacks on that: every way an agent file can change without its
// directory's mtime moving, and every way a directory can go or come back.
//
// The ground truth is always taken the slow way, outside the code under test:
// the transcript's size and agentBytesOf, which stats every agent file.
//
// Fixtures are SYNTHETIC transcripts written into a temp dir.

const { test, after, beforeEach } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');

const graph = require('../lib/sessiongraph');

const scratchDirs = [];
const scratch = (dir) => { scratchDirs.push(dir); return dir; };
after(() => {
  graph.resetCache();
  for (const d of scratchDirs) fs.rmSync(d, { recursive: true, force: true });
});
beforeEach(() => graph.resetCache());

const clock = 1_756_000_000;
const T = (s) => new Date((clock + s) * 1000).toISOString();
const L = (o) => `${JSON.stringify(o)}\n`;

const user = (text, at) => ({ type: 'user', timestamp: T(at), message: { role: 'user', content: text } });
const call = (id, at, blocks, o = 5, model = 'claude-opus-5') => ({
  type: 'assistant', requestId: id, timestamp: T(at),
  message: { role: 'assistant', model, content: blocks, usage: { input_tokens: 1, output_tokens: o } },
});
const result = (id, at, content = 'ok', isError = false) => ({
  type: 'user', timestamp: T(at),
  message: { role: 'user', content: [{ type: 'tool_result', tool_use_id: id, content, is_error: isError }] },
});

/** An hour ago: an agent that finished long since, the case a "running only" rule skips. */
const OLD = new Date(Date.now() - 3600_000);

function agentFile(where, id, records, meta) {
  const f = path.join(where, `agent-${id}.jsonl`);
  fs.writeFileSync(f, records.map(L).join(''));
  if (meta) fs.writeFileSync(path.join(where, `agent-${id}.meta.json`), JSON.stringify(meta));
  return f;
}

/**
 * A parent that fanned out: one direct agent it has merged, one workflow run
 * with two members (one settled in the journal), an errored tool call, a turn
 * still in flight, and [bulk] more finished direct agents. Every agent file is
 * an hour old.
 */
function session({ bulk = 0, sid = 'cur1' } = {}) {
  const root = scratch(fs.mkdtempSync(path.join(os.tmpdir(), 'graph-cursor-')));
  const file = path.join(root, `${sid}.jsonl`);
  fs.writeFileSync(file, [
    user('fan out', 0),
    call('p1', 1, [
      { type: 'tool_use', id: 'ag1', name: 'Agent', input: { description: 'Check the switches' } },
      { type: 'tool_use', id: 'wf1', name: 'Workflow', input: { script: "export const meta = {name: 'sweep'}" } },
      { type: 'tool_use', id: 'b1', name: 'Bash', input: { command: 'false' } },
    ]),
    result('wf1', 2, 'started wf_run'),
    result('b1', 3, 'exit 1', true),
    result('ag1', 30, 'switches fine'),
  ].map(L).join(''));
  const subs = path.join(root, sid, 'subagents');
  const run = path.join(subs, 'workflows', 'wf_run');
  fs.mkdirSync(run, { recursive: true });
  const files = [];
  files.push(agentFile(subs, 'd1', [user('Check the switches', 4), call('d1a', 5, [{ type: 'text', text: 'fine' }], 7)],
    { agentType: 'Explore', toolUseId: 'ag1', spawnDepth: 1 }));
  for (const id of ['w1', 'w2']) {
    files.push(agentFile(run, id, [user(`Sweep ${id}`, 6), call(`${id}a`, 7, [{ type: 'text', text: 'swept' }], 3, 'claude-haiku-4-5')],
      { agentType: 'workflow-subagent', spawnDepth: 1 }));
  }
  fs.writeFileSync(path.join(run, 'journal.jsonl'), L({ type: 'result', agentId: 'w1', result: { summary: 'Swept.' } }));
  for (let i = 0; i < bulk; i++) {
    files.push(agentFile(subs, `bulk${i}`, [user(`Look at part ${i}`, 8), call(`bk${i}`, 9, [{ type: 'text', text: 'done' }], 2)]));
  }
  for (const f of files) fs.utimesSync(f, OLD, OLD);
  return { root, file, sid, subs, run };
}

/** Where the session really is, taken the slow way. */
function truth({ file, sid }) {
  return { size: fs.statSync(file).size, agentBytes: graph.agentBytesOf(file, sid) };
}

const isAgentFile = (p) => /agent-[^/]*\.jsonl$/.test(String(p));

/** Runs [fn] counting the stats of agent files and the listings under [root]. */
async function counting(root, fn) {
  const counts = { stat: 0, readdir: 0 };
  const orig = { statSync: fs.statSync, lstatSync: fs.lstatSync, readdirSync: fs.readdirSync, stat: fs.stat };
  fs.statSync = function (p, ...a) { if (isAgentFile(p)) counts.stat++; return orig.statSync.call(fs, p, ...a); };
  fs.lstatSync = function (p, ...a) { if (isAgentFile(p)) counts.stat++; return orig.lstatSync.call(fs, p, ...a); };
  fs.stat = function (p, ...a) { if (isAgentFile(p)) counts.stat++; return orig.stat.call(fs, p, ...a); };
  fs.readdirSync = function (p, ...a) {
    if (String(p).startsWith(root)) counts.readdir++;
    return orig.readdirSync.call(fs, p, ...a);
  };
  try {
    const out = await fn();
    return { out, counts };
  } finally {
    Object.assign(fs, orig);
  }
}

const cursorOf = (s, opts) => graph.sessionCursorAsync(s.file, s.sid, opts);

// ------------------------------------------------- 1. a file grows in place

test('[1] an append to a finished agent\'s file is seen by the next poll, though its directory did not change', async () => {
  const s = session();
  const first = await cursorOf(s);
  assert.deepEqual(first, truth(s));
  const dirMtime = fs.statSync(s.subs).mtimeMs;
  const extra = L(call('d1b', 40, [{ type: 'text', text: 'one more thing' }], 9));
  fs.appendFileSync(path.join(s.subs, 'agent-d1.jsonl'), extra);
  assert.equal(fs.statSync(s.subs).mtimeMs, dirMtime, 'the premise: an append leaves the directory alone');
  const second = await cursorOf(s);
  assert.equal(second.agentBytes, first.agentBytes + Buffer.byteLength(extra), 'the append was not seen');
  assert.deepEqual(second, truth(s));
});

test('[1] a workflow member\'s append is seen, and so is one whose mtime was put back', async () => {
  const s = session();
  await cursorOf(s);
  const member = path.join(s.run, 'agent-w2.jsonl');
  fs.appendFileSync(member, L(call('w2b', 41, [{ type: 'text', text: 'late' }])));
  assert.deepEqual(await cursorOf(s), truth(s), 'a member in a run directory');
  // The same again, with the file's own clock put back: nothing about the file's
  // mtime may be what tells the poll it grew.
  const d1 = path.join(s.subs, 'agent-d1.jsonl');
  const before = await cursorOf(s);
  fs.appendFileSync(d1, L(call('d1c', 42, [{ type: 'text', text: 'quiet' }])));
  fs.utimesSync(d1, OLD, OLD);
  const after2 = await cursorOf(s);
  assert.ok(after2.agentBytes > before.agentBytes, 'an append with its mtime put back was missed');
  assert.deepEqual(after2, truth(s));
});

test('[1] the graph after a cheap poll walks the appended bytes', async () => {
  const s = session();
  const g1 = await graph.sessionGraphAsync(s.file, s.sid);
  const d1 = g1.agents.find((a) => a.id === 'd1');
  assert.equal(d1.tokens.output, 7);
  await cursorOf(s);
  fs.appendFileSync(path.join(s.subs, 'agent-d1.jsonl'), L(call('d1b', 40, [{ type: 'text', text: 'more' }], 9)));
  const c = await cursorOf(s);
  const g2 = await graph.sessionGraphAsync(s.file, s.sid);
  assert.deepEqual(g2.cursor, c, 'the poll and the map disagree about where the session is');
  assert.equal(g2.agents.find((a) => a.id === 'd1').tokens.output, 16, 'the appended call was not counted');
});

// ----------------------------------------- 2. files and directories come and go

test('[2] a new agent, a removed agent and a new run are each seen by the next poll', async () => {
  const s = session();
  await cursorOf(s);
  agentFile(s.subs, 'late', [user('Late one', 50), call('lt', 51, [{ type: 'text', text: 'hi' }])]);
  assert.deepEqual(await cursorOf(s), truth(s), 'a new direct agent');
  fs.unlinkSync(path.join(s.subs, 'agent-late.jsonl'));
  assert.deepEqual(await cursorOf(s), truth(s), 'a removed agent');
  const run2 = path.join(s.subs, 'workflows', 'wf_two');
  fs.mkdirSync(run2);
  assert.deepEqual(await cursorOf(s), truth(s), 'an empty new run');
  agentFile(run2, 'm1', [user('Second run', 52), call('m1a', 53, [{ type: 'text', text: 'ok' }])]);
  assert.deepEqual(await cursorOf(s), truth(s), 'a member in the new run');
  // The sibling root the CLI also writes runs into (lib/agents.js workflowDirs).
  const sib = path.join(s.root, s.sid, 'workflows', 'wf_three');
  fs.mkdirSync(sib, { recursive: true });
  agentFile(sib, 'x1', [user('Third run', 54), call('x1a', 55, [{ type: 'text', text: 'ok' }])]);
  assert.deepEqual(await cursorOf(s), truth(s), 'a member under the sibling workflows root');
});

test('[2] the agents directory removed, then replaced with other files: right answer, no throw', async () => {
  const s = session();
  const first = await cursorOf(s);
  assert.ok(first.agentBytes > 0);
  fs.rmSync(s.subs, { recursive: true });
  assert.deepEqual(await cursorOf(s), { size: first.size, agentBytes: 0 }, 'gone means no agent bytes');
  fs.mkdirSync(s.subs);
  agentFile(s.subs, 'new1', [user('A different fan-out', 60), call('n1', 61, [{ type: 'text', text: 'x'.repeat(300) }])]);
  assert.deepEqual(await cursorOf(s), truth(s), 'the replacement directory');
  // Replaced by a RENAME this time: a directory moved into place, not created there.
  const staged = path.join(s.root, 'staged');
  fs.mkdirSync(staged);
  agentFile(staged, 'new2', [user('Moved in', 62), call('n2', 63, [{ type: 'text', text: 'y'.repeat(500) }])]);
  fs.rmSync(s.subs, { recursive: true });
  fs.renameSync(staged, s.subs);
  assert.deepEqual(await cursorOf(s), truth(s), 'a directory renamed into place');
  const g = await graph.sessionGraphAsync(s.file, s.sid);
  // The run lived under the removed directory, so it went with it.
  assert.deepEqual(g.agents.map((a) => a.id), ['new2'], 'the map lists what is there now');
});

test('[2] a session whose agents arrive only later', async () => {
  const root = scratch(fs.mkdtempSync(path.join(os.tmpdir(), 'graph-cursor-')));
  const s = { root, sid: 'late1', file: path.join(root, 'late1.jsonl') };
  fs.writeFileSync(s.file, L(user('just talk', 0)));
  assert.deepEqual(await cursorOf(s), { size: fs.statSync(s.file).size, agentBytes: 0 });
  assert.deepEqual(await cursorOf(s), { size: fs.statSync(s.file).size, agentBytes: 0 }, 'and again, still none');
  const subs = path.join(root, 'late1', 'subagents');
  fs.mkdirSync(subs, { recursive: true });
  agentFile(subs, 'a1', [user('First agent', 1), call('a1a', 2, [{ type: 'text', text: 'here' }])]);
  assert.deepEqual(await cursorOf(s), truth(s), 'the first agent of the session');
  assert.ok(truth(s).agentBytes > 0);
});

test('[2] a transcript that is not there is null, not a throw', async () => {
  const s = session();
  fs.unlinkSync(s.file);
  assert.equal(await cursorOf(s), null);
});

// --------------------------------------------------- 3. inside one mtime tick

test('[3] a file created in the same mtime tick as the last listing is still seen', async () => {
  const s = session();
  agentFile(s.subs, 'tickA', [user('A', 70), call('ta', 71, [{ type: 'text', text: 'a' }])]);
  // A coarse clock: whole seconds, and the second file lands in the same one,
  // so the directory reads exactly as it did when it was listed.
  const tick = Math.floor(Date.now() / 1000) - 5;
  fs.utimesSync(s.subs, tick, tick);
  await cursorOf(s);
  agentFile(s.subs, 'tickB', [user('B', 72), call('tb', 73, [{ type: 'text', text: 'b' }])]);
  fs.utimesSync(s.subs, tick, tick);
  assert.equal(fs.statSync(s.subs).mtimeMs, tick * 1000);
  assert.deepEqual(await cursorOf(s), truth(s), 'the second file of the tick was missed');
});

test('[3] a file replaced under the same name, size and mtime is read again, not resumed', async () => {
  const s = session();
  const d1 = path.join(s.subs, 'agent-d1.jsonl');
  const g1 = await graph.sessionGraphAsync(s.file, s.sid);
  assert.equal(g1.agents.find((a) => a.id === 'd1').tokens.output, 7);
  const old = fs.readFileSync(d1, 'utf8');
  // Same byte count, different spend: output 7 -> 8 is one digit for one digit.
  const swapped = old.replace('"output_tokens":7', '"output_tokens":8');
  assert.equal(swapped.length, old.length);
  const was = fs.statSync(d1);
  const tmp = path.join(s.subs, 'swap.tmp');
  fs.writeFileSync(tmp, swapped);
  fs.renameSync(tmp, d1);
  fs.utimesSync(d1, was.atime, was.mtime);
  const now = fs.statSync(d1);
  assert.equal(now.size, was.size);
  assert.equal(now.mtimeMs, was.mtimeMs);
  assert.notEqual(now.ino, was.ino, 'the premise: a different file under the same name');
  const g2 = await graph.sessionGraphAsync(s.file, s.sid);
  assert.equal(g2.agents.find((a) => a.id === 'd1').tokens.output, 8, 'the old file\'s parse was kept for a new file');
  assert.deepEqual(await cursorOf(s), truth(s));
});

// ------------------------------------------------------------ 4. what it costs

test('[4] an unchanged poll over 3,000 agent files stats none of them and lists nothing', async () => {
  const s = session({ bulk: 3000 });
  const first = await cursorOf(s);
  assert.deepEqual(first, truth(s));
  const t0 = process.hrtime.bigint();
  const { out, counts } = await counting(s.root, () => cursorOf(s));
  const ms = Number(process.hrtime.bigint() - t0) / 1e6;
  assert.deepEqual(out, first);
  assert.equal(counts.stat, 0, `an unchanged poll stat'd ${counts.stat} agent files`);
  assert.equal(counts.readdir, 0, `an unchanged poll listed ${counts.readdir} directories`);
  // Generous for a busy host; it measures about a millisecond.
  assert.ok(ms < 50, `an unchanged poll took ${ms.toFixed(1)} ms`);
});

test('[4] a warm graph and overview of an unchanged session stat no agent file', async () => {
  const s = session({ bulk: 3000 });
  const g1 = await graph.sessionGraphAsync(s.file, s.sid);
  assert.equal(g1.agents.length, 3003);
  const g = await counting(s.root, () => graph.sessionGraphAsync(s.file, s.sid));
  assert.equal(g.counts.stat, 0, `a warm graph stat'd ${g.counts.stat} agent files (it was twice each)`);
  assert.deepEqual(g.out.cursor, g1.cursor);
  const o = await counting(s.root, () => graph.sessionOverviewAsync(s.file, s.sid));
  assert.equal(o.counts.stat, 0, `a warm overview stat'd ${o.counts.stat} agent files`);
});

// --------------------------------------------------- 5. the header's numbers

test('[5] the overview\'s totals are the graph\'s totals, to the field', async () => {
  const s = session({ bulk: 40 });
  // A running agent beside the finished ones, so activeAgents is not trivially 0.
  agentFile(s.subs, 'live', [user('Still going', 80), call('lv', 81, [{ type: 'text', text: 'working' }])]);
  const now = Date.now();
  const g = await graph.sessionGraphAsync(s.file, s.sid, { now });
  const o = await graph.sessionOverviewAsync(s.file, s.sid, { now });
  assert.ok(g.totals.agentCount >= 44 && g.totals.activeAgents === 1 && g.totals.errors === 1,
    `the fixture is not what this test needs: ${JSON.stringify(g.totals)}`);
  assert.deepEqual(o.totals, g.totals);
  assert.deepEqual(o.rate, g.rate);
  assert.deepEqual(o.cursor, g.cursor);
  assert.equal(o.nodes, undefined);
  assert.equal(o.agents, undefined);
  // And after a change, the two still agree.
  fs.appendFileSync(path.join(s.run, 'agent-w2.jsonl'), L(call('w2z', 90, [{ type: 'text', text: 'z' }], 11, 'claude-sonnet-4-5')));
  const g2 = await graph.sessionGraphAsync(s.file, s.sid, { now });
  const o2 = await graph.sessionOverviewAsync(s.file, s.sid, { now });
  assert.deepEqual(o2.totals, g2.totals);
  assert.notDeepEqual(g2.totals.agentTokens, g.totals.agentTokens, 'the change was not counted');
});

// ------------------------------------------------- when the kernel cannot help

test('[guard] with no directory watch to be had, every poll looks again and still sees an append', async () => {
  const s = session();
  const orig = fs.watch;
  fs.watch = () => { const e = new Error('no watches left'); e.code = 'ENOSPC'; throw e; };
  try {
    await cursorOf(s);
    fs.appendFileSync(path.join(s.subs, 'agent-d1.jsonl'), L(call('d1b', 40, [{ type: 'text', text: 'x' }])));
    assert.deepEqual(await cursorOf(s), truth(s));
  } finally {
    fs.watch = orig;
  }
});

test('[guard] watches are let go: a reset closes them all, and a session pushed out of the kept set closes its own', async () => {
  const agentdir = require('../lib/agentdir');
  const s = session();
  await cursorOf(s);
  assert.ok(agentdir.openWatchCount() >= 3, `the session is watched (${agentdir.openWatchCount()})`);
  graph.resetCache();
  assert.equal(agentdir.openWatchCount(), 0, 'a reset left watches open');
  // More sessions than are kept: the oldest go, and their watches with them.
  for (let i = 0; i <= agentdir.SNAP_MAX; i++) await cursorOf(session({ sid: `many${i}` }));
  assert.ok(agentdir.openWatchCount() <= agentdir.SNAP_MAX * 3,
    `${agentdir.openWatchCount()} watches for at most ${agentdir.SNAP_MAX} kept sessions`);
  // And a change drops a snapshot's watches at once; the next read re-arms them.
  const t = session({ sid: 'drop1' });
  graph.resetCache();
  await cursorOf(t);
  const armed = agentdir.openWatchCount();
  fs.appendFileSync(path.join(t.subs, 'agent-d1.jsonl'), L(call('d1b', 40, [{ type: 'text', text: 'x' }])));
  await new Promise((r) => setImmediate(() => setImmediate(r)));
  assert.equal(agentdir.openWatchCount(), 0, 'a snapshot that saw a change kept its watches');
  await cursorOf(t);
  assert.equal(agentdir.openWatchCount(), armed);
});

test('[guard] a watch that never reports is outlived by the recheck window', async () => {
  const s = session();
  const orig = fs.watch;
  // A watcher that is armed and then says nothing: a lost event, however caused.
  fs.watch = () => Object.assign(new (require('node:events'))(), { close() {} });
  try {
    const t = Date.now();
    await cursorOf(s, { now: t });
    fs.appendFileSync(path.join(s.subs, 'agent-d1.jsonl'), L(call('d1b', 40, [{ type: 'text', text: 'x' }])));
    const later = await cursorOf(s, { now: t + graph.AGENT_RECHECK_MS + 1 });
    assert.deepEqual(later, truth(s), 'a snapshot older than the window was trusted');
  } finally {
    fs.watch = orig;
  }
});

// ------------------------------------------------- 4w. the watches' own limits

const agentdir = require('../lib/agentdir');

/** The inotify watches this process holds, as the KERNEL counts them; null off Linux. */
function kernelWatches() {
  let fds;
  try { fds = fs.readdirSync('/proc/self/fdinfo'); } catch { return null; }
  let n = 0;
  for (const fd of fds) {
    let info = '';
    try { info = fs.readFileSync(`/proc/self/fdinfo/${fd}`, 'utf8'); } catch { continue; }
    for (const line of info.split('\n')) if (line.startsWith('inotify wd:')) n++;
  }
  return n;
}

function openFds() {
  try { return fs.readdirSync('/proc/self/fd').length; } catch { return null; }
}

/** [n] more workflow runs under [s]: each one more directory to watch, no agents in it. */
function moreRuns(s, n) {
  for (let i = 0; i < n; i++) fs.mkdirSync(path.join(s.subs, 'workflows', `wf_more${i}`));
}

let grown = 0;
/** An append to the session's direct agent: its directory's mtime does not move. */
const grow = (s) => fs.appendFileSync(path.join(s.subs, 'agent-d1.jsonl'),
  L(call(`grow${grown++}`, 40, [{ type: 'text', text: 'more' }])));

test('[4w] a session with more directories than one may watch holds none, and every poll still sees an append', async () => {
  const s = session({ sid: 'wide' });
  moreRuns(s, agentdir.DIRS_MAX);
  assert.deepEqual(await cursorOf(s), truth(s));
  assert.equal(agentdir.openWatchCount(), 0, 'a session past the cap kept part of its watches');
  grow(s);
  assert.deepEqual(await cursorOf(s), truth(s), 'an unwatched session answered from its old listing');
});

test('[4w] the process never holds more than WATCH_MAX watches; sessions past it answer like a sweep', async () => {
  const per = Math.floor(agentdir.DIRS_MAX * 0.9);
  const n = Math.ceil(agentdir.WATCH_MAX / per) + 1;
  assert.ok(n <= agentdir.SNAP_MAX, 'every session here stays kept');
  const k0 = kernelWatches();
  const all = [];
  for (let i = 0; i < n; i++) {
    const s = session({ sid: `cap${i}` });
    // subagents, its workflows root and wf_run are three already.
    moreRuns(s, per - 3);
    all.push(s);
    assert.deepEqual(await cursorOf(s), truth(s), s.sid);
    assert.ok(agentdir.openWatchCount() <= agentdir.WATCH_MAX, `${agentdir.openWatchCount()} watches open`);
  }
  if (k0 !== null) assert.ok(kernelWatches() - k0 <= agentdir.WATCH_MAX, `the kernel holds ${kernelWatches() - k0}`);
  for (const s of all) {
    grow(s);
    assert.deepEqual(await cursorOf(s), truth(s), `${s.sid}: an append was missed`);
  }
});

test('[4w] EMFILE part-way through arming: no half set of watches is kept, the answers are a sweep\'s, and watching comes back', async () => {
  const s = session({ sid: 'emfile' });
  const k0 = kernelWatches();
  const orig = fs.watch;
  let calls = 0;
  fs.watch = function (...a) {
    if (++calls === 2) { const e = new Error('too many open files'); e.code = 'EMFILE'; throw e; }
    return orig.apply(fs, a);
  };
  try {
    assert.deepEqual(await cursorOf(s), truth(s));
    assert.equal(agentdir.openWatchCount(), 0, 'the watch armed before the failure was kept');
    if (k0 !== null) assert.equal(kernelWatches(), k0, 'the kernel still holds the half set');
  } finally {
    fs.watch = orig;
  }
  grow(s);
  assert.deepEqual(await cursorOf(s), truth(s), 'a session that could not be watched answered from its old listing');
  assert.ok(agentdir.openWatchCount() >= 3, `not watched again once watches could be had (${agentdir.openWatchCount()})`);
  grow(s);
  assert.deepEqual(await cursorOf(s), truth(s), 'the re-armed watches missed an append');
});

test('[4w] a watched agents directory deleted and made again is watched again: appends to the new one are seen', async () => {
  const s = session({ sid: 'again' });
  assert.deepEqual(await cursorOf(s), truth(s));
  fs.rmSync(s.subs, { recursive: true, force: true });
  fs.mkdirSync(s.subs);
  agentFile(s.subs, 'd1', [user('Check the switches', 4), call('d1x', 5, [{ type: 'text', text: 'again' }], 7)]);
  assert.deepEqual(await cursorOf(s), truth(s), 'the new directory was not read');
  assert.ok(agentdir.openWatchCount() >= 1, 'the new directory is not watched');
  // The proof that the watch is on the NEW directory, not the deleted one.
  grow(s);
  assert.deepEqual(await cursorOf(s), truth(s), 'an append to the remade directory was missed');
  // Again, made empty this time: its first file is news too.
  fs.rmSync(s.subs, { recursive: true, force: true });
  fs.mkdirSync(s.subs);
  assert.deepEqual(await cursorOf(s), truth(s));
  agentFile(s.subs, 'late', [user('late', 50)]);
  assert.deepEqual(await cursorOf(s), truth(s), 'a file in the remade, empty directory was missed');
});

test('[4w] 1,000 sessions polled and let go leave no watch and no descriptor behind, by the kernel\'s count', async () => {
  const k0 = kernelWatches();
  const fd0 = openFds();
  const t = Date.now();
  for (let i = 0; i < 1000; i++) {
    const s = session({ sid: `leak${i}` });
    await cursorOf(s, { now: t });
    // Half of them change after their poll: a dropped snapshot lets go at once.
    if (i % 2) grow(s);
  }
  const most = agentdir.SNAP_MAX * 3;
  assert.ok(agentdir.openWatchCount() <= most, `${agentdir.openWatchCount()} watches for ${agentdir.SNAP_MAX} kept sessions`);
  if (k0 !== null) assert.ok(kernelWatches() - k0 <= most, `the kernel holds ${kernelWatches() - k0} more watches`);
  // Nobody polls them any more: an hour on, one poll of another session closes them all.
  const last = session({ sid: 'after' });
  await cursorOf(last, { now: t + 3600_000 });
  assert.ok(agentdir.openWatchCount() <= 3, `idle sessions kept ${agentdir.openWatchCount()} watches`);
  graph.resetCache();
  assert.equal(agentdir.openWatchCount(), 0);
  if (k0 !== null) assert.equal(kernelWatches(), k0, 'the kernel still holds watches after the reset');
  if (fd0 !== null) assert.ok(openFds() - fd0 <= 4, `${openFds() - fd0} more descriptors open`);
});
