'use strict';
/**
 * Event-loop lag logger: when the daemon's loop was held past a threshold, ONE
 * line says for how long and what was in flight.
 *
 * Why it exists (Train F, 2026-12-05): the daemon stopped answering ALL
 * requests for 10 to 40 s at a time, dozens of times a day, and nothing in the
 * journal said what held it. A 100 ms timer measures its own drift: a tick that
 * arrives late by more than `thresholdMs` means synchronous work held the loop
 * for about that long, and the check that notices runs on the first turn after
 * the stretch, so a stretch is said once, not per tick.
 *
 * What was in flight: periodic jobs and routes mark themselves with `begin(name)`
 * (a cheap Map insert; the returned `done()` deletes it). The line names the
 * jobs that ENDED since the previous tick, i.e. that ran across the stretch,
 * first, then the jobs still running when the stretch is noticed: a sync job
 * finishes before the late tick can run, so "still running" alone would never
 * name it, and an open stream must not push it into "and N more". A stream or
 * a long-poll ends its mark once it only waits (the daemon's routeIdle).
 *
 * Costs: one unref()'d 100 ms interval (it never holds shutdown) and O(1) work
 * per tick unless a stretch is found. A job that ends with the timer off is not
 * kept, and the "ended since the last tick" list is capped.
 */

const { performance } = require('node:perf_hooks');

const DEFAULT_THRESHOLD_MS = 1000;
const DEFAULT_INTERVAL_MS = 100;
/** Ended jobs kept between two ticks; a burst past this keeps the newest. */
const ENDED_MAX = 256;
/** Jobs named on one line; the rest are counted. */
const NAMED_MAX = 8;

function createLoopLag({
  thresholdMs = DEFAULT_THRESHOLD_MS,
  intervalMs = DEFAULT_INTERVAL_MS,
  log = () => { },
  now = () => performance.now(),
  wallNow = () => Date.now(),
} = {}) {
  const live = new Map();      // id -> { name, at }
  let ended = [];              // { name, at, end }: ended since the previous tick
  let seq = 0;
  let last = null;             // monotonic time of the previous check
  let lastWall = 0;            // its wall time (jobs carry wall times)
  let timer = null;

  /** Marks a job in flight; the returned function ends it (a second call is a no-op). */
  function begin(name) {
    const id = ++seq;
    const rec = { name: String(name), at: wallNow() };
    live.set(id, rec);
    let open = true;
    return function done() {
      if (!open) return;
      open = false;
      live.delete(id);
      if (last === null) return;   // not checking (never started, or stopped): keep nothing
      ended.push({ name: rec.name, at: rec.at, end: wallNow() });
      if (ended.length > ENDED_MAX) ended = ended.slice(ended.length - ENDED_MAX);
    };
  }

  /** Runs async `fn` marked as `name` for its whole span. */
  async function run(name, fn) {
    const done = begin(name);
    try { return await fn(); } finally { done(); }
  }

  function describe(wallEnd, dueWall) {
    // ENDED FIRST, then the running ones; longest first within each. A job that
    // ended during the stretch ran across it: a sync stretch ends before the late
    // tick runs, so that is where the cause is. A job still running may be one
    // that only waits (a stream the daemon failed to unmark, a slow child), and
    // nine of those listed longest-first once hid the cause in "and N more".
    // A job that ended before the tick was even due did not hold it.
    const done = ended.filter((r) => r.end >= dueWall)
      .map((r) => ({ name: r.name, ms: r.end - r.at, running: false }))
      .sort((a, b) => b.ms - a.ms);
    const running = [...live.values()]
      .map((r) => ({ name: r.name, ms: wallEnd - r.at, running: true }))
      .sort((a, b) => b.ms - a.ms);
    const rows = done.concat(running);
    const named = rows.slice(0, NAMED_MAX)
      .map((r) => `${r.name} (${(r.ms / 1000).toFixed(1)} s${r.running ? ', running' : ''})`);
    const more = rows.length - named.length;
    return named.length ? named.join(', ') + (more > 0 ? `, and ${more} more` : '') : 'nothing marked';
  }

  /**
   * One look: returns `{heldMs, jobs}` and logs one line when the time since
   * the previous look overran the interval by `thresholdMs` or more; else null.
   */
  function check() {
    const t = now();
    const w = wallNow();
    const prev = last;
    const dueWall = lastWall + intervalMs;
    last = t;
    lastWall = w;
    if (prev === null) { ended = []; return null; }
    const heldMs = Math.round(t - prev - intervalMs);
    if (heldMs < thresholdMs) { if (ended.length) ended = []; return null; }
    const jobs = describe(w, dueWall);
    ended = [];
    log(`loop: held ${heldMs} ms; in flight: ${jobs}`);
    return { heldMs, jobs };
  }

  function start() {
    if (timer) return;
    last = now();
    lastWall = wallNow();
    timer = setInterval(check, intervalMs);
    timer.unref();
  }

  function stop() {
    if (timer) clearInterval(timer);
    timer = null;
    last = null;
    ended = [];
  }

  return {
    start, stop, begin, run, check,
    inFlight: () => [...live.values()].map((r) => r.name),
    endedCount: () => ended.length,
    timer: () => timer,
  };
}

module.exports = { createLoopLag, DEFAULT_THRESHOLD_MS, DEFAULT_INTERVAL_MS };
