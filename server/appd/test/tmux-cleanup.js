'use strict';

// ⚠ A TEST'S SCRATCH TMUX SERVERS DO NOT OUTLIVE ITS PROCESS, AND NEITHER DO
// THEIR SOCKET FILES. Every suite names its private tmux socket after its own
// pid (`huginn-<what>-${process.pid}`, handed to the daemon as
// HUGINN_APPD_TMUX_SOCKET or used with `tmux -L`), and stopping a server with
// kill-server leaves the socket file behind. Every full run of the suites added
// about thirty to the user's tmux directory; 3,201 had piled up by 2026-10-22.
//
// When this process exits, each socket named for ITS pid is stopped (a server a
// test forgot to stop included) and its file removed. Nothing else in the
// directory is touched: another process's sockets end in another pid, and the
// owner's own servers are not `huginn-*-<pid>`.
//
// node --test runs each file in its own process, so this sees only the current
// file's sockets. no-owner-contact.js requires it, so every daemon suite has it;
// tmux-cleanup.test.js holds the other suites that name a socket to it.

const fs = require('node:fs');
const path = require('node:path');
const { spawn, spawnSync } = require('node:child_process');

/** Where tmux keeps this user's sockets for `-L <name>`. */
function socketDir() {
  return path.join(process.env.TMUX_TMPDIR || '/tmp', `tmux-${process.getuid()}`);
}

/** The scratch sockets named for [pid]: `huginn-…-<pid>`, as full paths. */
function ownSockets(dir = socketDir(), pid = process.pid) {
  let names;
  try { names = fs.readdirSync(dir); } catch { return []; }
  const suffix = `-${pid}`;
  return names
    .filter((n) => n.startsWith('huginn-') && n.endsWith(suffix))
    .map((n) => path.join(dir, n));
}

// ⚠ A SERVER TOLD TO STOP CAN OUTLIVE ITS kill-server. tmux answers the client
// that sent kill-server at once, but ends the server only once every client of
// it has gone: a second client that is slow, starved or stopped keeps it
// running after the call returns, and with its socket file removed nothing,
// the watchdog included, can find it again. So cleanup() reads each server's
// pid in the kill-server call itself, as the watchdog does (kill-server only
// signals the server, so display-message after it still answers), then waits,
// at most 2 s as the watchdog does and without signalling anything, until each
// such pid is gone, a zombie (dead: reaping it is its parent's or init's work)
// or another process by its start time, and only then removes the socket
// files. A server still running after that is handed to the watchdog, when
// this process has one, as a record it only waits on and never signals; with
// no watchdog (a file that never handed a child over) it is left to end when
// its last client goes, as it was told to.

const WAIT_MS = 2000; // the watchdog's bound: 40 checks 0.05 s apart
const WAIT_GAP_MS = 10; // checked more often than there: this wait is on the file's own exit
const nap = new Int32Array(new SharedArrayBuffer(4)); // for Atomics.wait, a synchronous sleep

/** The watchdog endWithThisProcess() starts, once it has. */
let watchdog = null;

/** Whether [pid] is still the process that started at [start]: not gone, not a zombie, not a reused pid. */
function stillRuns(pid, start) {
  try {
    const f = fs.readFileSync(`/proc/${pid}/stat`, 'utf8').replace(/^.*\) /, '').split(' ');
    return f[0] !== 'Z' && f[0] !== 'X' && f[19] === start;
  } catch { return false; }
}

/** Stop every server on [pid]'s scratch sockets and remove the socket files. */
function cleanup(dir = socketDir(), pid = process.pid) {
  const env = { ...process.env };
  delete env.TMUX; // a suite run from inside tmux must not reach that server
  const socks = [];
  let stopping = [];
  for (const sock of ownSockets(dir, pid)) {
    try {
      if (!fs.lstatSync(sock).isSocket()) continue;
    } catch { continue; }
    socks.push(sock);
    const r = spawnSync('tmux', ['-S', sock, 'kill-server', ';', 'display-message', '-p', '#{pid}'],
      { stdio: ['ignore', 'pipe', 'ignore'], encoding: 'utf8', timeout: 3000, env });
    const line = String(r.stdout || '').split('\n')[0];
    const spid = /^\d+$/.test(line) ? Number(line) : 0;
    const start = spid > 1 ? startTime(spid) : null;
    if (start) stopping.push({ pid: spid, start });
  }
  const end = performance.now() + WAIT_MS;
  for (;;) {
    stopping = stopping.filter((s) => stillRuns(s.pid, s.start));
    if (stopping.length === 0 || performance.now() >= end) break;
    Atomics.wait(nap, 0, 0, WAIT_GAP_MS);
  }
  for (const s of stopping) {
    try { if (watchdog) watchdog.stdin.write(`${s.pid} ${s.start} wait\n`); } catch { /* the watchdog is gone */ }
  }
  for (const sock of socks) {
    try { fs.unlinkSync(sock); } catch { /* already gone */ }
  }
}

// 'exit' handlers must be synchronous, which spawnSync, Atomics.wait and
// unlinkSync are; a short write to the watchdog's pipe is made at once (Node
// tries a pipe write before it queues one), so the record is in the pipe
// before this process, and with it the pipe's write end, is gone.
process.on('exit', () => cleanup());

// ⚠ A FILE THAT IS KILLED RUNS NO 'exit' HANDLER AND NO after(). node --test
// applies --test-timeout to each FILE as well as to each test: a file whose
// tests together run past it is sent SIGTERM by the runner, and that ends the
// process on the spot. Its daemon (a plain child) and its tmux server (a daemon
// of its own) were left running with no parent, from routes-tmux-health under
// load. Nothing inside a process survives a SIGKILL either, so the cover is a
// watchdog OUTSIDE it: a shell holding the read end of a pipe that only this
// process writes to. The pipe closes when this process is gone, however it
// went; the watchdog then stops every child handed to endWithThisProcess()
// whose start time still matches (a reused pid is never hit) and the tmux
// servers on this pid's sockets, as cleanup() does at a normal exit. After a
// normal exit it finds nothing left to stop.

/** [pid]'s parent pid from /proc, or null. */
function parentOf(pid) {
  try {
    const m = /^PPid:\s*(\d+)/m.exec(fs.readFileSync(`/proc/${pid}/status`, 'utf8'));
    return m ? Number(m[1]) : null;
  } catch { return null; }
}

/** [pid]'s start time from /proc (clock ticks since boot), or null. */
function startTime(pid) {
  try {
    return fs.readFileSync(`/proc/${pid}/stat`, 'utf8').replace(/^.*\) /, '').split(' ')[19] || null;
  } catch { return null; }
}

// The watchdog runs as whoever runs the tests, which in the release gate is
// root, so it refuses anything it was not plainly handed: a pid that is not a
// whole number above 1 (a `kill -KILL -1` or `0` from root would reach every
// process or the whole group), a socket path that is a symlink (`[ -S ]`
// follows it, and `kill-server` would stop the server it points to, which can
// be the user's own), and a server that accepts and never answers (it would
// hold the watchdog, and every socket after it, for good): the same rules
// cleanup() keeps with lstat and its 3 s timeout.
//
// "Finished" means its work is done, not only begun. A SIGKILL marks a process
// to die, and a starved box can leave the killed child, or a tmux server told
// to stop, running for a CPU throttle period and more after the signal. So the
// watchdog waits, at most about 2 s, until each pid it killed, and each server
// it stopped (which reports its pid in the same tmux call), is gone, a zombie
// (dead: reaping it is its parent's or init's work) or another process by its
// start time. It never signals a pid it only waits for, and the wait uses shell
// builtins and sleep alone. kill-server comes first in that call (it only
// signals the server itself, so the pid is still printed), so it never hangs on
// the pid; and the pid is read through `sed q` under the same timeout because a
// tmux client hands its stdout to the server: a stopped server would hold a
// plain capture open, and the watchdog with it.
//
// A record that ends in `wait` is a server that cleanup() stopped and that
// outlived its wait there (see cleanup()): the watchdog never signals it, and
// waits for it with the same checks as for a pid it killed.
const WATCHDOG = [
  'dir=$1; self=$2; kids=""; waits=""; ended=""',
  'while read -r pid start how; do',
  '  if [ "$how" = wait ]; then waits="$waits $pid:$start"; else kids="$kids $pid:$start"; fi',
  'done',
  'for k in $kids; do',
  '  pid=${k%%:*}; start=${k#*:}',
  '  case $pid in ""|*[!0-9]*) continue;; esac',
  '  [ "$pid" -gt 1 ] || continue',
  '  now=$(sed "s/^.*) //" "/proc/$pid/stat" 2>/dev/null | cut -d" " -f20)',
  '  [ -n "$now" ] && [ "$now" = "$start" ] && kill -KILL "$pid" 2>/dev/null && ended="$ended $k"',
  'done',
  'for k in $waits; do',
  '  case ${k%%:*} in ""|*[!0-9]*) continue;; esac',
  '  [ "${k%%:*}" -gt 1 ] && ended="$ended $k"',
  'done',
  'for s in "$dir"/huginn-*-"$self"; do',
  '  [ -S "$s" ] && [ ! -L "$s" ] || continue',
  '  if command -v timeout >/dev/null 2>&1; then',
  '    spid=$(timeout -s KILL 3 tmux -S "$s" kill-server ";" display-message -p "#{pid}" 2>/dev/null | timeout -s KILL 3 sed q)',
  '  else spid=$(tmux -S "$s" kill-server ";" display-message -p "#{pid}" 2>/dev/null | sed q); fi',
  '  rm -f "$s"',
  '  case $spid in ""|*[!0-9]*) continue;; esac',
  '  now=$(sed "s/^.*) //" "/proc/$spid/stat" 2>/dev/null | cut -d" " -f20)',
  '  [ -n "$now" ] && ended="$ended $spid:$now"',
  'done',
  'n=0',
  'while [ -n "$ended" ] && [ "$n" -lt 40 ]; do',
  '  left=""',
  '  for k in $ended; do',
  '    line=""; { read -r line < "/proc/${k%%:*}/stat"; } 2>/dev/null',
  '    set -- ${line##*) }',
  '    [ "$#" -ge 20 ] && [ "$1" != Z ] && [ "$1" != X ] && [ "${20}" = "${k#*:}" ] && left="$left $k"',
  '  done',
  '  ended=$left; n=$((n+1))',
  '  [ -z "$ended" ] || sleep 0.05 2>/dev/null',
  'done',
].join('\n');

/**
 * Stop [child] when this process ends, however it ends — a file timeout, a
 * kill, or an exit that skipped after() — and with it the tmux servers on this
 * pid's scratch sockets. Call it right after spawning a daemon.
 */
function endWithThisProcess(child) {
  // Only this process's own children: a pid handed in that is anything else
  // (the test runner's, a reused one) is never registered.
  const own = child && Number.isInteger(child.pid) && child.pid > 1 && parentOf(child.pid) === process.pid;
  const start = own ? startTime(child.pid) : null;
  if (!start) return;
  if (!watchdog) {
    const env = { ...process.env };
    delete env.TMUX;
    watchdog = spawn('/bin/sh', ['-c', WATCHDOG, 'tmux-watchdog', socketDir(), String(process.pid)],
      { stdio: ['pipe', 'ignore', 'ignore'], detached: true, env });
    watchdog.on('error', () => { /* no watchdog: the 'exit' cleanup still runs */ });
    watchdog.stdin.on('error', () => { /* the watchdog is gone */ });
    watchdog.unref();
    watchdog.stdin.unref();
  }
  watchdog.stdin.write(`${child.pid} ${start}\n`);
}

module.exports = { socketDir, ownSockets, cleanup, endWithThisProcess };
