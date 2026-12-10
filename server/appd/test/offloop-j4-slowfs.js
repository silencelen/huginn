'use strict';
// Preloaded into a TEST daemon by offloop-j4.test.js (NODE_OPTIONS=--require),
// never into anything else: it does nothing unless J4_SLOW_ROOT is set (a
// scratch claude dir), and nothing on a worker thread.
//
// While the file J4_SLOW_GATE exists, each TARGETED synchronous call made on
// the main thread holds it J4_SLOW_MS, as a call waiting in the kernel on a busy
// disk does, and is logged to J4_SLOW_LOG with the daemon frames that made it:
//   - a read of a subagent transcript (`.../subagents/...`): readSync on a
//     descriptor opened there, readFileSync of one;
//   - a read of Claude Code's session registry: readdirSync of
//     `<root>/sessions`, readFileSync of a file in it;
//   - existsSync of a transcript (`*.jsonl` under the root).
// The test asserts the log holds none of these: nothing is timed, so a loaded
// box can neither pass nor fail it.
const fs = require('node:fs');
const path = require('node:path');
const { isMainThread } = require('node:worker_threads');

const root = process.env.J4_SLOW_ROOT;
if (root && isMainThread) {
  const ms = Number(process.env.J4_SLOW_MS) || 2000;
  const log = process.env.J4_SLOW_LOG || '';
  const gate = process.env.J4_SLOW_GATE || '';
  const real = {};
  for (const n of ['openSync', 'closeSync', 'readSync', 'readFileSync', 'readdirSync', 'existsSync', 'appendFileSync']) real[n] = fs[n];
  const hold = new Int32Array(new SharedArrayBuffer(4));
  const registry = path.join(root, 'sessions');
  const str = (p) => ((typeof p === 'string' || Buffer.isBuffer(p)) ? String(p) : (p instanceof URL ? p.pathname : ''));
  const inRoot = (s) => s.startsWith(root + path.sep);
  const agentFile = (s) => inRoot(s) && /[\\/]subagents[\\/]/.test(s);
  const registryFile = (s) => s.startsWith(registry + path.sep);
  const fds = new Map();
  const armed = () => !!gate && real.existsSync(gate);
  const block = (what, s) => {
    const where = String(new Error().stack || '').split('\n').slice(3)
      .filter((l) => /huginn-appd\.js|[\\/]lib[\\/]/.test(l)).slice(0, 6)
      .map((l) => l.trim().replace(/^at /, '').replace(/\(.*[\\/]/, '(')).join(' < ');
    try { if (log) real.appendFileSync(log, `${what} ${path.relative(root, s)} :: ${where}\n`); } catch { /* best effort */ }
    Atomics.wait(hold, 0, 0, ms);
  };
  fs.openSync = function openSync(p, ...a) {
    const fd = real.openSync.call(this, p, ...a);
    const s = str(p);
    if (agentFile(s) || registryFile(s)) fds.set(fd, s);
    return fd;
  };
  fs.closeSync = function closeSync(fd, ...a) { fds.delete(fd); return real.closeSync.call(this, fd, ...a); };
  fs.readSync = function readSync(fd, ...a) {
    if (fds.has(fd) && armed()) block('readSync', fds.get(fd));
    return real.readSync.call(this, fd, ...a);
  };
  fs.readFileSync = function readFileSync(p, ...a) {
    const s = typeof p === 'number' ? (fds.get(p) || '') : str(p);
    if ((agentFile(s) || registryFile(s)) && armed()) block('readFileSync', s);
    return real.readFileSync.call(this, p, ...a);
  };
  fs.readdirSync = function readdirSync(p, ...a) {
    const s = str(p).replace(/[\\/]+$/, '');
    if (s === registry && armed()) block('readdirSync', s);
    return real.readdirSync.call(this, p, ...a);
  };
  fs.existsSync = function existsSync(p) {
    const s = str(p);
    if (inRoot(s) && s.endsWith('.jsonl') && armed()) block('existsSync', s);
    return real.existsSync.call(this, p);
  };
}
