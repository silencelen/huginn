'use strict';
// Preloaded into a TEST daemon by routes-list-preview-memo.test.js (NODE_OPTIONS=--require),
// never into anything else: it does nothing unless MEMO_SPY_ROOT is set.
//
// - Every open of a transcript (a `.jsonl` under MEMO_SPY_ROOT), sync or async, is logged to
//   MEMO_SPY_LOG as `<how> <file> <site>`, the site being the first daemon frame that asked.
// - While the file MEMO_SPY_SLOW exists, a SYNC read of such a file holds the thread for
//   MEMO_SPY_SLOW_MS, as a read waiting in the kernel for the filesystem journal does (P3's test).
// - Over the IPC channel, `{ elu: true }` is answered with the event loop's utilization so far,
//   so the test can tell how long a call held the loop, and with the main thread's own CPU time,
//   which unlike that does not grow while a loaded host keeps the daemon waiting for a CPU.
const fs = require('node:fs');
const path = require('node:path');
const { performance } = require('node:perf_hooks');

const root = process.env.MEMO_SPY_ROOT;
if (root) {
  const log = process.env.MEMO_SPY_LOG || '';
  const slowFlag = process.env.MEMO_SPY_SLOW || '';
  const slowMs = Number(process.env.MEMO_SPY_SLOW_MS) || 300;
  const hold = new Int32Array(new SharedArrayBuffer(4));
  const real = {
    openSync: fs.openSync, closeSync: fs.closeSync, readSync: fs.readSync, readFileSync: fs.readFileSync, open: fs.open,
  };
  const fds = new Set();
  const watched = (p) => (typeof p === 'string' || Buffer.isBuffer(p))
    && String(p).startsWith(root) && String(p).endsWith('.jsonl');
  // Only sync reads whose stack matches MEMO_SPY_SLOW_FRAMES are slowed, when it is set: the
  // daemon's other ticks that read a moved transcript are not the piece under test.
  const slowFrames = process.env.MEMO_SPY_SLOW_FRAMES ? new RegExp(process.env.MEMO_SPY_SLOW_FRAMES) : null;
  const stack = () => {
    const keep = Error.stackTraceLimit;
    Error.stackTraceLimit = 80;
    try { return String(new Error().stack || ''); } finally { Error.stackTraceLimit = keep; }
  };
  // The daemon frames that asked, innermost first, as `fn<fn<fn`.
  const chain = () => stack().split('\n').slice(3)
    .filter((l) => /huginn-appd\.js|[\\/]lib[\\/]/.test(l))
    .map((l) => { const m = /at (?:async )?([^\s(]+)/.exec(l.trim()); return m ? m[1] : '?'; })
    .slice(0, 12).join('<') || '?';
  const note = (how, p) => {
    if (!log) return;
    try { fs.appendFileSync(log, `${how} ${path.basename(String(p))} ${chain()}\n`); } catch { /* best effort */ }
  };
  const slow = () => {
    if (!slowFlag || !fs.existsSync(slowFlag)) return;
    if (slowFrames && !slowFrames.test(stack())) return;
    Atomics.wait(hold, 0, 0, slowMs);
  };
  fs.openSync = function openSync(p, ...a) {
    const fd = real.openSync.call(this, p, ...a);
    if (watched(p)) { fds.add(fd); note('openSync', p); }
    return fd;
  };
  fs.closeSync = function closeSync(fd, ...a) { fds.delete(fd); return real.closeSync.call(this, fd, ...a); };
  fs.readSync = function readSync(fd, ...a) {
    if (fds.has(fd)) slow();
    return real.readSync.call(this, fd, ...a);
  };
  fs.readFileSync = function readFileSync(p, ...a) {
    if (watched(p)) { note('readFileSync', p); slow(); }
    return real.readFileSync.call(this, p, ...a);
  };
  fs.open = function open(p, ...a) {
    if (watched(p)) note('open', p);
    return real.open.call(this, p, ...a);
  };
  const fsp = fs.promises;
  for (const name of ['open', 'readFile']) {
    const orig = fsp[name];
    fsp[name] = function spied(p, ...a) {
      if (watched(p)) note(`promises.${name}`, p);
      return orig.call(this, p, ...a);
    };
  }
  if (typeof process.send === 'function') {
    // `{ prof: 'start' | 'stop' }`: a CPU profile between the two, answered with the functions
    // that took the most time themselves (ms), for the test's measurement.
    let session = null;
    const selfTimes = (profile) => {
      const byId = new Map(profile.nodes.map((n) => [n.id, n]));
      const self = new Map();
      for (let i = 0; i < profile.samples.length; i++) {
        const cf = byId.get(profile.samples[i]).callFrame;
        const k = `${cf.functionName || '(anon)'} ${path.basename(cf.url || '')}:${cf.lineNumber + 1}`;
        self.set(k, (self.get(k) || 0) + (profile.timeDeltas[i] || 0) / 1000);
      }
      return [...self].sort((a, b) => b[1] - a[1]).slice(0, 30).map(([k, ms]) => `${ms.toFixed(2)} ${k}`);
    };
    process.on('message', (m) => {
      if (m && m.elu) {
        process.send({
          elu: performance.eventLoopUtilization(),
          // The main thread's own CPU time where node can tell it (process.threadCpuUsage).
          cpu: typeof process.threadCpuUsage === 'function' ? process.threadCpuUsage() : null,
        });
      }
      if (m && m.prof === 'start') {
        session = new (require('node:inspector').Session)();
        session.connect();
        session.post('Profiler.enable', () => session.post('Profiler.setSamplingInterval', { interval: 50 },
          () => session.post('Profiler.start', () => process.send({ prof: 'started' }))));
      }
      if (m && m.prof === 'stop' && session) {
        session.post('Profiler.stop', (err, r) => {
          const top = err ? [String(err)] : selfTimes(r.profile);
          session.disconnect();
          session = null;
          process.send({ prof: top });
        });
      }
    });
    if (process.channel) process.channel.unref();
  }
}
