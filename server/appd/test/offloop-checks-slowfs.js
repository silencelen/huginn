'use strict';
// Preloaded into a TEST daemon by offloop-checks.test.js (NODE_OPTIONS=--require),
// never into anything else: it does nothing unless OFFLOOP_SLOW_ROOT is set.
//
// A sync read of a file under OFFLOOP_SLOW_ROOT holds the thread for
// OFFLOOP_SLOW_MS, as a read waiting in the kernel for the filesystem journal
// does, and is logged with the daemon frames that asked for it to
// OFFLOOP_SLOW_LOG. While the file OFFLOOP_ASYNC_GATE exists, an async open,
// stat or readFile under the root waits OFFLOOP_ASYNC_MS first: reads that are
// still out when the daemon is told to stop.
const fs = require('node:fs');
const path = require('node:path');

const root = process.env.OFFLOOP_SLOW_ROOT;
if (root) {
  const ms = Number(process.env.OFFLOOP_SLOW_MS) || 150;
  const log = process.env.OFFLOOP_SLOW_LOG || '';
  const gate = process.env.OFFLOOP_ASYNC_GATE || '';
  const asyncMs = Number(process.env.OFFLOOP_ASYNC_MS) || 3000;
  const hold = new Int32Array(new SharedArrayBuffer(4));
  const real = { openSync: fs.openSync, closeSync: fs.closeSync, readSync: fs.readSync, readFileSync: fs.readFileSync };
  const fds = new Map();
  const under = (p) => (typeof p === 'string' || Buffer.isBuffer(p)) && String(p).startsWith(root);
  const block = (what, p) => {
    const where = String(new Error().stack || '').split('\n').slice(3)
      .filter((l) => /huginn-appd\.js|[\\/]lib[\\/]/.test(l)).slice(0, 5)
      .map((l) => l.trim().replace(/^at /, '').replace(/\(.*[\\/]/, '(')).join(' < ');
    try { if (log) fs.appendFileSync(log, `${what} ${path.basename(String(p))} :: ${where}\n`); } catch { /* best effort */ }
    Atomics.wait(hold, 0, 0, ms);
  };
  fs.openSync = function openSync(p, ...a) {
    const fd = real.openSync.call(this, p, ...a);
    if (under(p)) fds.set(fd, String(p));
    return fd;
  };
  fs.closeSync = function closeSync(fd, ...a) { fds.delete(fd); return real.closeSync.call(this, fd, ...a); };
  fs.readSync = function readSync(fd, ...a) {
    if (fds.has(fd)) block('readSync', fds.get(fd));
    return real.readSync.call(this, fd, ...a);
  };
  fs.readFileSync = function readFileSync(p, ...a) {
    if (under(p)) block('readFileSync', p);
    else if (typeof p === 'number' && fds.has(p)) block('readFileSync', fds.get(p));
    return real.readFileSync.call(this, p, ...a);
  };
  const fsp = fs.promises;
  for (const name of ['open', 'stat', 'readFile']) {
    const orig = fsp[name];
    fsp[name] = async function gated(p, ...a) {
      if (gate && under(p) && fs.existsSync(gate)) await new Promise((ok) => setTimeout(ok, asyncMs));
      return orig.call(this, p, ...a);
    };
  }
}
