'use strict';
// lib/cleanup: the scan on a real server - du and find through ctx.exec, a
// slice of the budget per phase, and phasesMs in the report. The attack list of
// order B4 first.
//
// SAFETY: the temp-dir world of cleanup-world.js (guard fs, exec stub). The only
// real binaries run here are git and, where a test opts in, du and find - both
// read-only, both pointed at the world's own dirs.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const { world, mkfile, ageTree, git, DAY } = require('./cleanup-world');
const cleanup = require('../lib/cleanup');

const DEAD = 'aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee';
const SCAN_PHASES = ['disk', 'claude_settings', 'coredump', 'docker', 'archives', 'transcripts', 'worktrees', 'caches', 'big_files', 'big_files_tmp', 'verify'];
const timedOut = () => ({ status: null, signal: 'SIGTERM', stdout: '', stderr: '', error: Object.assign(new Error('spawnSync ETIMEDOUT'), { code: 'ETIMEDOUT' }) });
const missing = (cmd) => () => ({ status: null, stdout: '', stderr: '', error: Object.assign(new Error(`spawnSync ${cmd} ENOENT`), { code: 'ENOENT' }) });

/** A world with a bit of everything the slow phases look at. */
function furnish(w) {
  for (let i = 0; i < 20; i++) mkfile(path.join(w.home, '.gradle', 'caches', 'modules-2', `m${i % 4}`, `f${i}.jar`), 8 * 1024, 20, w.now);
  mkfile(path.join(w.home, '.gradle', 'wrapper', 'dists', 'gradle-9', 'g.zip'), 120 * 1024, 20, w.now);
  for (let i = 0; i < 10; i++) mkfile(path.join(w.home, '.cache', 'big', `c${i}`), 10 * 1024, 15, w.now);
  mkfile(path.join(w.home, '.cache', 'small', 'c'), 1024, 15, w.now);
  mkfile(path.join(w.home, 'media', 'old.iso'), 80 * 1024, 10, w.now);
  mkfile(path.join(w.home, 'media', 'new.iso'), 80 * 1024, 1, w.now);
  mkfile(path.join(w.vartmp, 'dump.bin'), 90 * 1024, 30, w.now);
  mkfile(path.join(w.home, '.claude', 'projects', '-p', `${DEAD}.jsonl`), 2000, 10, w.now);
  ageTree(path.join(w.home, '.gradle'), 20, w.now);
  ageTree(path.join(w.home, '.cache'), 15, w.now);
}

function errs(r) { return JSON.stringify(r.errors); }

// ---------------------------------------------------------------- attacks

test('du missing: the cache sizes come from the Node walk, the same as before', async (t) => {
  const w = world('du-missing'); t.after(w.cleanup);
  furnish(w);
  const a = await cleanup.scan(w.ctx());                          // which('du') is null
  w.installed.add('du'); w.responses.du = missing('du');          // there, but the spawn says ENOENT
  const b = await cleanup.scan(w.ctx());
  for (const r of [a, b]) {
    const caches = r.items.filter((i) => i.kind === 'cache').map((i) => i.path).sort();
    assert.deepEqual(caches, [path.join(w.home, '.cache', 'big'), path.join(w.home, '.gradle', 'caches'), path.join(w.home, '.gradle', 'wrapper', 'dists')], errs(r));
    assert.deepEqual(r.errors, []);
  }
  assert.deepEqual(a.items.map((i) => [i.id, i.bytes]), b.items.map((i) => [i.id, i.bytes]));
});

test('du times out: the caches phase is incomplete and names itself; every other phase still lists its items', async (t) => {
  const w = world('du-timeout'); t.after(w.cleanup);
  furnish(w);
  w.installed.add('du'); w.responses.du = timedOut;
  const r = await cleanup.scan(w.ctx({ now: Date.now }));
  assert.ok(r.errors.some((e) => /^Incomplete: caches\b/.test(e)), errs(r));
  assert.equal(r.errors.filter((e) => /^Incomplete:/.test(e)).length, 1, errs(r));
  assert.ok(!r.errors.some((e) => /scan stopped after/.test(e)), errs(r));
  assert.ok(r.items.some((i) => i.kind === 'big_file' && i.path === path.join(w.home, 'media', 'old.iso')), 'big files still scanned');
  assert.ok(r.items.some((i) => i.kind === 'transcripts'), 'transcripts still scanned');
  assert.ok(!r.items.some((i) => i.kind === 'cache' && i.bytes === 0), 'a timed-out size is not listed as 0');
});

test('find times out: large files is incomplete; caches and transcripts are complete', async (t) => {
  const w = world('find-timeout'); t.after(w.cleanup);
  furnish(w);
  w.installed.add('find'); w.responses.find = timedOut;
  const r = await cleanup.scan(w.ctx({ now: Date.now }));
  assert.ok(r.errors.some((e) => /^Incomplete: large files\b/.test(e)), errs(r));
  assert.ok(r.errors.every((e) => /^Incomplete: large files\b/.test(e)), errs(r));
  assert.equal(r.items.filter((i) => i.kind === 'cache').length, 3);
  assert.ok(r.items.some((i) => i.kind === 'transcripts'));
});

test('one slow phase uses up only its own slice: the phases after it get theirs', async (t) => {
  const w = world('slice'); t.after(w.cleanup);
  furnish(w);
  let tick = w.now;
  w.installed.add('du');
  // Every du takes "100 s" of a 200 s budget, so the caches phase overruns.
  w.responses.du = (args) => {
    tick += 100_000;
    const dir = args[args.length - 1];
    return { status: 0, stdout: `${200 * 1024}\t${Math.floor((w.now - 20 * DAY) / 1000)}\t${dir}\n`, stderr: '' };
  };
  const r = await cleanup.scan(w.ctx({ now: () => tick, settings: { budgetMs: 200_000 } }));
  assert.ok(r.errors.some((e) => /^Incomplete: caches\b/.test(e)), errs(r));
  assert.ok(r.items.some((i) => i.kind === 'big_file' && i.path === path.join(w.home, 'media', 'old.iso')), `large files had its own slice: ${errs(r)}`);
});

test('a find hit in a protected or credential dir, through a symlink, or outside the roots is dropped', async (t) => {
  const w = world('find-hostile'); t.after(w.cleanup);
  const good = mkfile(path.join(w.home, 'media', 'old.iso'), 80 * 1024, 10, w.now);
  const ssh = mkfile(path.join(w.home, '.ssh', 'big.bin'), 80 * 1024, 10, w.now);
  const outside = mkfile(path.join(w.root, 'outside', 'big.bin'), 80 * 1024, 10, w.now);
  fs.symlinkSync(path.join(w.root, 'outside'), path.join(w.home, 'link'));
  const kept = mkfile(path.join(w.home, 'keepme', 'big.bin'), 80 * 1024, 10, w.now);
  fs.mkdirSync(path.join(w.dataDir, 'cleanup'), { recursive: true });
  fs.writeFileSync(path.join(w.dataDir, 'cleanup', 'keep'), `${path.join(w.home, 'keepme')}\n`);
  const nm = mkfile(path.join(w.home, 'app', 'node_modules', 'x', 'big.bin'), 80 * 1024, 10, w.now);
  const young = mkfile(path.join(w.home, 'media', 'young.iso'), 80 * 1024, 1, w.now);
  const small = mkfile(path.join(w.home, 'media', 'small.iso'), 1024, 10, w.now);
  const claude = mkfile(path.join(w.home, '.claude', 'big.bin'), 80 * 1024, 10, w.now);
  w.installed.add('find');
  const hits = [good, ssh, path.join(w.home, 'link', 'big.bin'), outside, kept, nm, young, small, claude,
    '/etc/shadow', 'relative/path', path.join(w.home, 'media', '..', '..', '..', 'outside', 'big.bin'), path.join(w.home, 'gone.iso'), ''];
  w.responses.find = (args) => (args[0] === w.home ? { status: 0, stdout: `${hits.join('\0')}\0`, stderr: '' } : { status: 0, stdout: '', stderr: '' });
  const r = await cleanup.scan(w.ctx());
  assert.deepEqual(r.items.filter((i) => i.kind === 'big_file').map((i) => i.path), [good], errs(r));
  assert.ok(w.calls.some((c) => c[0] === 'find' && c.includes('-print0') && c.includes('-xdev')), JSON.stringify(w.calls));
});

test('a file name with a newline in it survives the real find -print0', async (t) => {
  const w = world('find-nl'); t.after(w.cleanup);
  const odd = mkfile(path.join(w.home, 'media', 'two\nlines.iso'), 80 * 1024, 10, w.now);
  const plain = mkfile(path.join(w.vartmp, 'plain.bin'), 80 * 1024, 10, w.now);
  mkfile(path.join(w.home, 'proj', 'node_modules', 'big.bin'), 80 * 1024, 10, w.now);
  mkfile(path.join(w.home, 'proj', '.git', 'big.pack'), 80 * 1024, 10, w.now);
  mkfile(path.join(w.home, '.cache', 'big', 'blob'), 80 * 1024, 10, w.now);
  mkfile(path.join(w.home, '.claude', 'projects', '-p', 'big.bin'), 80 * 1024, 10, w.now);
  mkfile(path.join(w.home, '.aws', 'big.bin'), 80 * 1024, 10, w.now);
  mkfile(path.join(w.home, 'we[ir]d*dir', 'big.bin'), 80 * 1024, 10, w.now);
  w.passthrough.add('find');
  const r = await cleanup.scan(w.ctx({ now: Date.now }));
  const big = r.items.filter((i) => i.kind === 'big_file').map((i) => i.path).sort();
  assert.deepEqual(big, [odd, plain, path.join(w.home, 'we[ir]d*dir', 'big.bin')].sort(), errs(r));
  assert.ok(w.calls.some((c) => c[0] === 'find'), 'the real find ran');
  assert.deepEqual(r.errors, []);
});

test('phasesMs: every phase timed, and they add up to no more than durationMs', async (t) => {
  const w = world('phases'); t.after(w.cleanup);
  furnish(w);
  w.passthrough.add('du'); w.passthrough.add('find');
  const r = await cleanup.scan(w.ctx({ now: Date.now }));
  assert.equal(typeof r.phasesMs, 'object');
  assert.deepEqual(Object.keys(r.phasesMs).sort(), [...SCAN_PHASES].sort());
  for (const [k, v] of Object.entries(r.phasesMs)) assert.ok(Number.isInteger(v) && v >= 0, `${k}=${v}`);
  const sum = Object.values(r.phasesMs).reduce((s, v) => s + v, 0);
  assert.ok(sum <= r.durationMs + 5, `${sum} > ${r.durationMs}`);
  // run: the safe rules are timed too, and durationMs covers them
  const out = await cleanup.run(w.ctx({ now: Date.now }));
  for (const k of ['scratchpads', 'claude_debug', 'uploads', 'tool_caches', 'logs', 'watch_replays', ...SCAN_PHASES]) {
    assert.ok(Number.isInteger(out.phasesMs[k]), k);
  }
  const sum2 = Object.values(out.phasesMs).reduce((s, v) => s + v, 0);
  assert.ok(sum2 <= out.durationMs + 5, `${sum2} > ${out.durationMs}`);
  assert.deepEqual(cleanup.readReport(w.ctx()).phasesMs, out.phasesMs, 'phasesMs is in the stored report');
});

test('ids, kinds and sizes are the same with du + find as with the old Node walk', async (t) => {
  const w = world('parity'); t.after(w.cleanup);
  furnish(w);
  mkfile(path.join(w.home, 'proj', 'node_modules', 'big.bin'), 80 * 1024, 10, w.now);
  mkfile(path.join(w.home, '.claude', 'projects', '-p', 'big.bin'), 80 * 1024, 10, w.now);
  // a merged worktree: an item, sized
  const repo = path.join(w.home, 'repo');
  fs.mkdirSync(repo, { recursive: true });
  git(repo, 'init', '-q', '-b', 'main'); mkfile(path.join(repo, 'a'), 'a'); git(repo, 'add', 'a'); git(repo, 'commit', '-qm', 'a');
  git(repo, 'branch', 'done');
  git(repo, 'worktree', 'add', '-q', path.join(w.home, 'wt-done'), 'done');
  mkfile(path.join(w.home, 'wt-done', 'big.iso'), 80 * 1024, 10, w.now);   // untracked: makes it dirty...
  fs.appendFileSync(path.join(repo, '.git', 'info', 'exclude'), '*.iso\n');   // ...unless excluded
  const old = await cleanup.scan(w.ctx());
  w.passthrough.add('du'); w.passthrough.add('find');
  const neu = await cleanup.scan(w.ctx());
  const view = (r) => r.items.map((i) => `${i.kind} ${i.id} ${i.bytes} ${i.ageDays} ${i.path}`).sort();
  assert.ok(old.items.some((i) => i.kind === 'worktree'), `the worktree is listed: ${errs(old)}`);
  assert.ok(w.calls.some((c) => c[0] === 'du') && w.calls.some((c) => c[0] === 'find'), 'the new scan used du and find');
  assert.deepEqual(view(neu), view(old));
  assert.deepEqual(neu.errors, old.errors);
});

test('git status runs only for a worktree the cheap checks kept, each call with a timeout', async (t) => {
  const w = world('wt-status'); t.after(w.cleanup);
  const repo = path.join(w.home, 'repo');
  fs.mkdirSync(repo, { recursive: true });
  git(repo, 'init', '-q', '-b', 'main'); mkfile(path.join(repo, 'a'), 'a'); git(repo, 'add', 'a'); git(repo, 'commit', '-qm', 'a');
  git(repo, 'branch', 'merged');
  git(repo, 'checkout', '-qb', 'open'); mkfile(path.join(repo, 'b'), 'b'); git(repo, 'add', 'b'); git(repo, 'commit', '-qm', 'b');
  git(repo, 'checkout', '-q', 'main');
  const wtMerged = path.join(w.home, 'wt-merged'); const wtOpen = path.join(w.home, 'wt-open');
  git(repo, 'worktree', 'add', '-q', wtMerged, 'merged');
  git(repo, 'worktree', 'add', '-q', wtOpen, 'open');
  const gitCalls = [];
  const ctx = w.ctx();
  const exec = ctx.exec;
  ctx.exec = (cmd, args, opts = {}) => { if (cmd === 'git') gitCalls.push({ args, opts }); return exec(cmd, args, opts); };
  const r = await cleanup.scan(ctx);
  const statusFor = (d) => gitCalls.filter((c) => c.args.includes('status') && c.args[c.args.indexOf('-C') + 1] === d);
  assert.equal(statusFor(wtOpen).length, 0, 'an unmerged branch is ruled out before any git status');
  assert.ok(statusFor(wtMerged).length >= 1);
  for (const c of gitCalls) assert.ok(Number.isFinite(c.opts.timeoutMs) && c.opts.timeoutMs > 0 && c.opts.timeoutMs <= 60_000, JSON.stringify(c));
  assert.deepEqual(r.items.filter((i) => i.kind === 'worktree').map((i) => i.path), [wtMerged]);
});

test('a /tmp too big to search in time costs only its own phase: the home is answered in full', async (t) => {
  const w = world('tmp-slow'); t.after(w.cleanup);
  furnish(w);
  w.passthrough.add('find');
  const real = w.exec;
  const ctx = w.ctx({ now: Date.now });
  ctx.exec = (cmd, args, opts) => (cmd === 'find' && args[0] !== w.home ? timedOut() : real(cmd, args, opts));
  const r = await cleanup.scan(ctx);
  assert.deepEqual(r.errors.filter((e) => /^Incomplete:/.test(e)).map((e) => e.split(' - ')[0]), ['Incomplete: large files in the temp folders'], errs(r));
  assert.ok(r.items.some((i) => i.kind === 'big_file' && i.path === path.join(w.home, 'media', 'old.iso')));
  assert.ok(!r.items.some((i) => i.path === path.join(w.vartmp, 'dump.bin')));
  assert.equal(typeof r.phasesMs.big_files_tmp, 'number');
});

test('the temp folders are searched only tmpMaxDepth deep (default 3); the home has no such limit', async (t) => {
  const w = world('tmp-depth'); t.after(w.cleanup);
  const shallow = mkfile(path.join(w.vartmp, 'a', 'b', 'shallow.bin'), 80 * 1024, 10, w.now);      // depth 3
  mkfile(path.join(w.vartmp, 'a', 'b', 'c', 'deep.bin'), 80 * 1024, 10, w.now);                    // depth 4
  const homeDeep = mkfile(path.join(w.home, 'a', 'b', 'c', 'd', 'deep.bin'), 80 * 1024, 10, w.now); // depth 5
  w.passthrough.add('find');
  const r = await cleanup.scan(w.ctx({ now: Date.now }));
  const big = r.items.filter((i) => i.kind === 'big_file').map((i) => i.path).sort();
  assert.deepEqual(big, [shallow, homeDeep].sort(), errs(r));
  const tmpFind = w.calls.find((c) => c[0] === 'find' && c[1] === w.vartmp);
  assert.ok(tmpFind && tmpFind.includes('-maxdepth') && tmpFind[tmpFind.indexOf('-maxdepth') + 1] === '3', 'find on the temp root carries -maxdepth 3');
  const homeFind = w.calls.find((c) => c[0] === 'find' && c[1] === w.home);
  assert.ok(homeFind && !homeFind.includes('-maxdepth'), 'no depth limit on the home');
});
