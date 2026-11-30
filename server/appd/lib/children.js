'use strict';
// The daemon's long-running children — the weekly ccusage, the storage-cleanup
// CLI, the `claude -p` runs of chats and Rounds, the polish and keep-awake calls
// — each started as the leader of a PROCESS GROUP of its own, so that a timeout,
// a stop or the daemon's own shutdown ends the whole job and not only its first
// process (#43).
//
// ⚠ ONE PID IS NOT THE JOB. execFile's timeout and child.kill() signal the
// direct child. ccusage is a chain — flock, nice, ionice, a node wrapper and the
// native binary it starts — and killing flock left the rest reparented to PID 1,
// still holding the host lock and 3-4 GB each, while the next tick started
// another (2026-11-29: eight at once, 19 GB, and the OOM kill that ended every
// session). `detached: true` makes the child the leader of a new session and
// process group (setsid); what it forks inherits the group, so kill(-pgid)
// reaches all of it. NOT unref'd: the daemon still reads its pipes and its exit.
//
// ⚠ AND THE DAEMON IS NOT ALWAYS THERE TO DO IT. The unit runs KillMode=process
// (tmux sessions must survive a restart), so systemd stops only the daemon; and a
// daemon that is SIGKILLed — the OOM killer, a stop timeout — runs no handler at
// all. So the live set is also written to a file in the data dir on every change,
// and the next start (reapPrevious) ends each recorded group whose LEADER is
// still the same process: the same pid, the same /proc start time, the same boot.
// A pid that now belongs to something else is never signalled.
//
// A stop is SIGTERM to the group, then SIGKILL once GRACE_MS has passed with any
// member left: the grace lets Claude Code end its own tools and flush its
// transcript, and a member that ignores SIGTERM cannot keep the job alive.

const fs = require('node:fs');
const path = require('node:path');
const { spawn: spawnChild } = require('node:child_process');

/** SIGTERM → SIGKILL. */
const GRACE_MS = 5000;
const POLL_MS = 100;
const FILE_VERSION = 1;

/** /proc/<pid>/stat's fields after the comm field (which may hold spaces and parentheses), or null. */
function statFields(pid) {
  let s;
  try { s = fs.readFileSync(`/proc/${pid}/stat`, 'utf8'); } catch { return null; }
  const close = s.lastIndexOf(')');
  return close < 0 ? null : s.slice(close + 2).split(' ');
}

/** Field 22, the start time in clock ticks since boot — what tells a process from a reuse of its pid. */
function procStart(pid) {
  const f = statFields(pid);
  return f && f[19] != null ? String(f[19]) : null;
}

/** Field 5, the process group. */
function procGroup(pid) {
  const f = statFields(pid);
  return f ? Number(f[2]) : null;
}

function bootId() {
  try { return fs.readFileSync('/proc/sys/kernel/random/boot_id', 'utf8').trim(); } catch { return ''; }
}

/**
 * Sends [sig] to process group [pgid]; true while the group exists (EPERM
 * included: it exists). ⚠ ONLY A REAL GROUP: kill(0) is OUR group and kill(-1)
 * is every process this account may signal, so 0, 1 and anything that is not a
 * positive integer are refused before process.kill is reached.
 */
function signalGroup(pgid, sig) {
  if (!Number.isInteger(pgid) || pgid <= 1) return false;
  try { process.kill(-pgid, sig); return true; } catch (e) { return e.code === 'EPERM'; }
}

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

/**
 * One daemon's set of jobs. [file]: where the live set is recorded (null: in
 * memory only). [log]: one line per stop that matters.
 */
function create({ file = null, log = () => { }, graceMs = GRACE_MS, pollMs = POLL_MS } = {}) {
  /** pid → {pid, procStart, boot, what, startedAt, child, reapOnExit, exited, stopping, stopped} */
  const live = new Map();
  const self = { pid: process.pid, procStart: procStart(process.pid) };
  const ownGroup = procGroup(process.pid);
  const boot = bootId();
  let closing = false;
  let lastWriteError = '';

  function snapshot() {
    return [...live.values()].map((r) => ({ pid: r.pid, procStart: r.procStart, boot: r.boot, what: r.what, startedAt: r.startedAt }));
  }

  /** The set to disk: tmp + rename, owner-only; no jobs, no file. Never throws. */
  function save() {
    if (!file) return;
    try {
      const children = snapshot();
      if (!children.length) {
        try { fs.unlinkSync(file); } catch (e) { if (e.code !== 'ENOENT') throw e; }
      } else {
        fs.mkdirSync(path.dirname(file), { recursive: true });
        const tmp = `${file}.tmp`;
        fs.writeFileSync(tmp, JSON.stringify({ v: FILE_VERSION, daemon: self, children }), { mode: 0o600 });
        fs.renameSync(tmp, file);
      }
      lastWriteError = '';
    } catch (e) {
      // Once per distinct failure: a full disk must not turn every chat run into a log line.
      if (e.message !== lastWriteError) log(`children: could not record the running jobs in ${file}: ${e.message}`);
      lastWriteError = e.message;
    }
  }

  /** Drops the record once the job is over: its leader gone, and no stop still waiting on its group. */
  function settle(rec) {
    if (rec.child && !rec.exited) return;
    if (rec.stopping && !rec.stopped) return;
    if (live.get(rec.pid) !== rec) return;
    live.delete(rec.pid);
    save();
  }

  function stopGroup(rec) {
    if (rec.stopping) return rec.stopping;
    rec.stopping = (async () => {
      if (!signalGroup(rec.pid, 'SIGTERM')) return;
      const deadline = Date.now() + graceMs;
      while (signalGroup(rec.pid, 0) && Date.now() < deadline) await sleep(pollMs);
      if (!signalGroup(rec.pid, 0)) return;
      log(`children: ${rec.what} (pid ${rec.pid}) outlived SIGTERM by ${graceMs} ms: SIGKILL to its process group`);
      signalGroup(rec.pid, 'SIGKILL');
      const end = Date.now() + 1000;
      while (signalGroup(rec.pid, 0) && Date.now() < end) await sleep(pollMs);
    })().finally(() => { rec.stopped = true; settle(rec); });
    return rec.stopping;
  }

  function onExit(rec) {
    rec.exited = true;
    // The leader is gone. Whatever is still in its group belongs to a job that is
    // over — unless this job's leftovers are not ours to judge (a chat run).
    if (!rec.stopping && rec.reapOnExit && signalGroup(rec.pid, 0)) {
      log(`children: ${rec.what} (pid ${rec.pid}) exited and left processes in its group: stopping them`);
      stopGroup(rec);
    }
    settle(rec);
  }

  /**
   * child_process.spawn, as the leader of a new process group, recorded until
   * its job is over. opts.what names it in the record and the log;
   * opts.reapOnExit (default true) stops what the leader leaves in its group when
   * it exits.
   */
  function spawn(cmd, args = [], opts = {}) {
    const { what = path.basename(String(cmd)), reapOnExit = true, env, cwd, stdio } = opts;
    // Only the options a job uses are passed on — never a caller's whole object —
    // and never a shell: the argv reaches the program exactly as given.
    const child = spawnChild(cmd, args, { env, cwd, stdio, detached: true, shell: false });
    if (!child.pid) return child; // never started: its 'error' says why, and there is nothing to record
    const rec = {
      pid: child.pid, procStart: procStart(child.pid), boot, what: String(what).slice(0, 120), startedAt: Date.now(),
      child, reapOnExit, exited: false, stopping: null, stopped: false,
    };
    live.set(rec.pid, rec);
    save();
    child.once('exit', () => onExit(rec));
    return child;
  }

  /** Ends a job's whole group (SIGTERM, then SIGKILL after the grace). Resolves when it is done. */
  function stop(childOrPid, reason = 'stopped') {
    const pid = typeof childOrPid === 'number' ? childOrPid : childOrPid && childOrPid.pid;
    const rec = live.get(pid);
    if (!rec) return Promise.resolve();
    if (!rec.stopping && signalGroup(rec.pid, 0)) log(`children: stopping ${rec.what} (pid ${rec.pid}) and its process group: ${reason}`);
    return stopGroup(rec);
  }

  /**
   * execFile's contract — {err, stdout, stderr}, err.code the exit code (or the
   * spawn's errno string), err.killed when the timeout or maxBuffer ended it,
   * err.signal — with the timeout and the overflow ending the whole group.
   * [input] goes on stdin; without it stdin stays an open pipe, as execFile's does.
   */
  function exec(cmd, args = [], opts = {}) {
    const { what, timeout = 0, maxBuffer = 1024 * 1024, input = null, env, cwd, reapOnExit = true } = opts;
    return new Promise((resolve) => {
      let child;
      try {
        child = spawn(cmd, args, { what, env, cwd, reapOnExit, stdio: ['pipe', 'pipe', 'pipe'] });
      } catch (e) {
        resolve({ err: e, stdout: '', stderr: '' });
        return;
      }
      const out = []; const errOut = []; let outLen = 0; let errLen = 0;
      let killedBy = null; let overflowed = ''; let spawnError = null;
      const end = (why) => {
        if (killedBy) return;
        killedBy = why;
        stop(child, why === 'timeout' ? `timed out after ${timeout} ms` : `${overflowed} passed ${maxBuffer} bytes`);
      };
      const timer = timeout > 0 ? setTimeout(() => end('timeout'), timeout) : null;
      // Optional: a spawn that hit EMFILE never got its pipes.
      child.stdout?.on('data', (b) => {
        outLen += b.length;
        if (outLen > maxBuffer) { overflowed = overflowed || 'stdout'; end('maxBuffer'); } else out.push(b);
      });
      child.stderr?.on('data', (b) => {
        errLen += b.length;
        if (errLen > maxBuffer) { overflowed = overflowed || 'stderr'; end('maxBuffer'); } else errOut.push(b);
      });
      child.on('error', (e) => { if (!spawnError) spawnError = e; });
      child.stdin?.on('error', () => { /* EPIPE: the exit below is the verdict */ });
      child.on('close', (code, signal) => {
        if (timer) clearTimeout(timer);
        const stdout = Buffer.concat(out).toString('utf8');
        const stderr = Buffer.concat(errOut).toString('utf8');
        if (spawnError && !child.pid) { resolve({ err: spawnError, stdout, stderr }); return; }
        let err = null;
        if (killedBy === 'maxBuffer') {
          err = new RangeError(`${overflowed} maxBuffer length exceeded`);
          err.code = 'ERR_CHILD_PROCESS_STDIO_MAXBUFFER';
          err.killed = true;
          err.signal = signal;
        } else if (code !== 0 || signal || killedBy) {
          const line = [cmd, ...args].join(' ');
          err = new Error(`Command failed: ${line}${stderr ? `\n${stderr}` : ''}`);
          err.code = code;
          err.killed = killedBy !== null;
          err.signal = signal;
          err.cmd = line;
        }
        resolve({ err, stdout, stderr });
      });
      if (input != null && child.stdin) child.stdin.end(input);
    });
  }

  /** Every job, at once (the daemon's SIGTERM/SIGINT): resolves when all are gone or SIGKILLed. */
  function stopAll(reason = 'shutdown') {
    closing = true;
    const recs = [...live.values()];
    if (recs.length) log(`children: stopping ${recs.length} job(s) (${reason}): ${recs.map((r) => `${r.what} pid ${r.pid}`).join(', ')}`);
    return Promise.all(recs.map((r) => stopGroup(r))).then(() => undefined);
  }

  /** The exit handler's last resort: SIGKILL to every recorded group still there, synchronously. → how many. */
  function killAllSync() {
    closing = true;
    let n = 0;
    for (const r of live.values()) {
      if (signalGroup(r.pid, 0) && signalGroup(r.pid, 'SIGKILL')) n += 1;
    }
    return n;
  }

  /** A record from the file, as a group this daemon may stop — or null when it names anything else. */
  function verified(c) {
    if (!c || typeof c !== 'object') return null;
    const pid = Number(c.pid);
    if (!Number.isInteger(pid) || pid <= 1) return null;
    // Never this process, its own group, or its parent, whatever the file says.
    if (pid === process.pid || pid === ownGroup || pid === process.ppid) return null;
    if (c.procStart == null || c.procStart === '') return null;
    if (c.boot && boot && c.boot !== boot) return null;
    if (procStart(pid) !== String(c.procStart)) return null;
    // Still the leader of the group it was started as.
    if (procGroup(pid) !== pid) return null;
    return {
      pid, procStart: String(c.procStart), boot: c.boot || boot, what: String(c.what || 'job').slice(0, 120),
      startedAt: Number(c.startedAt) || 0, child: null, reapOnExit: true, exited: true, stopping: null, stopped: false,
    };
  }

  /**
   * At start: the jobs a previous run of this daemon recorded and never ended
   * (it was SIGKILLed). Each one whose leader is still the same process is
   * stopped; every other record is dropped. A file a RUNNING daemon owns (two
   * daemons, one data dir) is left alone. → {stopped, skipped}, when done.
   */
  function reapPrevious() {
    if (!file) return Promise.resolve({ stopped: 0, skipped: 0 });
    let prev;
    try {
      prev = JSON.parse(fs.readFileSync(file, 'utf8'));
    } catch (e) {
      if (e.code !== 'ENOENT') {
        log(`children: ${file} could not be read (${e.message}): treated as empty`);
        save();
      }
      return Promise.resolve({ stopped: 0, skipped: 0 });
    }
    const listed = prev && Array.isArray(prev.children) ? prev.children : [];
    const owner = prev && prev.daemon;
    const ownerPid = owner ? Number(owner.pid) : NaN;
    if (Number.isInteger(ownerPid) && ownerPid > 1 && ownerPid !== process.pid
        && owner.procStart != null && procStart(ownerPid) === String(owner.procStart)) {
      log(`children: ${file} belongs to huginn-appd pid ${ownerPid}, which is still running: its ${listed.length} job(s) are left alone`);
      return Promise.resolve({ stopped: 0, skipped: listed.length });
    }
    const adopted = [];
    let skipped = 0;
    for (const c of listed) {
      const rec = verified(c);
      if (rec && !live.has(rec.pid)) adopted.push(rec); else skipped += 1;
    }
    for (const r of adopted) live.set(r.pid, r);
    save();
    if (adopted.length) {
      log(`children: the previous run left ${adopted.length} job(s) running: ${adopted.map((r) => `${r.what} pid ${r.pid}`).join(', ')} — stopping them`);
    }
    if (skipped) log(`children: ${skipped} record(s) from the previous run no longer name the process that wrote them: dropped, nothing signalled`);
    return Promise.all(adopted.map((r) => stopGroup(r))).then(() => ({ stopped: adopted.length, skipped }));
  }

  return {
    spawn, exec, stop, stopAll, killAllSync, reapPrevious,
    list: snapshot,
    get size() { return live.size; },
    /** True once stopAll or killAllSync ran: the daemon is on its way out. */
    get closing() { return closing; },
  };
}

module.exports = { create, signalGroup, procStart, procGroup, bootId, GRACE_MS };
