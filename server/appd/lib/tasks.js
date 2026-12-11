'use strict';
// Background work a session has in flight: shells started with run_in_background,
// and agents running off the main thread.
//
// Why this exists: a session whose turn is blocked on a twenty-minute build LOOKS
// stalled from the conversation and the list — the transcript is silent, the
// spinner may be gone — and the only way to learn otherwise was to open the tmux
// screen and read the TUI. The facts live in two places, discovered by running a
// real background task and looking:
//
//   * `/tmp/claude-<uid>/<project-slug>/<session-uuid>/tasks/` holds one entry per
//     background task: a regular `<id>.output` file for a shell, and a SYMLINK to
//     `subagents/agent-<id>.jsonl` for a background agent.
//   * The shell's writer process keeps its `.output` open for the task's lifetime.
//     An open writer among the session's own descendants is therefore an exact
//     "still running" signal — and the writer's argv names the command, which no
//     file in the tasks dir does.
//
// TWO checks, because each alone over-counts — measured live, not theorized:
//
//   * The fd check: a task is running only while a descendant holds its `.output`
//     open. Without it, a finished task's file counts forever.
//   * The transcript check: FOREGROUND tool calls also write to a tasks file (the
//     daemon's own probe showed its foreground `cp && restart` held open exactly
//     like a background task), so held-open alone counts the command the user is
//     already watching as background work. A background launch is the one whose
//     tool RESULT says "running in background with ID: <id>" — so only ids the
//     transcript names as background count.

const fs = require('node:fs');
const path = require('node:path');

/** How recently an agent's transcript must have grown to count as active. */
const AGENT_FRESH_S = 90;

/**
 * Where a session's task files live. The project slug is read off the transcript
 * path rather than recomputed from cwd, because the slug belongs to the directory
 * Claude STARTED in and the state file's cwd moves as the session cd's around —
 * deriving from cwd pointed at a directory that does not exist.
 */
function taskDirFor(transcriptPath, sessionId, uid) {
  if (!transcriptPath || !sessionId) return null;
  const slug = path.basename(path.dirname(transcriptPath));
  return path.join('/tmp', `claude-${uid}`, slug, sessionId, 'tasks');
}

/** Parses `ps -eo pid,ppid,etimes,args --no-headers`. */
function parsePs(text) {
  const procs = new Map();
  for (const line of String(text || '').split('\n')) {
    const m = /^\s*(\d+)\s+(\d+)\s+(\d+)\s+(.*)$/.exec(line);
    if (!m) continue;
    procs.set(Number(m[1]), { ppid: Number(m[2]), etimes: Number(m[3]), args: m[4] });
  }
  return procs;
}

/** Every pid under `root`, transitively. */
function descendantsOf(procs, root) {
  const children = new Map();
  for (const [pid, p] of procs) {
    if (!children.has(p.ppid)) children.set(p.ppid, []);
    children.get(p.ppid).push(pid);
  }
  const out = [];
  const stack = [...(children.get(root) || [])];
  while (stack.length) {
    const pid = stack.pop();
    out.push(pid);
    for (const c of children.get(pid) || []) stack.push(c);
  }
  return out;
}

/**
 * The human-worthy part of a task's argv. Background shells run as
 *
 *     /bin/bash -c source ~/.claude/shell-snapshots/snapshot-….sh … && <command>
 *
 * and the reader wants the command, not the plumbing. Falls back to the whole
 * argv when the shape is unfamiliar — wrong-but-visible beats hidden.
 */
function cleanCommand(args, max = 90) {
  let s = String(args || '');
  // The wrapper observed live (2026-07-27): source snapshot && shopt … && { … }
  // && eval '<the actual command>' < /dev/null && pwd -P >| /tmp/…-cwd
  // The command is the eval body; everything else is environment plumbing.
  const i = s.indexOf("eval '");
  if (i >= 0) {
    let body = s.slice(i + 6);
    const j = body.lastIndexOf("' < /dev/null");
    if (j >= 0) body = body.slice(0, j);
    else body = body.replace(/'\s*$/, '');
    // Bash single-quote escaping: an embedded quote travels as '\''.
    s = body.split("'\\''").join("'");
  } else {
    const k = s.indexOf('&& ');
    if (k >= 0 && /shell-snapshots/.test(s.slice(0, k))) s = s.slice(k + 3);
  }
  return s.trim().slice(0, max);
}

/**
 * Which tasks-dir files each descendant currently holds open for writing.
 * /proc is the source: no lsof dependency, and only the session's own handful of
 * descendants are scanned, never the whole process table.
 */
function openTaskFiles(dir, pids, fsImpl = fs) {
  const writers = new Map();   // absolute file path -> [pid, ...]
  for (const pid of pids) {
    let fds = [];
    try { fds = fsImpl.readdirSync(`/proc/${pid}/fd`); } catch { continue; }
    for (const fd of fds) {
      let target;
      try { target = fsImpl.readlinkSync(`/proc/${pid}/fd/${fd}`); } catch { continue; }
      if (!target.startsWith(dir + path.sep)) continue;
      if (!writers.has(target)) writers.set(target, []);
      if (!writers.get(target).includes(pid)) writers.get(target).push(pid);
    }
  }
  return writers;
}

/**
 * The task ids the transcript says were launched in the background. The launch's
 * tool result carries both the id and the output path; either names it.
 */
function extractBgIds(events) {
  const ids = new Set();
  const re = /background with ID:\s*([A-Za-z0-9_-]+)|tasks\/([A-Za-z0-9_-]+)\.output/g;
  for (const e of events || []) {
    const text = `${e.result || ''}\n${e.text || ''}`;
    let m;
    while ((m = re.exec(text)) !== null) ids.add(m[1] || m[2]);
  }
  return ids;
}

/**
 * A session's background work, summarized.
 *
 * @returns {{shells: Array<{id, command, forSeconds}>, agents: number}}
 */
function scanTasks(dir, procs, panePid, nowSec, fsImpl = fs, knownBgIds = null) {
  const empty = { shells: [], agents: 0 };
  if (!dir) return empty;
  let entries = [];
  try { entries = fsImpl.readdirSync(dir, { withFileTypes: true }); } catch { return empty; }
  const plan = scanPlan(dir, entries, procs, panePid, fsImpl, knownBgIds);
  const stats = new Map();
  for (const full of plan.stat) {
    try { stats.set(full, fsImpl.statSync(full)); } catch { /* gone: see scanResult */ }
  }
  return scanResult(plan, stats, procs, nowSec);
}

/**
 * What a scan of the tasks directory's [entries] stats, in their order, and what
 * each stat counts for. Shared by scanTasks and scanTasksOffLoop, so the two
 * answer the same for the same directory. Nothing here reads the disk: only the
 * fd lists of the session's own descendants, under /proc (openTaskFiles).
 */
function scanPlan(dir, entries, procs, panePid, fsImpl, knownBgIds) {
  const writers = openTaskFiles(dir, descendantsOf(procs, panePid), fsImpl);
  const plan = { stat: [], agents: [], shells: [] };
  for (const e of entries) {
    if (!e.name.endsWith('.output')) continue;
    const full = path.join(dir, e.name);
    if (e.isSymbolicLink()) {
      // A background agent: the link points at its transcript, which grows while
      // the agent works. Growth is the only liveness signal an agent leaves: its
      // stat follows the link.
      plan.agents.push(full);
      plan.stat.push(full);
      continue;
    }
    const id = e.name.replace(/\.output$/, '');
    // Not named as background by the transcript: this is the foreground call the
    // user is already watching (or predates the transcript window; err quiet).
    if (knownBgIds && !knownBgIds.has(id)) continue;
    const holders = writers.get(full) || [];
    if (!holders.length) continue;                    // finished: nobody holds it
    // Both the wrapper bash and the command it spawned hold the file. The
    // wrapper's argv names the whole task; a child names only its own binary
    // ("sleep 500" for a task that is really "sleep 500; echo done") — so the
    // wrapper wins when present.
    const pid = holders.find((h) => {
      const q = procs.get(h);
      return q && /shell-snapshots|eval '/.test(q.args);
    }) ?? holders[0];
    plan.shells.push({ id, full, pid });
    plan.stat.push(full);
  }
  return plan;
}

/** The summary from [plan] and its stats (`full path -> fs.Stats`; a path missing from [stats] could not be read). */
function scanResult(plan, stats, procs, nowSec) {
  let agents = 0;
  for (const full of plan.agents) {
    // No stat: the link's target is gone, and the agent is over.
    const st = stats.get(full);
    if (st && nowSec - Math.floor(st.mtimeMs / 1000) <= AGENT_FRESH_S) agents++;
  }
  const shells = plan.shells.map(({ id, full, pid }) => {
    const p = procs.get(pid);
    // Elapsed from the file's own birth, because ps etimes is garbage inside
    // this LXC (returned ~4.1e9 seconds — a time-namespace artifact).
    const st = stats.get(full);
    const started = st ? Math.floor((st.birthtimeMs || st.ctimeMs || 0) / 1000) : 0;
    return {
      id,
      command: cleanCommand(p ? p.args : ''),
      forSeconds: started > 0 ? Math.max(0, nowSec - started) : 0,
    };
  });
  shells.sort((a, b) => b.forSeconds - a.forSeconds);
  return { shells, agents };
}

/**
 * The off-loop scans' disk calls out at once, over every session: every stat and
 * every read of a tasks directory. The daemon's pool has sixteen threads
 * (UV_THREADPOOL_SIZE) and every off-loop read shares them: a disk that holds
 * each call in the kernel holds at most these four. (The directory reads were
 * outside the bound, and sixteen sessions on a disk that hangs could fill the
 * pool every other file read needs.)
 */
const SCAN_STATS_AT_ONCE = 4;
/**
 * The places ONE scan holds at most: half of them. A session whose stats hang
 * holds two, and every other session's scan still gets the other two (with one
 * scan out per session, the caller's rule). It takes two such sessions to hold
 * all four; their rows then read stale and no restart decides on them.
 */
const SCAN_STATS_PER_SCAN = SCAN_STATS_AT_ONCE / 2;
const statQueue = { out: 0, waiting: [] };

/** [call], one fs.promises call, inside that bound: a call that ends hands its place to the next one waiting. */
async function onScanPlace(call) {
  if (statQueue.out < SCAN_STATS_AT_ONCE) statQueue.out++;
  else await new Promise((ok) => statQueue.waiting.push(ok));
  try {
    return await call();
  } finally {
    const next = statQueue.waiting.shift();
    if (next) next(); else statQueue.out--;
  }
}

/**
 * scanTasks off the event loop: the directory read and every stat on libuv's
 * pool, at most SCAN_STATS_AT_ONCE calls out over every session and
 * SCAN_STATS_PER_SCAN for this scan. A long-running session keeps hundreds of
 * task files, and on a busy disk each synchronous stat waited in the kernel
 * with the loop: a daemon held 15.7 s under the session list. The descendants'
 * fd lists stay synchronous: /proc, never a disk.
 *
 * [entries]: the directory as the caller already read it (withFileTypes), so a
 * scan reads it once; read here, inside the bound, when absent. [prepare]:
 * `async (entries) => ({procs, nowSec, knownBgIds})`, what the caller reads only
 * once it has seen the listing (huginn-appd.js backgroundWork: the process table
 * and the transcript's background ids, only when a shell could be running); its
 * answer stands for those arguments. The answer is scanTasks' for the same
 * directory (scanPlan, scanResult).
 */
async function scanTasksOffLoop(dir, procs, panePid, nowSec, { entries = null, knownBgIds = null, prepare = null, fsImpl = fs } = {}) {
  const empty = { shells: [], agents: 0 };
  if (!dir) return empty;
  let list = entries;
  if (!list) {
    try { list = await onScanPlace(() => fsImpl.promises.readdir(dir, { withFileTypes: true })); } catch { return empty; }
  }
  if (prepare) ({ procs, nowSec, knownBgIds } = await prepare(list));
  const plan = scanPlan(dir, list, procs, panePid, fsImpl, knownBgIds);
  const stats = new Map();
  let next = 0;
  const worker = async () => {
    while (next < plan.stat.length) {
      const full = plan.stat[next++];
      try { stats.set(full, await onScanPlace(() => fsImpl.promises.stat(full))); } catch { /* gone: see scanResult */ }
    }
  };
  await Promise.all(Array.from({ length: Math.min(SCAN_STATS_PER_SCAN, plan.stat.length) }, worker));
  return scanResult(plan, stats, procs, nowSec);
}

// The off-loop scan also rides on scanTasks, for backgroundWork in
// huginn-appd.js: the tests that lift that function into a sandbox hand it this
// module's scanTasks, and a name of its own would be one they do not stub.
scanTasks.offLoop = scanTasksOffLoop;

module.exports = {
  taskDirFor, parsePs, descendantsOf, cleanCommand, openTaskFiles, scanTasks, scanTasksOffLoop, extractBgIds,
  AGENT_FRESH_S, SCAN_STATS_AT_ONCE, SCAN_STATS_PER_SCAN,
};
