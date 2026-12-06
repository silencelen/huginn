'use strict';
// A session's agent files, listed and sized once and then KEPT for as long as
// the kernel says nothing in their directories has changed.
//
// WHY. A cursored /graph poll asks "has anything grown since this cursor?", and
// the cursor's second number is the bytes of every agent transcript. On the
// session it was measured on that is 2,823 files, and answering by stat'ing each
// of them (twice: once to walk, once to build the wire) cost 323-479 ms for a
// 134-byte "unchanged", with the daemon held for all of it.
//
// WHY A WATCH AND NOT MTIMES. An append changes the FILE's size and mtime and
// nothing about its directory, so a listing kept by the directory's mtime cannot
// see it. "Stat only the agents still running" is not complete either: a
// finished agent's file grows again when it is resumed (a message sent to an
// agent continues its transcript), and an hour-old mtime says nothing about when
// that will be. What does see every append, whoever makes it, is the kernel: a
// watch on a directory (inotify on Linux) reports a write to any file in it. So
// every directory that holds agent files is watched, and the two workflow roots
// (whose entries are runs), and the kept snapshot is trusted only while none of
// them has reported anything since it was taken.
//
// COMPLETE BY CONSTRUCTION:
//  - the watches are armed BEFORE the listing they guard: a change after the arm
//    is an event, a change before it is in the listing;
//  - ANY event (a write, a create, a delete, a rename, a utimes, the directory
//    itself going) drops the snapshot, and the next reader lists and stats again;
//  - a reader first lets the loop deliver what the kernel has already queued
//    (`settle`), so a write that finished before the request is never missed;
//  - a directory that is not there cannot be watched, so it is stat'd on every
//    read instead (three at most), and its appearance drops the snapshot;
//  - with no watch to be had (a limit reached, a filesystem without them) nothing
//    is kept: every read lists and stats, which is what every read did before;
//  - and no snapshot is trusted for longer than RECHECK_MS whatever the watches
//    say: the kernel drops events when its queue overflows, and libuv drops the
//    overflow notice without a word.
//
// What is kept per file is its size, mtime and inode: the walkers resume a file
// by size and tell a replaced file by its inode (sessiongraph agentEntry).

const fs = require('node:fs');
const path = require('node:path');
const { listAgentFiles, workflowDirs } = require('./agents');

/** Sessions kept watched: the graph cache's own size (sessiongraph CACHE_MAX). */
const SNAP_MAX = 24;
/** A snapshot nobody has read for this long lets its watches go. */
const IDLE_MS = 10 * 60_000;
/** The longest a snapshot is trusted on the watches' word alone. */
const RECHECK_MS = 60_000;
/** Directories one session may watch; a session with more is listed on every read. */
const DIRS_MAX = 256;
/** Watches this process holds at most, across every session. */
const WATCH_MAX = 2048;

/** agents dir -> snapshot. Plain Map, LRU by insertion. */
const snaps = new Map();
let openWatches = 0;

/**
 * Two turns of the event loop. An event the kernel queued before this call is
 * delivered by then: from inside an I/O callback, which is where a request
 * handler runs, ONE turn is not enough (measured: the second turn delivers it).
 */
function settle() {
  return new Promise((resolve) => setImmediate(() => setImmediate(resolve)));
}

function closeWatches(snap) {
  for (const w of snap.watchers) { try { w.close(); } catch { /* already closed */ } }
  openWatches -= snap.watchers.length;
  snap.watchers = [];
}

/** Something changed: the snapshot is no longer the truth, and needs no more news. */
function drop(snap) {
  snap.dirty = true;
  closeWatches(snap);
}

/** No watching for this snapshot: it is read once and then listed again. */
function unwatch(snap) {
  closeWatches(snap);
  snap.unwatched = true;
}

/** Watches [dir] for [snap]; a directory that is not there is noted instead. */
function arm(snap, dir) {
  if (snap.unwatched) return;
  if (snap.watchers.length >= DIRS_MAX || openWatches >= WATCH_MAX) { unwatch(snap); return; }
  let w;
  try {
    w = fs.watch(dir, { persistent: false }, () => drop(snap));
  } catch (e) {
    if (e && (e.code === 'ENOENT' || e.code === 'ENOTDIR')) { snap.missing.push(dir); return; }
    unwatch(snap);
    return;
  }
  w.on('error', () => drop(snap));
  snap.watchers.push(w);
  openWatches++;
}

/** Lists and stats every agent file under [dir], arming the watches first. */
function sweep(dir, now) {
  const snap = {
    dir, files: [], agentBytes: 0, takenAt: now, usedAt: now,
    dirty: false, unwatched: false, watchers: [], missing: [],
  };
  const roots = workflowDirs(dir);
  arm(snap, dir);
  for (const root of roots) arm(snap, root);
  for (const root of roots) {
    let runs = [];
    try { runs = fs.readdirSync(root, { withFileTypes: true }); } catch { continue; }
    for (const e of runs) if (e.isDirectory()) arm(snap, path.join(root, e.name));
  }
  for (const f of listAgentFiles(dir)) {
    let st;
    try { st = fs.statSync(f.file); } catch { continue; }
    snap.files.push({ file: f.file, workflow: f.workflow, st: { size: st.size, mtimeMs: st.mtimeMs, ino: st.ino } });
    snap.agentBytes += st.size;
  }
  return snap;
}

/** Whether [snap] may still be answered from without looking at the files. */
function trusted(snap, now) {
  if (snap.dirty || snap.unwatched) return false;
  if (now < snap.takenAt || now - snap.takenAt > RECHECK_MS) return false;
  for (const d of snap.missing) {
    try { fs.statSync(d); return false; } catch { /* still not there */ }
  }
  return true;
}

function keep(dir, snap) {
  snaps.delete(dir);
  snaps.set(dir, snap);
  while (snaps.size > SNAP_MAX) {
    const [oldest, gone] = snaps.entries().next().value;
    closeWatches(gone);
    snaps.delete(oldest);
  }
}

function expire(now) {
  for (const [dir, snap] of snaps) {
    if (now - snap.usedAt > IDLE_MS) { closeWatches(snap); snaps.delete(dir); }
  }
}

/**
 * The agent files under [dir] (a session's `subagents`), each with its size,
 * mtime and inode, and their total bytes: the kept snapshot when nothing has
 * changed since it was taken, a fresh listing otherwise.
 *
 * `{ files: [{file, workflow, st}], agentBytes }`. Treat it as read-only: it is
 * shared with every caller until something changes.
 *
 * [wait] false skips the settle: for a walk, which answers with the cursor of
 * what it walked, so a write whose news was still queued is simply the next
 * poll's (and that poll, a verdict, waits). Only an "unchanged" verdict must
 * never miss a write that finished before the request.
 */
async function agentSnapshot(dir, { now = Date.now(), wait = true } = {}) {
  // Only a snapshot that may be KEPT needs its watches' news delivered first.
  // One that will be taken again anyway reads the files themselves, and one
  // with no watches (its directories not there yet) has no news to wait for:
  // neither pays the two turns, which on a busy loop wait behind other walks'
  // steps (a project dashboard walking a cold member beside a small one).
  const before = snaps.get(dir);
  if (wait && before && !before.dirty && before.watchers.length) await settle();
  expire(now);
  const kept = snaps.get(dir);
  if (kept && trusted(kept, now)) {
    kept.usedAt = now;
    keep(dir, kept);
    return kept;
  }
  if (kept) closeWatches(kept);
  const snap = sweep(dir, now);
  keep(dir, snap);
  return snap;
}

/** Forgets every snapshot and lets every watch go (tests; a reset of the graph cache). */
function resetAgentDirs() {
  for (const snap of snaps.values()) closeWatches(snap);
  snaps.clear();
}

/** How many watches are open now (tests). */
function openWatchCount() { return openWatches; }

module.exports = { agentSnapshot, resetAgentDirs, openWatchCount, RECHECK_MS, SNAP_MAX, DIRS_MAX, WATCH_MAX };
