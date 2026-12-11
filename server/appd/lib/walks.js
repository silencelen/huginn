'use strict';
/**
 * The request-path folder walks, off the event loop (Train L, L3).
 *
 * Three routes used to walk folders and files synchronously on the daemon's main
 * thread: the create dialog's folder picker (GET /v1/sessions/recent-dirs: a stat of
 * every candidate folder and a read of every archive record), the archive list
 * (GET /v1/archive: a read of every record and a transcript lookup per row) and the
 * session list (a stat of active-sessions.json, and a read when it changed). On a disk
 * that waits, each call waited with the loop: a route held every other request for
 * about its number of calls times the disk's delay.
 *
 * Two rules here, the ones Train K's tasks scans keep (lib/tasks.js):
 * - onPlace: every disk call of every walk (the directory reads too) goes to libuv's
 *   pool inside ONE bound, WALK_CALLS_AT_ONCE out at once over all walks. A disk that
 *   holds each call in the kernel holds at most these threads of the pool's sixteen;
 *   the tasks scans' places and every other file read keep theirs.
 * - walker: one walk of a kind out at a time, set aside past `stuckMs` (Train J's 5 s,
 *   lib/statefile RETRY_AFTER_MS, counted from the walk's start). A walk set aside is
 *   said once, holds no asker any more, and no other walk of that kind starts until it
 *   returns: a disk that hangs keeps one walk's calls, never one per ask.
 */

/**
 * The walks' disk calls out at once, over every walk. Each walk awaits its calls one at
 * a time, so two walks side by side take one place each and a third waits.
 */
const WALK_CALLS_AT_ONCE = 2;
const placeQueue = { out: 0, waiting: [] };

/** [call], one fs.promises call, inside the walks' bound: a call that ends hands its place to the next one waiting. */
async function onPlace(call) {
  if (placeQueue.out < WALK_CALLS_AT_ONCE) placeQueue.out++;
  else await new Promise((ok) => placeQueue.waiting.push(ok));
  try {
    return await call();
  } finally {
    const next = placeQueue.waiting.shift();
    if (next) next(); else placeQueue.out--;
  }
}

/**
 * One kind of walk, `walk()` (async: its answer), one at a time and set aside past
 * `stuckMs`. `ask()` answers `{ value, stale }`:
 * - an ask while a walk is out joins it; [fresh]: only a walk begun after the ask
 *   answers (it waits for the one out, then the next one starts), so an answer never
 *   predates the ask, as the synchronous walk it replaces never did;
 * - a walk out longer than `stuckMs` answers its askers with the last result a walk
 *   gave, `stale: true` (none yet: `value` undefined), at once for every later ask
 *   while it is out; a walk that throws answers the same way, said once until a walk
 *   returns;
 * - [wait]: an answer that must be read, never the last one: no set-aside, it waits
 *   however long the walk takes (a walk that throws still answers stale).
 */
function walker(label, walk, { stuckMs, log = () => { } }) {
  const w = { out: null, last: undefined, seq: 0, failed: false };
  function start() {
    const run = { seq: ++w.seq, stuck: false, promise: null, stalled: null, timer: null };
    run.stalled = new Promise((ok) => {
      run.timer = setTimeout(() => {
        run.stuck = true;
        log(`${label}: the walk has not returned in ${stuckMs / 1000} s (a disk that hangs?); it answers its last result, marked stale, and no other walk of it starts until it returns`);
        ok();
      }, stuckMs);
    });
    if (run.timer.unref) run.timer.unref();
    run.promise = Promise.resolve().then(walk);
    w.out = run;
    const done = () => { clearTimeout(run.timer); if (w.out === run) w.out = null; };
    run.promise.then((v) => { done(); w.last = v; w.failed = false; }, (e) => {
      done();
      if (!w.failed) log(`${label}: the walk failed (${(e && e.message) || e}); it answers its last result, marked stale, until a walk returns`);
      w.failed = true;
    });
    return run;
  }
  async function ask({ fresh = false, wait = false } = {}) {
    const asked = w.seq;
    for (;;) {
      const run = w.out || start();
      const ended = run.promise.then((v) => ({ v }), () => ({ failed: true }));
      const r = wait ? await ended
        : run.stuck ? null : await Promise.race([ended, run.stalled.then(() => null)]);
      if (r && fresh && run.seq <= asked) continue;   // out before the ask: the next walk answers [fresh]
      if (r && !r.failed) return { value: r.v, stale: false };
      return { value: w.last, stale: true };
    }
  }
  return { ask };
}

module.exports = { onPlace, walker, WALK_CALLS_AT_ONCE };
