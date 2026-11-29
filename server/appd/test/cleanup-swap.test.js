'use strict';
// lib/cleanup against a folder swapped for a symlink BETWEEN the check and the
// delete (a time-of-check/time-of-use race). The cleanup runs as root in /tmp,
// /var/tmp and folders other accounts own, so an account that owns a folder on
// the path could rename it away and leave a symlink to /etc in its place while
// root deletes. Each test makes the swap happen at exactly the worst moment,
// through an fs wrapper, and checks the victim (a folder of the test world
// outside every root the cleanup may touch) is untouched.
//
// SAFETY: as cleanup.test.js, every mutation goes through the world's guard fs.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const zlib = require('node:zlib');
const { world, mkfile, ageTree, git, DAY, UID } = require('./cleanup-world');
const cleanup = require('../lib/cleanup');

const DEAD = 'aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee';
const isRoot = typeof process.getuid === 'function' && process.getuid() === 0;

/** Replaces the folder [dir] by a symlink to [target]; the folder itself moves beside it. */
function swap(dir, target) {
  fs.renameSync(dir, `${dir}.moved`);
  fs.symlinkSync(target, dir);
}

/**
 * [base] fs, except that the first call of one of [methods] whose path [when]
 * accepts runs [act] BEFORE the call goes through. Armed only once [arm]() is called.
 */
function racer(base, methods, when, act) {
  const r = Object.create(base);
  let armed = false; let fired = false;
  for (const m of methods) {
    r[m] = (...args) => {
      if (armed && !fired && when(String(args[0]), m, args)) { fired = true; act(); }
      return base[m](...args);
    };
  }
  r.arm = () => { armed = true; };
  r.fired = () => fired;
  return r;
}

function victim(w, name, files) {
  const d = path.join(w.root, name);
  for (const [n, body] of Object.entries(files)) mkfile(path.join(d, n), body);
  return d;
}

test('a big file in /tmp whose folder is swapped for a link before the delete: the file the link reaches stays', async (t) => {
  const w = world('swap-big'); t.after(w.cleanup);
  const big = mkfile(path.join(w.tmp, 'a', 'b', 'big.bin'), 80 * 1024, 10, w.now);
  const v = victim(w, 'victim', { 'big.bin': 'precious' });
  const rf = racer(w.fs, ['openSync', 'unlinkSync', 'rmdirSync', 'readdirSync'],
    (p) => !p.startsWith(w.dataDir), () => swap(path.dirname(big), v));
  const ctx = w.ctx({ fs: rf });
  const r = await cleanup.scan(ctx);
  cleanup.writeReport(r, ctx);
  const it = r.items.find((i) => i.kind === 'big_file' && i.path === big);
  assert.ok(it, 'the big file is listed');
  rf.arm();
  const { results } = await cleanup.deleteItems([it.id], ctx);
  assert.ok(rf.fired(), 'the swap happened during the delete');
  assert.equal(fs.readFileSync(path.join(v, 'big.bin'), 'utf8'), 'precious', 'the file behind the link is untouched');
  assert.equal(results[0].ok, false, JSON.stringify(results[0]));
  assert.ok(fs.existsSync(path.join(`${path.dirname(big)}.moved`, 'big.bin')), 'and the moved file was not deleted in its new place either');
});

test('a big file itself swapped for a link to another file after the last check: the other file stays', async (t) => {
  const w = world('swap-last'); t.after(w.cleanup);
  const big = mkfile(path.join(w.tmp, 'm', 'x', 'big.bin'), 80 * 1024, 10, w.now);
  const target = mkfile(path.join(w.root, 'victim6', 'shadow'), 'precious');
  const ctx0 = w.ctx();
  const r = await cleanup.scan(ctx0);
  cleanup.writeReport(r, ctx0);
  const it = r.items.find((i) => i.kind === 'big_file' && i.path === big);
  assert.ok(it, 'the big file is listed');
  // deleteOne looks at the path by name three times (it exists; the git check;
  // its stat for the size check), then hands it to removeTree. Right after the
  // third look, the file becomes a link to the target.
  const lf = Object.create(w.fs);
  let looks = 0; let fired = false;
  lf.lstatSync = (...args) => {
    const out = w.fs.lstatSync(...args);
    if (String(args[0]) === big && ++looks === 3) {
      fired = true;
      fs.renameSync(big, `${big}.moved`);
      fs.symlinkSync(target, big);
    }
    return out;
  };
  const { results } = await cleanup.deleteItems([it.id], w.ctx({ fs: lf }));
  assert.ok(fired, 'the swap happened after the checks');
  assert.equal(fs.readFileSync(target, 'utf8'), 'precious', 'the file the link reaches is untouched');
  assert.equal(results[0].ok, false, JSON.stringify(results[0]));
});

test('a folder below a cache swapped for a link mid-walk: nothing behind the link is deleted', (t) => {
  const w = world('swap-tree'); t.after(w.cleanup);
  const cache = path.join(w.home, '.cache', 'tool');
  mkfile(path.join(cache, 'top.bin'), 1024);
  mkfile(path.join(cache, 'sub', 'data.bin'), 1024);
  const v = victim(w, 'victim2', { 'data.bin': 'precious', 'other.txt': 'keep' });
  const sub = path.join(cache, 'sub');
  // The worst moment: the walk has seen sub is a folder and is about to read it.
  const rf = racer(w.fs, ['openSync', 'readdirSync'],
    (p) => p.endsWith('/sub'), () => swap(sub, v));
  rf.arm();
  const c = cleanup.prepare(w.ctx({ fs: rf }));
  const acc = cleanup._removeTree(cache, c);
  assert.ok(rf.fired(), 'the swap happened during the walk');
  assert.equal(fs.readFileSync(path.join(v, 'data.bin'), 'utf8'), 'precious');
  assert.equal(fs.readFileSync(path.join(v, 'other.txt'), 'utf8'), 'keep');
  assert.ok(acc.kept >= 1, 'the swapped entry is counted as kept');
  assert.equal(fs.existsSync(path.join(cache, 'top.bin')), false, 'the rest of the cache still went');
});

test('a whole cache with no race still goes, nested folders and links as themselves', (t) => {
  const w = world('tree-ok'); t.after(w.cleanup);
  const cache = path.join(w.home, '.cache', 'tool');
  mkfile(path.join(cache, 'a', 'b', 'c', 'd.bin'), 2048);
  mkfile(path.join(cache, 'e.bin'), 2048);
  const v = victim(w, 'victim-ok', { 'f.txt': 'keep' });
  fs.symlinkSync(v, path.join(cache, 'a', 'link'));
  const acc = cleanup._removeTree(cache, cleanup.prepare(w.ctx()));
  assert.equal(fs.existsSync(cache), false);
  assert.equal(acc.kept, 0);
  assert.ok(acc.bytes > 0);
  assert.equal(fs.readFileSync(path.join(v, 'f.txt'), 'utf8'), 'keep');
});

test('compressing a transcript whose folder is swapped for a link: the file behind the link is not read, written or removed', async (t) => {
  const w = world('swap-gz'); t.after(w.cleanup);
  const proj = path.join(w.home, '.claude', 'projects', '-home-user-p');
  const tf = mkfile(path.join(proj, `${DEAD}.jsonl`), '{"a":1}\n', 45, w.now);
  // Same size and age as the transcript, so a size/age re-check cannot tell them apart.
  const v = victim(w, 'victim3', { [`${DEAD}.jsonl`]: 'SECRET1\n' });
  const st = fs.statSync(tf);
  fs.utimesSync(path.join(v, `${DEAD}.jsonl`), st.atime, st.mtime);
  const rf = racer(w.fs, ['openSync', 'createReadStream', 'readFileSync', 'unlinkSync'],
    () => true, () => swap(proj, v));
  const c = cleanup.prepare(w.ctx({ fs: rf }));
  rf.arm();
  const r = await cleanup.compressTranscript(tf, c);
  assert.ok(rf.fired());
  assert.equal(r.ok, false, JSON.stringify(r));
  assert.equal(fs.readFileSync(path.join(v, `${DEAD}.jsonl`), 'utf8'), 'SECRET1\n');
  assert.deepEqual(fs.readdirSync(v).sort(), [`${DEAD}.jsonl`], 'nothing was written beside it');
});

test('restoring a transcript whose folder is swapped for a link: refused, nothing behind the link changes', (t) => {
  const w = world('swap-gunzip'); t.after(w.cleanup);
  const proj = path.join(w.home, '.claude', 'projects', '-home-user-p');
  const gz = path.join(proj, `${DEAD}.jsonl.gz`);
  fs.mkdirSync(proj, { recursive: true });
  fs.writeFileSync(gz, zlib.gzipSync('{"a":1}\n'));
  const v = path.join(w.root, 'victim4');
  fs.mkdirSync(v);
  fs.writeFileSync(path.join(v, `${DEAD}.jsonl.gz`), zlib.gzipSync('SECRET\n'));
  const rf = racer(w.fs, ['openSync', 'readFileSync', 'unlinkSync'], () => true, () => swap(proj, v));
  const c = cleanup.prepare(w.ctx({ fs: rf }));
  rf.arm();
  const r = cleanup.restoreSync(gz, c);
  assert.ok(rf.fired());
  assert.equal(r.ok, false, JSON.stringify(r));
  assert.deepEqual(fs.readdirSync(v).sort(), [`${DEAD}.jsonl.gz`]);
});

test('a transcript replaced by a link to another file after the check: refused, the other file is never read', async (t) => {
  const w = world('swap-file'); t.after(w.cleanup);
  const proj = path.join(w.home, '.claude', 'projects', '-home-user-p');
  const tf = mkfile(path.join(proj, `${DEAD}.jsonl`), '{"a":1}\n', 45, w.now);
  const secret = mkfile(path.join(w.root, 'victim5', 'shadow'), 'SECRET\n');
  // Swap the FILE (not the folder) at the moment the copy opens it.
  const rf = racer(w.fs, ['openSync'], (p) => p.endsWith(`${DEAD}.jsonl`), () => {
    fs.renameSync(tf, `${tf}.moved`); fs.symlinkSync(secret, tf);
  });
  const c = cleanup.prepare(w.ctx({ fs: rf }));
  rf.arm();
  const r = await cleanup.compressTranscript(tf, c);
  assert.ok(rf.fired());
  assert.equal(r.ok, false, JSON.stringify(r));
  assert.equal(fs.existsSync(`${tf}.gz`), false, 'no copy of the other file was made');
  assert.equal(fs.readFileSync(secret, 'utf8'), 'SECRET\n');
});

test('a scratch base another account owns is left alone, with an error line', { skip: !isRoot && 'needs root to chown' }, async (t) => {
  const w = world('pad-owner'); t.after(w.cleanup);
  const base = path.join(w.tmp, `claude-${UID}`);
  const pad = path.join(base, '-home-user-p', DEAD);
  mkfile(path.join(pad, 'a.txt'), 100);
  ageTree(pad, 10, w.now);
  fs.chownSync(base, 12345, 12345);
  const auto = await cleanup.applySafeRules(null, w.ctx());
  assert.ok(fs.existsSync(path.join(pad, 'a.txt')), 'nothing below it was removed');
  assert.ok(auto.errors.some((e) => /not a private folder/.test(e)), JSON.stringify(auto.errors));
  fs.chownSync(base, UID, UID);
  fs.chmodSync(base, 0o777);
  const auto2 = await cleanup.applySafeRules(null, w.ctx());
  assert.ok(fs.existsSync(path.join(pad, 'a.txt')), 'a world-writable base is left too');
  assert.ok(auto2.errors.some((e) => /not a private folder/.test(e)));
});

test('a worktree is removed through the descriptor walk, then git prunes it as the repo\'s owner', { skip: !isRoot && 'needs root to chown' }, async (t) => {
  const w = world('wt-owner'); t.after(w.cleanup);
  const repo = path.join(w.home, 'src', 'app');
  fs.mkdirSync(repo, { recursive: true });
  git(repo, 'init', '-q', '-b', 'main');
  mkfile(path.join(repo, 'a.txt'), 'a');
  git(repo, 'add', 'a.txt'); git(repo, 'commit', '-qm', 'a');
  const wt = path.join(w.home, 'src', 'app-wt');
  git(repo, 'worktree', 'add', '-q', '-b', 'merged', wt);
  const seen = [];
  const exec = (cmd, args = [], opts = {}) => {
    if (cmd === 'git' && args.includes('worktree')) seen.push({ args, opts });
    return w.exec(cmd, cmd === 'git' ? ['-c', 'safe.directory=*', ...args] : args, opts);
  };
  const lookupUser = (uid) => (uid === 12345 ? { uid, gid: 777, home: '/home/other' } : null);
  const ctx = w.ctx({ exec, lookupUser });
  const r = await cleanup.scan(ctx);
  cleanup.writeReport(r, ctx);
  const it = r.items.find((i) => i.kind === 'worktree' && i.path === wt);
  assert.ok(it, JSON.stringify(r.items.map((i) => [i.kind, i.path])));
  const { results } = await cleanup.deleteItems([it.id], ctx);
  assert.equal(results[0].ok, true, JSON.stringify(results[0]));
  assert.equal(fs.existsSync(wt), false, 'the worktree is gone');
  assert.equal(seen.filter((s) => s.args.includes('remove')).length, 0, 'git worktree remove (a path-based delete) never ran');
  assert.equal(seen.filter((s) => s.args.includes('prune')).length, 1, 'git forgot it with prune');
  assert.ok(!git(repo, 'worktree', 'list').includes('app-wt'));
});

test('a .git another account planted at the top of /tmp does not protect, so switch off, all of /tmp', { skip: !isRoot && 'needs root to chown' }, async (t) => {
  const w = world('planted-git'); t.after(w.cleanup);
  const pad = path.join(w.tmp, `claude-${UID}`, '-home-user-p', DEAD);
  mkfile(path.join(pad, 'a.txt'), 100);
  ageTree(pad, 10, w.now);
  fs.chmodSync(w.tmp, 0o1777);
  git(w.tmp, 'init', '-q');
  require('node:child_process').spawnSync('chown', ['-R', '12345:12345', path.join(w.tmp, '.git')]);
  const ctx = w.ctx();
  assert.equal(cleanup.isProtected(pad, ctx), null, 'the planted .git is not the folder\'s work tree');
  await cleanup.applySafeRules(null, ctx);
  assert.equal(fs.existsSync(pad), false, 'the old scratch folder still went');
});
