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
//    a session over the cap is known by a count taken before anything is armed,
//    so it never arms watches only to close them again on every poll;
//  - two changes that no watch here reports are looked at on every read instead.
//    A write through a HARD LINK is told only to the directory of the name it
//    was made through, so a file with more than one link at the sweep is stat'd
//    on every read (normally none is); a link made AFTER the sweep is covered by
//    RECHECK_MS only. And a folder above the agents directory renamed away takes
//    the watched directories with it without a word, so the inodes of the agents
//    directory and of the session folder are taken before the arm and compared
//    on every read (two stats): another folder under the name, or none, drops it;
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

/** The run directories under the workflow roots [roots]. */
function runDirs(roots) {
  const runs = [];
  for (const root of roots) {
    let entries = [];
    try { entries = fs.readdirSync(root, { withFileTypes: true }); } catch { continue; }
    for (const e of entries) if (e.isDirectory()) runs.push(path.join(root, e.name));
  }
  return runs;
}

/** Which directory [p] is now (device and inode), or null when there is none. */
function folderId(p) {
  try {
    const st = fs.statSync(p);
    return `${st.dev}:${st.ino}`;
  } catch { return null; }
}

/** Lists and stats every agent file under [dir], arming the watches first. */
function sweep(dir, now) {
  const snap = {
    dir, files: [], agentBytes: 0, takenAt: now, usedAt: now,
    dirty: false, unwatched: false, watchers: [], missing: [], linked: [],
    // Taken BEFORE the arm: a folder replaced after this is a mismatch on the
    // next read; one replaced before it is the one the arm and the listing see.
    anchors: [dir, path.dirname(dir)].map((p) => ({ p, id: folderId(p) })),
  };
  const roots = workflowDirs(dir);
  // Counted before anything is armed: a session over the cap is listed on every
  // read anyway, and arming its watches only to close them again cost each poll
  // more than that plain listing.
  const want = 1 + roots.length + runDirs(roots).length;
  if (want > DIRS_MAX || openWatches + want > WATCH_MAX) unwatch(snap);
  arm(snap, dir);
  for (const root of roots) arm(snap, root);
  // Read again once the roots are armed: a run made since is an event on its root.
  for (const run of runDirs(roots)) arm(snap, run);
  for (const f of listAgentFiles(dir)) {
    let st;
    try { st = fs.statSync(f.file); } catch { continue; }
    const kept = { size: st.size, mtimeMs: st.mtimeMs, ino: st.ino };
    snap.files.push({ file: f.file, workflow: f.workflow, st: kept });
    snap.agentBytes += st.size;
    // Another name elsewhere: a write through it reaches no watch of ours.
    if (st.nlink > 1) snap.linked.push({ file: f.file, st: kept });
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
  // The agents directory and the session folder are still the ones swept: a
  // folder above them moved away takes their watches along, and says nothing.
  for (const a of snap.anchors) if (folderId(a.p) !== a.id) return false;
  // Files with a second name (hard links), looked at themselves. A link made
  // after the sweep is not known here: RECHECK_MS covers it.
  for (const { file, st } of snap.linked) {
    let cur;
    try { cur = fs.statSync(file); } catch { return false; }
    if (cur.size !== st.size || cur.mtimeMs !== st.mtimeMs || cur.ino !== st.ino) return false;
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
