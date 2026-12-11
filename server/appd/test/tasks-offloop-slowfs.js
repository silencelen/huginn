'use strict';
// Preloaded into a TEST daemon by tasks-offloop.test.js (NODE_OPTIONS=--require),
// never into anything else: it does nothing unless TKS_SLOW_DIR is set (the
// test's own scratch tasks directory), and nothing on a worker thread.
//
// While the file TKS_SLOW_GATE exists, each stat of a path in that directory
// takes TKS_SLOW_MS, as a stat waiting in the kernel on a busy disk does: a
// synchronous one holds the main thread (Atomics.wait); an fs.promises one
// answers that much later and holds nothing, as a pool thread waiting would.
// While TKS_STUCK_GATE exists, each one waits until that file is gone: a disk
// that hangs. Every such stat, and every read of the directory itself, is
// logged to TKS_SLOW_LOG, one line each, with the daemon frames that made it:
//   statSync <name> :: <frames>          async stat <name> :: <frames>
//   readdirSync tasks :: <frames>        async readdir tasks :: <frames>
// The test asserts on these lines and on what answered meanwhile: nothing is
// timed, so a loaded box can neither pass nor fail it.
const fs = require('node:fs');
const path = require('node:path');
const { isMainThread } = require('node:worker_threads');

const dir = process.env.TKS_SLOW_DIR;
if (dir && isMainThread) {
  const ms = Number(process.env.TKS_SLOW_MS) || 400;
  const log = process.env.TKS_SLOW_LOG || '';
  const gate = process.env.TKS_SLOW_GATE || '';
  const stuck = process.env.TKS_STUCK_GATE || '';
  const real = {};
  for (const n of ['statSync', 'readdirSync', 'existsSync', 'appendFileSync']) real[n] = fs[n];
  const pstat = fs.promises.stat;
  const preaddir = fs.promises.readdir;
  const hold = new Int32Array(new SharedArrayBuffer(4));
  const str = (p) => ((typeof p === 'string' || Buffer.isBuffer(p)) ? String(p) : (p instanceof URL ? p.pathname : ''));
  const inDir = (s) => s.startsWith(dir + path.sep);
  const isDir = (s) => s.replace(/[\\/]+$/, '') === dir;
  const on = (f) => !!f && real.existsSync(f);
  // The daemon's own frames (this file's are left out), async callers included.
  const where = () => String(new Error().stack || '').split('\n').slice(1)
    .filter((l) => /huginn-appd\.js|[\\/]lib[\\/]/.test(l)).slice(0, 8)
    .map((l) => l.trim().replace(/^at /, '').replace(/\(.*[\\/]/, '(')).join(' < ');
  const note = (what, s) => {
    try { if (log) real.appendFileSync(log, `${what} ${path.basename(s)} :: ${where()}\n`); } catch { /* best effort */ }
  };
  const later = (t) => new Promise((ok) => setTimeout(ok, t));

  fs.statSync = function statSync(p, ...a) {
    const s = str(p);
    if (inDir(s) && (on(gate) || on(stuck))) {
      note('statSync', s);
      Atomics.wait(hold, 0, 0, ms);
      while (on(stuck)) Atomics.wait(hold, 0, 0, 50);
    }
    return real.statSync.call(this, p, ...a);
  };
  fs.promises.stat = async function stat(p, ...a) {
    const s = str(p);
    if (inDir(s) && (on(gate) || on(stuck))) {
      note('async stat', s);
      await later(ms);
      while (on(stuck)) await later(50);
    }
    return pstat.call(this, p, ...a);
  };
  fs.readdirSync = function readdirSync(p, ...a) {
    if (isDir(str(p))) note('readdirSync', str(p));
    return real.readdirSync.call(this, p, ...a);
  };
  fs.promises.readdir = function readdir(p, ...a) {
    if (isDir(str(p))) note('async readdir', str(p));
    return preaddir.call(this, p, ...a);
  };
}
