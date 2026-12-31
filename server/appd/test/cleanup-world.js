'use strict';
// A throwaway world for the storage-cleanup tests: a fake home, fake /tmp and
// /var/tmp, a fake /var/log, a fake coredump dir and a fake appd DATA_DIR, all
// under one mkdtemp. Nothing here reads or writes the real home, the real /tmp
// scratch folders of Claude Code, or runs a real cache or journal command.
//
// ⚠ THE GUARD FS. These tests run as root on purpose (that is how the cleanup
// runs), so a bug in the deleter could remove anything. Every mutating fs call
// the lib makes goes through [guardFs], which THROWS for a path outside the world
// root. A test that drives the lib at a symlink to the real /etc is then safe
// even if the protection it is checking were broken: the guard stops the write
// and the test fails loudly instead of the host losing a file.

const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');
const { spawnSync } = require('node:child_process');

const DAY = 24 * 60 * 60 * 1000;
const UID = typeof process.getuid === 'function' ? process.getuid() : 0;

function newRoot(tag) {
  const base = os.tmpdir();
  // Never inside Claude Code's own scratch tree, whatever TMPDIR says.
  const safeBase = /^\/tmp\/claude-/.test(base) ? '/tmp' : base;
  const root = fs.realpathSync(fs.mkdtempSync(path.join(safeBase, `huginn-cleanup-${tag}-${process.pid}-`)));
  return root;
}

const MUTATORS = ['unlinkSync', 'rmdirSync', 'rmSync', 'renameSync', 'writeFileSync', 'mkdirSync',
  'chmodSync', 'utimesSync', 'lutimesSync', 'copyFileSync', 'symlinkSync', 'truncateSync',
  'openSync', 'createWriteStream', 'linkSync', 'chownSync'];

/** node:fs, with every mutation outside [root] refused (see the header). */
function guardFs(root, calls = []) {
  // The lib names entries through folder descriptors (/proc/self/fd/<n>/<name>):
  // the guard judges the folder the descriptor really holds.
  const resolveFd = (p) => {
    const m = /^\/proc\/self\/fd\/(\d+)(\/.*)?$/.exec(String(p));
    if (!m) return path.resolve(String(p));
    let dir;
    try { dir = fs.readlinkSync(`/proc/self/fd/${m[1]}`); } catch { return '/nonexistent-fd'; }
    return path.resolve(dir + (m[2] || ''));
  };
  const inside = (p) => {
    const r = resolveFd(p);
    return r === root || r.startsWith(root + '/');
  };
  const g = Object.create(fs);
  for (const m of MUTATORS) {
    g[m] = (...args) => {
      const p = args[0];
      // A descriptor (a number, or a stream over one) was opened through this guard.
      if (typeof p === 'number' || (m === 'createWriteStream' && p == null)) return fs[m](...args);
      // openSync is a mutation only when it writes.
      const flags = m === 'openSync' ? String(args[1] || 'r') : 'w';
      if (m === 'createWriteStream' || m !== 'openSync' || /[wa+]/.test(flags)) {
        calls.push({ m, p: String(p), to: m === 'renameSync' ? String(args[1]) : undefined });
        if (!inside(p) || (m === 'renameSync' && !inside(args[1]))) {
          throw new Error(`GUARD: ${m} outside the test world: ${p}`);
        }
      }
      return fs[m](...args);
    };
  }
  return g;
}

function mkfile(p, bytes = 4096, ageDays = 0, now = Date.now()) {
  fs.mkdirSync(path.dirname(p), { recursive: true });
  fs.writeFileSync(p, typeof bytes === 'string' ? bytes : crypto.randomBytes(bytes));
  age(p, ageDays, now);
  return p;
}

function age(p, ageDays, now = Date.now()) {
  const t = new Date(now - ageDays * DAY);
  fs.lutimesSync(p, t, t);
}

/** Ages a whole tree, children first. */
function ageTree(p, ageDays, now = Date.now()) {
  const st = fs.lstatSync(p);
  if (st.isDirectory()) for (const n of fs.readdirSync(p)) ageTree(path.join(p, n), ageDays, now);
  age(p, ageDays, now);
}

// Newer gits tidy a repository by themselves after a commit, in the background: a lock of theirs came and went while a test
// walked the folder (ENOENT on .git/objects/maintenance.lock, CI, 2026-12-31).
const GIT_ENV = {
  GIT_CONFIG_GLOBAL: '/dev/null', GIT_CONFIG_NOSYSTEM: '1',
  GIT_CONFIG_COUNT: '2', GIT_CONFIG_KEY_0: 'maintenance.auto', GIT_CONFIG_VALUE_0: 'false', GIT_CONFIG_KEY_1: 'gc.auto', GIT_CONFIG_VALUE_1: '0',
  GIT_AUTHOR_NAME: 'Test', GIT_AUTHOR_EMAIL: 'user@example.com',
  GIT_COMMITTER_NAME: 'Test', GIT_COMMITTER_EMAIL: 'user@example.com',
};

function git(cwd, ...args) {
  const r = spawnSync('git', args, { cwd, encoding: 'utf8', env: { ...process.env, ...GIT_ENV } });
  if (r.status !== 0) throw new Error(`git ${args.join(' ')}: ${r.stderr}`);
  return r.stdout;
}

/**
 * The world. `exec` is a stub: git (only git) is passed through to the real
 * binary, scoped by the test env above, because worktrees are real git state;
 * every other command is recorded and answered from [w.responses].
 */
function world(tag = 'w') {
  const root = newRoot(tag);
  const w = {
    root,
    home: path.join(root, 'home', 'user'),
    tmp: path.join(root, 'tmp'),
    vartmp: path.join(root, 'var', 'tmp'),
    log: path.join(root, 'var', 'log'),
    coredump: path.join(root, 'var', 'lib', 'systemd', 'coredump'),
    dataDir: path.join(root, 'var', 'lib', 'huginn-appd'),
    now: Date.now(),
    calls: [],
    fsCalls: [],
    installed: new Set(),
    passthrough: new Set(),   // 'du' / 'find': run the real (read-only) binary instead of the stub
    responses: {},   // 'cmd arg0' or 'cmd' -> {status, stdout, stderr}
    live: { sessionIds: [], cwds: [], transcripts: [] },
  };
  for (const d of [w.home, w.tmp, w.vartmp, w.log, w.coredump, w.dataDir]) fs.mkdirSync(d, { recursive: true });
  w.fs = guardFs(root, w.fsCalls);
  w.exec = (cmd, args = [], opts = {}) => {
    if (cmd === 'git') {
      const r = spawnSync('git', args, { encoding: 'utf8', cwd: opts.cwd, env: { ...process.env, ...GIT_ENV } });
      return { status: r.status, stdout: r.stdout || '', stderr: r.stderr || '', error: r.error };
    }
    // du and find only read; a test may opt in to the real ones (on the world's own dirs).
    if (w.passthrough.has(cmd)) {
      w.calls.push([cmd, ...args]);
      const r = spawnSync(cmd, args, { encoding: 'utf8', cwd: opts.cwd, timeout: opts.timeoutMs, maxBuffer: 64 * 1024 * 1024, env: { ...process.env, LC_ALL: 'C' } });
      return { status: r.status, signal: r.signal, stdout: r.stdout || '', stderr: r.stderr || '', error: r.error };
    }
    w.calls.push([cmd, ...args]);
    const key = `${cmd} ${args[0] || ''}`.trim();
    const r = w.responses[`${cmd} ${args.join(' ')}`] || w.responses[key] || w.responses[cmd];
    if (typeof r === 'function') return r(args);
    return r || { status: 0, stdout: '', stderr: '' };
  };
  w.which = (cmd) => (cmd === 'git' || w.installed.has(cmd) || w.passthrough.has(cmd) ? `/usr/bin/${cmd}` : null);
  w.ctx = (extra = {}) => ({
    fs: w.fs,
    exec: w.exec,
    which: w.which,
    now: () => w.now,
    home: w.home,
    uid: UID,
    dataDir: w.dataDir,
    roots: { tmp: [w.tmp, w.vartmp], claudeTmp: w.tmp, varLog: w.log, coredump: w.coredump },
    live: w.live,
    env: {},
    ...extra,
    settings: { bigFileBytes: 64 * 1024, cacheDirBytes: 64 * 1024, gradleMinBytes: 1, ...(extra.settings || {}) },
  });
  w.cleanup = () => { try { fs.rmSync(root, { recursive: true, force: true }); } catch { /* best effort */ } };
  return w;
}

module.exports = { world, mkfile, age, ageTree, git, GIT_ENV, DAY, UID, newRoot, guardFs };
