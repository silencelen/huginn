'use strict';
// What a cleanup makes of a command that was ended, or that failed, and of a
// removal that is stopped in the middle (#95): no answer is never "no", a
// removal is finished or not begun, and what a kill leaves is no checkout.
//
// SAFETY: test/cleanup-world.js. Every path is in a temp-dir world.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const cleanup = require('../lib/cleanup');
const { world, mkfile, ageTree, git, UID } = require('./cleanup-world');

const id = (n) => `aaaaaaaa-bbbb-4ccc-8ddd-${String(n).padStart(12, '0')}`;
const filesIn = (d) => (fs.existsSync(d) ? fs.readdirSync(d, { recursive: true }).length : 0);

/** An ended session's old scratch folder with a clean checkout of [files] in it. */
function scratchCheckout(w, n, files) {
  const d = path.join(w.tmp, `claude-${UID}`, '-p', id(n)); const repo = path.join(d, 'checkout');
  for (let i = 0; i < files; i++) mkfile(path.join(repo, `f${String(i).padStart(2, '0')}`), 200);
  git(repo, 'init', '-q'); git(repo, 'add', '--', '.'); git(repo, 'commit', '-qm', 'x');
  fs.chmodSync(path.join(w.tmp, `claude-${UID}`), 0o700);
  ageTree(d, 30, w.now);
  return d;
}
/** A repository with a linked worktree on `feature`, one commit ahead of main, or [merged]. */
function withWorktree(w, merged) {
  const repo = path.join(w.home, 'work', 'repo'); const wt = path.join(w.home, 'work', 'feature');
  mkfile(path.join(repo, 'a'), 'a\n'); git(repo, 'init', '-q', '-b', 'main'); git(repo, 'add', 'a'); git(repo, 'commit', '-qm', 'a');
  git(repo, 'worktree', 'add', '-q', '-b', 'feature', wt);
  mkfile(path.join(wt, 'b'), 'b\n'); git(wt, 'add', 'b'); git(wt, 'commit', '-qm', 'b');
  if (merged) git(repo, 'merge', '-q', 'feature');
  return { repo, wt };
}
const worktrees = (r) => r.items.filter((i) => i.kind === 'worktree');

test('stopped in the middle of a removal: it is finished, and nothing else is begun', async (t) => {
  const w = world('finish'); t.after(w.cleanup);
  const a = scratchCheckout(w, 1, 40); const b = scratchCheckout(w, 2, 40);
  let gone = 0; let clock = w.now;
  const f = Object.create(w.fs);
  f.unlinkSync = (...x) => { gone++; clock += 100; return w.fs.unlinkSync(...x); };
  await cleanup.run(w.ctx({ fs: f, now: () => clock, stopped: () => gone >= 10 }));
  assert.deepEqual([filesIn(a) === 0, filesIn(b) === 0].sort(), [false, true]);
  assert.equal(git(path.join(filesIn(a) ? a : b, 'checkout'), 'status', '--porcelain'), '', 'the other one is whole');
});

test('one that would take too long after a stop, or is killed: what is left is a plain folder, and the next runs take it', async (t) => {
  for (const [how, perFile] of [['slow', 3000], ['killed', 0]]) {
    const w = world(`left-${how}`); t.after(w.cleanup);
    const d = scratchCheckout(w, 1, 60);
    let gone = 0; let clock = w.now;
    const f = Object.create(w.fs);
    f.unlinkSync = (...x) => {
      if (how === 'killed' && gone >= 10) throw new Error('killed here');
      gone++; clock += perFile; return w.fs.unlinkSync(...x);
    };
    f.rmdirSync = (...x) => { if (how === 'killed' && gone >= 10) throw new Error('killed here'); return w.fs.rmdirSync(...x); };
    await cleanup.run(w.ctx({ fs: f, now: () => clock, stopped: () => how === 'slow' && gone >= 10 }));
    const left = filesIn(d);
    assert.ok(gone >= 10 && left > 0, `${how}: something is left`);
    assert.equal(fs.existsSync(path.join(d, 'checkout', '.git')), false, how);
    await cleanup.run(w.ctx({ now: () => w.now + 31 * 86_400_000 }));
    assert.equal(filesIn(d), 0, how);
  }
});

test('any end of git but its own two answers keeps the worktree, whichever question it was', async (t) => {
  const w = world('ends'); t.after(w.cleanup);
  withWorktree(w, false);
  // A second branch that `feature` IS merged into: taken for the default one, it would list the worktree.
  git(path.join(w.home, 'work', 'repo'), 'branch', 'master', 'feature');
  w.passthrough.add('du');
  assert.deepEqual(worktrees(await cleanup.run(w.ctx())), [], 'not merged into main');
  for (const end of [{ status: null, signal: 'SIGTERM' }, { status: null, signal: 'SIGKILL' }, { status: 128 }, { status: 129 }, { status: null, error: Object.assign(new Error('x'), { code: 'ETIMEDOUT' }) }, { status: null, error: Object.assign(new Error('x'), { code: 'EAGAIN' }) }]) {
    for (const asked of ['refs/heads/feature', 'refs/heads/main', 'symbolic-ref', 'merge-base', 'status', 'list', '--git-dir']) {
      let n = 0;
      const exec = (cmd, args, o) => (cmd === 'git' && args.includes(asked) ? (n++, { stdout: '', stderr: '', ...end }) : w.exec(cmd, args, o));
      assert.deepEqual(worktrees(await cleanup.run(w.ctx({ exec }))), [], `${asked}: ${JSON.stringify(end)}`);
    }
  }
});

test('right before the deletion the branch is asked about again', async (t) => {
  const w = world('again'); t.after(w.cleanup);
  const { repo, wt } = withWorktree(w, true);
  w.passthrough.add('du');
  const [item] = worktrees(await cleanup.run(w.ctx()));
  assert.match(item.detail, /merged into main/);
  // Git ended by a signal, then a commit more on the branch: both keep it.
  const killed = (cmd, args, o) => (cmd === 'git' && args.includes('merge-base') ? { status: null, signal: 'SIGTERM', stdout: '', stderr: '' } : w.exec(cmd, args, o));
  let r = await cleanup.deleteItems([item.id], w.ctx({ exec: killed }));
  assert.match(r.results[0].error, /not merged, or git could not say/);
  git(wt, 'commit', '--allow-empty', '-qm', 'c');
  r = await cleanup.deleteItems([item.id], w.ctx());
  assert.match(r.results[0].error, /not merged, or git could not say/);
  assert.ok(fs.existsSync(path.join(wt, 'b')));
  git(repo, 'merge', '-q', 'feature');
  r = await cleanup.deleteItems([item.id], w.ctx());
  assert.equal(r.results[0].ok, true, JSON.stringify(r.results));
  assert.equal(fs.existsSync(wt), false);
});

test('a folder that cannot be read is not old: something new may be in it', async (t) => {
  const w = world('unread'); t.after(w.cleanup);
  const d = path.join(w.home, '.claude', 'debug', 'run');
  mkfile(path.join(d, 'old'), 10, 90, w.now); mkfile(path.join(d, 'sub', 'new'), 10, 0, w.now);
  const old = new Date(w.now - 90 * 86_400_000);
  for (const p of [path.join(d, 'sub'), d]) fs.utimesSync(p, old, old);
  const f = Object.create(w.fs);
  f.readdirSync = (p, ...x) => { if (String(p).endsWith('/sub')) throw Object.assign(new Error('EIO'), { code: 'EIO' }); return w.fs.readdirSync(p, ...x); };
  await cleanup.run(w.ctx({ fs: f }));
  assert.ok(fs.existsSync(path.join(d, 'old')) && fs.existsSync(path.join(d, 'sub', 'new')));
});
