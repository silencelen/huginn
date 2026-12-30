'use strict';
// History pages, read off the daemon's loop.
//
// ⚠ WHY A THREAD. readTranscript is synchronous: one page stats the file, reads
// up to a WINDOW_MAX_BYTES (64 MiB) window and JSON-parses the records in it. On
// a 1.1 GB transcript one history page held appd's loop for up to ~1.1 s (paging
// that file to its start took 21 s), and every other client's request, stream
// and hook waited behind it. Much of that is parsing, so async reads that yield
// between records would still stop the loop for as long as one large record
// takes to parse — and would need a second, async copy of a reader that is
// hundreds of lines of rules. A worker thread runs the very same function, and
// the loop pays only for the page crossing back (at most 800 events).
//
// BOUNDED. At most `size` pages are read at once, each in at most one 64 MiB
// window; the rest wait in a FIFO of at most `queueMax`, and a read past that is
// refused with a 503 rather than queued without end. A thread counts against
// `size` until it has really exited, so a reader that was given up on cannot
// leave its window behind while a fresh one allocates another. Idle threads are
// let go after `idleMs`.
//
// RECOVERS. A read that throws (EISDIR, ENOENT…) answers a 500 that names the
// error's code — never its message, which can carry a host path — and its thread
// reads on. A thread that dies mid-read (out of heap, a crash) or overruns
// `timeoutMs` fails only the read it had, with a 500; the next read gets a
// fresh thread.
//
// SMALL READS STAY ON THE LOOP (readPage). A live-tail poll — an `offset` within
// INLINE_MAX_BYTES of the end and no `until` — and any read of a file that small
// cost a few ms; on a thread they would make the live view wait behind somebody
// else's history page. Only their parse runs on the loop: the bytes are read on
// libuv's pool first (readLittle).

const fs = require('node:fs');
const nodePath = require('node:path');
const { Worker } = require('node:worker_threads');
const { readTranscript, keepToolIds, windowOf, WindowShort, DRAIN_LOOKBACK_BYTES } = require('./transcript');

const WORKER_FILE = nodePath.join(__dirname, 'transcript-worker.js');
/** Pages read at once. Each holds at most one 64 MiB window. */
const POOL_SIZE = 2;
/** Reads that may wait for a thread; past this a read is refused (503). */
const QUEUE_MAX = 16;
/** An idle thread is let go after this long. */
const IDLE_MS = 30_000;
/** A read still running after this long is given up on and its thread stopped. */
const TIMEOUT_MS = 120_000;
/**
 * A reader thread's heap: the main isolate's own limit. ⚠ A worker that runs out
 * of old-generation heap does NOT fail alone: in Node 22 the "Reached heap limit"
 * abort in a worker's teardown is process-fatal and takes the whole daemon down
 * (`resourceLimits` does not contain it). So a cap on the thread is no protection;
 * it only moves the crash to a smaller page. The thread gets the budget the same
 * read had inline, so nothing a page can do on a thread is worse than it was on
 * the loop. A page that big still costs memory, but it answers.
 */
const HEAP_MB = Math.floor(require('node:v8').getHeapStatistics().heap_size_limit / (1024 * 1024));
/** A read this close to the live end, or of a file this small, stays on the loop. */
const INLINE_MAX_BYTES = 1024 * 1024;

class PageReadError extends Error {
  constructor(code, status, message) {
    super(message);
    this.name = 'PageReadError';
    this.code = code;
    this.status = status;
  }
}

/** The public options of readTranscript, as the caller gave them; never the internal `_` ones. */
function pageOptions(opts) {
  const out = {};
  if (!opts || typeof opts !== 'object') return out;
  for (const k of ['offset', 'until', 'limit', 'peerIds']) {
    if (Object.prototype.hasOwnProperty.call(opts, k)) out[k] = opts[k];
  }
  return out;
}

/**
 * Whether readTranscript, given a file of `size` bytes and these options, reads
 * little enough to stay on the loop: the whole file is small, or the read is a
 * live-tail poll (the same `resuming` test readTranscript makes) with at most
 * INLINE_MAX_BYTES to the end. A history page (`until`) also scans below its
 * window for deliveries, so it never counts as little in a big file.
 */
function readsLittle(size, opts) {
  if (size <= INLINE_MAX_BYTES) return true;
  const { offset = null, until = null } = opts || {};
  return until == null && offset != null && offset >= 0 && offset <= size && size - offset <= INLINE_MAX_BYTES;
}

/** The bytes [from, to) through an open handle, off the loop; null when the file ends before `to`. */
async function readSpan(fh, from, to) {
  const bytes = Buffer.alloc(to - from);
  let got = 0;
  while (got < bytes.length) {
    const { bytesRead } = await fh.read(bytes, got, bytes.length - got, from + got);
    if (bytesRead <= 0) break;
    got += bytesRead;
  }
  return got === bytes.length ? bytes : null;
}

const failed = (e) => new PageReadError('READER_FAILED', 500,
  `the transcript could not be read (${(e && (e.code || e.name)) || 'error'})`);
const crashed = () => new PageReadError('READER_CRASHED', 500,
  'the transcript reader stopped before the page was read — try again');
const closing = () => new PageReadError('READER_CLOSED', 503, 'the transcript reader is shutting down');

function createTranscriptPool({
  size = POOL_SIZE, queueMax = QUEUE_MAX, idleMs = IDLE_MS, timeoutMs = TIMEOUT_MS,
  heapMb = HEAP_MB, workerFile = WORKER_FILE, log = () => {},
} = {}) {
  const live = new Set();          // threads counted against `size`, until they exit
  const idle = [];                 // live threads with nothing to read
  const idleTimers = new Map();
  const running = new Map();       // thread -> the read it has
  const queue = [];
  let seq = 0;
  let closed = false;

  function spawn() {
    const w = new Worker(workerFile, { resourceLimits: { maxOldGenerationSizeMb: heapMb } });
    live.add(w);
    w.on('message', (msg) => answered(w, msg));
    w.on('error', (e) => lost(w, `${(e && (e.code || e.message)) || e}`));
    w.on('exit', (code) => {
      lost(w, `exit ${code}`);
      live.delete(w);
      stopIdleTimer(w);
      const i = idle.indexOf(w);
      if (i !== -1) idle.splice(i, 1);
      dispatch();
    });
    return w;
  }

  function stopIdleTimer(w) {
    const t = idleTimers.get(w);
    if (t) { clearTimeout(t); idleTimers.delete(w); }
  }

  function dispatch() {
    while (queue.length) {
      // A page whose client hung up while it waited is not read at all.
      if (queue[0].signal && queue[0].signal.aborted) { dropQueued(queue.shift()); continue; }
      let w = idle.pop();
      if (w) {
        stopIdleTimer(w);
      } else if (live.size < size && !closed) {
        try {
          w = spawn();
        } catch (e) {
          log(`transcript reader could not start: ${e && e.message}`);
          queue.shift().reject(crashed());
          continue;
        }
      } else {
        return;
      }
      start(w, queue.shift());
    }
  }

  function start(w, job) {
    // A thread with a read keeps the process alive, as the read on the loop did;
    // an idle one does not (see rest).
    w.ref();
    running.set(w, job);
    job.timer = setTimeout(() => overran(w, job), timeoutMs);
    job.timer.unref();
    try {
      w.postMessage({ id: job.id, file: job.file, opts: job.opts });
    } catch (e) {
      // Options that cannot be sent to a thread are the caller's mistake.
      running.delete(w);
      clearTimeout(job.timer);
      job.reject(failed(e));
      rest(w);
    }
  }

  function answered(w, msg) {
    const job = running.get(w);
    if (!job || !msg || msg.id !== job.id) return;   // a read already given up on
    running.delete(w);
    clearTimeout(job.timer);
    if (msg.ok) {
      job.resolve(keepToolIds(msg.page, msg.toolIds));
    } else {
      log(`transcript page could not be read: ${msg.error && msg.error.message}`);
      job.reject(failed(msg.error));
    }
    rest(w);
    dispatch();
  }

  /** A thread back from a read: the next read, or idle until it is let go. */
  function rest(w) {
    if (!live.has(w)) return;
    if (closed) { w.terminate().catch(() => {}); return; }
    w.unref();
    idle.push(w);
    const t = setTimeout(() => {
      idleTimers.delete(w);
      const i = idle.indexOf(w);
      if (i === -1) return;
      idle.splice(i, 1);
      w.terminate().catch(() => {});   // counted until its 'exit'
    }, idleMs);
    t.unref();
    idleTimers.set(w, t);
  }

  function overran(w, job) {
    if (running.get(w) !== job) return;
    running.delete(w);
    log(`transcript reader still reading after ${timeoutMs} ms: stopped`);
    job.reject(new PageReadError('READER_TIMEOUT', 500,
      `reading the page took longer than ${Math.round(timeoutMs / 1000)} s — try again`));
    w.terminate().catch(() => {});     // counted until its 'exit'
  }

  /** The thread is going ('error', then 'exit'): the read it had fails, once. */
  function lost(w, why) {
    const job = running.get(w);
    if (!job) return;
    running.delete(w);
    clearTimeout(job.timer);
    log(`transcript reader stopped mid-read (${why})`);
    job.reject(closed ? closing() : crashed());
  }

  function dropQueued(job) {
    if (job.onAbort) job.signal.removeEventListener('abort', job.onAbort);
    job.reject(new PageReadError('CLIENT_GONE', 499, 'the client hung up before the page was read'));
  }

  /**
   * readTranscript(file, opts) on a reader thread. A `signal` that aborts while
   * the read still waits for a thread drops it from the queue; a read already
   * running finishes (its answer is simply not sent).
   */
  function read(file, opts = {}, signal = null) {
    return new Promise((resolve, reject) => {
      if (closed) { reject(closing()); return; }
      if (signal && signal.aborted) { dropQueued({ reject }); return; }
      const free = idle.length > 0 || live.size < size;
      if (!free && queue.length >= queueMax) {
        reject(new PageReadError('READER_BUSY', 503,
          'too many transcript pages are being read right now — try again in a moment'));
        return;
      }
      const job = { id: ++seq, file, opts, resolve, reject, timer: null, signal, onAbort: null };
      queue.push(job);
      dispatch();
      if (signal && queue.includes(job)) {
        job.onAbort = () => {
          const i = queue.indexOf(job);
          if (i === -1) return;          // already reading
          queue.splice(i, 1);
          dropQueued(job);
        };
        signal.addEventListener('abort', job.onAbort, { once: true });
      }
    });
  }

  /**
   * readTranscript(file, opts) for a request: on the loop when it reads little
   * (see readsLittle), on a reader thread otherwise. Rejects with a
   * PageReadError, whose `status` and message are the answer to send.
   */
  async function readPage(file, opts = {}, signal = null) {
    let st;
    try { st = await fs.promises.stat(file); } catch (e) { throw failed(e); }
    if (readsLittle(st.size, opts)) {
      const page = await readLittle(file, pageOptions(opts));
      if (page !== null) return page;
    }
    return read(file, opts, signal);
  }

  /**
   * A little read (readsLittle) with its bytes read on libuv's pool first (P10b: the live-tail
   * poll used to read up to INLINE_MAX_BYTES with readSync on the loop), then handed to
   * readTranscript as its window (windowOf, reading nothing more), so only the parse runs on the
   * loop. It reads what the synchronous reader read. A resumed poll (an offset in the file), in
   * a small file as in a big one: from the byte above its place to the end, so an idle poll at
   * the end reads one byte; and the DRAIN_LOOKBACK_BYTES above its place only when its page asks
   * for them (drainAbove, whether a drain still waits for its echoes: WindowShort), read then
   * from the same handle and the page parsed again with them. Any other little read, the whole
   * small file: a cold open probes its tail in it, and a history page (`until`) pages up in it
   * and finds what was delivered below the page in it too (deliveredBelow), so on the loop it
   * waits behind no thread. Its size and end are the open handle's stat, taken after the size
   * check as readTranscript took its own inline, so a file that grew or shrank in between is
   * read as it is now.
   *
   * Null, and the page goes to a reader thread like every bigger page, when that size no longer
   * reads little, for an offset or an `until` that is not a whole number (where readTranscript
   * throws, or answers, exactly as it did inline), a read that came up short (the file shrank
   * under it), a drain lookback that could not be read (the inline read took that as no drain:
   * the thread's read answers as it did), or a page that asks for other bytes the window does
   * not hold (WindowShort).
   */
  async function readLittle(file, o) {
    if (o.offset != null && !Number.isInteger(o.offset)) return null;
    if (o.until != null && !Number.isInteger(o.until)) return null;
    let fh;
    try {
      let st;
      let lo;
      let bytes;
      let above = 0;   // where the drain lookback above a resumed poll starts
      try {
        fh = await fs.promises.open(file, 'r');
        st = await fh.stat();
        if (!readsLittle(st.size, o)) return null;
        const resuming = o.offset != null && o.offset >= 0 && o.offset <= st.size;
        lo = resuming ? Math.max(0, o.offset - 1) : 0;
        above = resuming ? Math.max(0, o.offset - DRAIN_LOOKBACK_BYTES) : 0;
        bytes = await readSpan(fh, lo, st.size);
      } catch (e) {
        log(`transcript page could not be read: ${e && e.message}`);
        throw failed(e);
      }
      if (!bytes) return null;
      for (;;) {
        try {
          return readTranscript(file, { ...o, _win: windowOf(file, st, lo, bytes, st.size, { readsBelow: false }) });
        } catch (e) {
          if (!(e instanceof WindowShort)) {
            log(`transcript page could not be read: ${e && e.message}`);
            throw failed(e);
          }
          if (!(e.start >= above && e.start < lo)) return null;
          const more = await readSpan(fh, above, lo).catch(() => null);
          if (!more) return null;
          bytes = Buffer.concat([more, bytes]);
          lo = above;
        }
      }
    } finally { if (fh) await fh.close().catch(() => { /* closed */ }); }
  }

  function stats() {
    return { threads: live.size, running: running.size, queued: queue.length };
  }

  /** Refuses new reads, fails the waiting ones and stops every thread. */
  async function close() {
    closed = true;
    for (const job of queue.splice(0)) job.reject(closing());
    for (const w of idle.splice(0)) stopIdleTimer(w);
    await Promise.all([...live].map((w) => w.terminate().catch(() => {})));
  }

  return { read, readPage, stats, close };
}

module.exports = { createTranscriptPool, readsLittle, pageOptions, PageReadError, INLINE_MAX_BYTES, POOL_SIZE, QUEUE_MAX };
