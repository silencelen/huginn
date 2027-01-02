'use strict';
// Preloaded into a TEST daemon by state-offloop.test.js (NODE_OPTIONS=--require),
// never into anything else: it does nothing unless SLOWDISK_ROOT is set, and
// nothing outside the main thread.
//
// While the file SLOWDISK_GATE exists (its content, if a number, is the delay in
// ms; else SLOWDISK_MS), the disk under SLOWDISK_ROOT is a congested one:
//   - a sync fs call on a path (or an fd opened) under the root holds the thread
//     for the delay (Atomics.wait: a read or rename waiting in the kernel), and is
//     logged with the daemon frames that asked for it to SLOWDISK_LOG;
//   - a sync child-process call (execFileSync, execSync, spawnSync) is logged and
//     held the same way, wherever it points: the loop waits on the child's pipe;
//   - an async (fs.promises) call under the root waits the delay first, on a
//     timer: slow for the caller, free for the loop; with SLOWDISK_ASYNC set, a
//     write or rename is logged too (`async writeFile`, `async rename`), so a
//     test can count the saves made off the main thread.
// While the file SLOWDISK_FAIL exists, a write under the root (writeFile, rename,
// appendFile, copyFile, an open for writing; sync or async) fails with the code
// the file holds (EIO, ENOSPC), and is counted in SLOWDISK_LOG as `fail`.
// While the file SLOWDISK_HALF exists, a write of a `.tmp` file under the root
// writes the first half of its data and then never returns (sync: the thread is
// held; async: the promise never settles): a daemon killed there crashed in the
// middle of a write.
const { isMainThread } = require('node:worker_threads');
const fs = require('node:fs');
const path = require('node:path');
const cp = require('node:child_process');

const root = process.env.SLOWDISK_ROOT;
if (root && isMainThread) {
  const real = {};
  for (const k of Object.keys(fs)) if (typeof fs[k] === 'function') real[k] = fs[k];
  const realP = {};
  for (const k of Object.keys(fs.promises)) if (typeof fs.promises[k] === 'function') realP[k] = fs.promises[k];
  const gate = process.env.SLOWDISK_GATE || '';
  const failFile = process.env.SLOWDISK_FAIL || '';
  const halfFile = process.env.SLOWDISK_HALF || '';
  const logFile = process.env.SLOWDISK_LOG || '';
  const defMs = Number(process.env.SLOWDISK_MS) || 2000;
  const hold = new Int32Array(new SharedArrayBuffer(4));
  const fds = new Map();
  const str = (p) => (typeof p === 'string' ? p : Buffer.isBuffer(p) ? p.toString() : p instanceof URL ? p.pathname : null);
  // SLOWDISK_ONLY (a pattern on the path below the root) narrows the congested
  // part of the disk to the files a test is about.
  const only = process.env.SLOWDISK_ONLY ? new RegExp(process.env.SLOWDISK_ONLY) : null;
  const under = (p) => {
    const s = str(p);
    if (s == null || !(s === root || s.startsWith(root + path.sep))) return false;
    return !only || only.test(s.slice(root.length + 1));
  };
  // Without a trace: the time of the first reading of a new file is written down, and the loop waited for the real disk then, if that was busy.
  const QUIETLY = fs.constants.O_RDONLY | (fs.constants.O_NOATIME || 0);
  const readSmall = (f) => {
    for (const flag of [QUIETLY, 'r']) try { return real.readFileSync(f, { encoding: 'utf8', flag }).trim(); } catch (e) { if (e.code !== 'EPERM') return null; }
    return null;
  };
  const armedMs = () => {
    if (!gate) return 0;
    const v = readSmall(gate);
    if (v == null) return 0;
    return Number(v) > 0 ? Number(v) : defMs;
  };
  const failCode = () => (failFile ? readSmall(failFile) : null);
  const halfOn = () => !!halfFile && readSmall(halfFile) != null;
  const frames = () => String(new Error().stack || '').split('\n').slice(3)
    .filter((l) => /huginn-appd\.js|[\\/]lib[\\/]/.test(l)).slice(0, 6)
    .map((l) => l.trim().replace(/^at /, '').replace(/\(.*[\\/]/, '(')).join(' < ');
  const note = (line) => { if (logFile) try { real.appendFileSync(logFile, `${line}\n`); } catch { /* best effort */ } };
  const failErr = (code, op, p) => Object.assign(new Error(`${code}: injected, ${op} '${str(p)}'`), { code, errno: code === 'ENOSPC' ? -28 : -5, syscall: op, path: str(p) });
  const WRITES = new Set(['writeFile', 'rename', 'appendFile', 'copyFile']);
  const isWriteOpen = (flags) => typeof flags === 'string' && /[wa+]/.test(flags);

  const SYNC_PATH = ['readFileSync', 'writeFileSync', 'renameSync', 'statSync', 'lstatSync', 'existsSync', 'readdirSync',
    'mkdirSync', 'openSync', 'unlinkSync', 'rmSync', 'appendFileSync', 'copyFileSync', 'chmodSync', 'realpathSync',
    'accessSync', 'utimesSync', 'opendirSync', 'linkSync', 'rmdirSync', 'truncateSync', 'readlinkSync', 'symlinkSync', 'cpSync'];
  for (const name of SYNC_PATH) {
    if (!real[name]) continue;
    fs[name] = function slowSync(p, ...a) {
      const hit = under(p) || ((name === 'renameSync' || name === 'copyFileSync' || name === 'linkSync') && under(a[0]));
      const ms = hit ? armedMs() : 0;
      if (ms) {
        note(`sync ${name} ${path.basename(String(str(p)))} :: ${frames()}`);
        Atomics.wait(hold, 0, 0, ms);
      }
      if (hit) {
        const op = name.replace(/Sync$/, '');
        const code = (WRITES.has(op) || (op === 'open' && isWriteOpen(a[0]))) ? failCode() : null;
        if (code) { note(`fail ${name} ${path.basename(String(str(p)))}`); throw failErr(code, op, p); }
        if (name === 'writeFileSync' && String(str(p)).endsWith('.tmp') && halfOn()) {
          const data = Buffer.from(typeof a[0] === 'string' ? a[0] : a[0] || '');
          real.writeFileSync(p, data.subarray(0, data.length >> 1), a[1]);
          for (;;) Atomics.wait(hold, 0, 0, 60_000);
        }
      }
      const r = real[name].call(this, p, ...a);
      if (name === 'openSync' && hit) fds.set(r, String(str(p)));
      return r;
    };
  }
  for (const name of ['readSync', 'writeSync', 'fstatSync', 'fsyncSync', 'ftruncateSync', 'closeSync']) {
    if (!real[name]) continue;
    fs[name] = function slowFd(fd, ...a) {
      const p = fds.get(fd);
      if (name === 'closeSync') fds.delete(fd);
      const ms = p ? armedMs() : 0;
      if (ms) { note(`sync ${name} ${path.basename(p)} :: ${frames()}`); Atomics.wait(hold, 0, 0, ms); }
      return real[name].call(this, fd, ...a);
    };
  }
  for (const name of ['execFileSync', 'execSync', 'spawnSync']) {
    const orig = cp[name];
    cp[name] = function slowChild(...a) {
      const ms = armedMs();
      if (ms) { note(`child ${name} ${String(a[0]).slice(0, 40)} :: ${frames()}`); Atomics.wait(hold, 0, 0, ms); }
      return orig.apply(this, a);
    };
  }
  const ASYNC = ['readFile', 'writeFile', 'rename', 'open', 'stat', 'lstat', 'readdir', 'mkdir', 'unlink', 'rm',
    'appendFile', 'copyFile', 'access', 'chmod', 'utimes', 'readlink', 'realpath', 'opendir'];
  for (const name of ASYNC) {
    if (!realP[name]) continue;
    fs.promises[name] = async function slowAsync(p, ...a) {
      const hit = under(p) || ((name === 'rename' || name === 'copyFile') && under(a[0]));
      const ms = hit ? armedMs() : 0;
      if (ms && process.env.SLOWDISK_ASYNC && (name === 'writeFile' || name === 'rename')) note(`async ${name} ${path.basename(String(str(p)))} :: ${frames()}`);
      if (ms) await new Promise((ok) => setTimeout(ok, ms));
      if (hit) {
        const code = (WRITES.has(name) || (name === 'open' && isWriteOpen(a[0]))) ? failCode() : null;
        if (code) { note(`fail ${name} ${path.basename(String(str(p)))}`); throw failErr(code, name, p); }
        if (name === 'writeFile' && String(str(p)).endsWith('.tmp') && halfOn()) {
          const data = Buffer.from(typeof a[0] === 'string' ? a[0] : a[0] || '');
          await realP.writeFile(p, data.subarray(0, data.length >> 1), a[1]);
          note(`half ${path.basename(String(str(p)))}`);
          return new Promise(() => { /* the crash comes first */ });
        }
      }
      return realP[name].call(this, p, ...a);
    };
  }
}
