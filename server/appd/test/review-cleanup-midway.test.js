'use strict';
// A nightly run whose time is up, or that is stopped, in the middle of a delete
// or of a judgement (#95).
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

test('a clean checkout in an ended session\'s scratch folder, out of time while it goes: the next run finishes it', async (t) => {
  const w = world('half-gone'); t.after(w.cleanup);
  const d = path.join(w.tmp, `claude-${UID}`, '-p', id(1));
  const repo = path.join(d, 'checkout');
  for (let i = 0; i < 60; i++) mkfile(path.join(repo, `f${String(i).padStart(2, '0')}`), 200);
  git(repo, 'init', '-q'); git(repo, 'add', '--', '.'); git(repo, 'commit', '-qm', 'x');
  fs.chmodSync(path.join(w.tmp, `claude-${UID}`), 0o700);
  ageTree(d, 30, w.now);
  const all = filesIn(d);
  // The clock moves only while something is being removed: the time is up 20 files into it.
  let gone = 0;
  const f = Object.create(w.fs);
  f.unlinkSync = (...a) => { gone++; return w.fs.unlinkSync(...a); };
  await cleanup.run(w.ctx({ fs: f, now: () => w.now + gone * 1000, settings: { budgetMs: 40_000 } }));
  const left = filesIn(d);
  assert.ok(gone > 0, 'something was removed');
  if (!left) return;   // finished, once begun
  assert.ok(left < all, 'and something was left');
  // A month of nights later, with all the time there is.
  await cleanup.run(w.ctx({ now: () => w.now + 31 * 86_400_000 }));
  assert.equal(filesIn(d), 0, `${filesIn(d)} of ${all} entries stay for good: half a checkout reads as one with uncommitted changes`);
});

test('stopped while git was asked whether a branch is there: no answer is not "no"', async (t) => {
  const w = world('no-answer'); t.after(w.cleanup);
  w.passthrough.add('du');   // as on a real server: the size comes from du, not from a walk that looks at the time
  const repo = path.join(w.home, 'work', 'repo'); const wt = path.join(w.home, 'work', 'feature');
  mkfile(path.join(repo, 'a'), 'a\n'); git(repo, 'init', '-q', '-b', 'main'); git(repo, 'add', 'a'); git(repo, 'commit', '-qm', 'a');
  git(repo, 'worktree', 'add', '-q', '-b', 'feature', wt);
  mkfile(path.join(wt, 'b'), 'b\n'); git(wt, 'add', 'b'); git(wt, 'commit', '-qm', 'not merged');
  const listed = (r) => r.items.filter((i) => i.kind === 'worktree').map((i) => i.detail || i.why || JSON.stringify(i));
  assert.deepEqual(listed(await cleanup.run(w.ctx())), [], 'not listed on a quiet night: its branch is not merged');
  // The service manager's SIGTERM goes to every process of the unit: git ends with it, and says nothing.
  let stop = false;
  const exec = (cmd, args, o) => {
    if (cmd === 'git' && args.includes('refs/heads/feature') && !stop) { stop = true; return { status: null, signal: 'SIGTERM', stdout: '', stderr: '' }; }
    return w.exec(cmd, args, o);
  };
  const r = await cleanup.run(w.ctx({ exec, stopped: () => stop }));
  assert.ok(stop, 'it was asked');
  assert.deepEqual(listed(r), [], 'offered for deletion on an answer that never came');
});
