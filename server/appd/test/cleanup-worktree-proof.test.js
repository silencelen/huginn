'use strict';
// lib/cleanup's worktree items: `git worktree list` runs as the listing repo's
// owner, so the paths it prints are that owner's word. A forged entry can name
// anybody's clean repository; root must delete only a real linked worktree of
// the repository that listed it, and never a nested repository's history.
//
// SAFETY: every mutation goes through the world's guard fs; git passes through
// to the real binary on the world's own repos.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const { world, mkfile, git } = require('./cleanup-world');
const cleanup = require('../lib/cleanup');

const isRoot = typeof process.getuid === 'function' && process.getuid() === 0;

function repoWithCommit(dir, files = { 'a.txt': 'a' }) {
  fs.mkdirSync(dir, { recursive: true });
  git(dir, 'init', '-q', '-b', 'main');
  for (const [n, b] of Object.entries(files)) mkfile(path.join(dir, n), b);
  git(dir, 'add', '-A'); git(dir, 'commit', '-qm', 'first');
  return dir;
}

/** Makes [repo] list [target] as a linked worktree on a branch already merged into main. */
function forgeEntry(repo, target) {
  git(repo, 'branch', 'feat');
  const wd = path.join(repo, '.git', 'worktrees', 'fake');
  fs.mkdirSync(wd, { recursive: true });
  fs.writeFileSync(path.join(wd, 'gitdir'), `${path.join(target, '.git')}\n`);
  fs.writeFileSync(path.join(wd, 'HEAD'), 'ref: refs/heads/feat\n');
  fs.writeFileSync(path.join(wd, 'commondir'), '../..\n');
}

test('a forged worktree entry naming another clean repository is never listed, and a forged item for it is refused', async (t) => {
  const w = world('wt-forge'); t.after(w.cleanup);
  const attacker = repoWithCommit(path.join(w.home, 'src', 'mine'));
  const victim = repoWithCommit(path.join(w.tmp, 'vrepo'), { 'a.txt': 'a', '.gitignore': 'data.db\n' });
  mkfile(path.join(victim, 'data.db'), 'precious');
  forgeEntry(attacker, victim);
  assert.ok(git(attacker, 'worktree', 'list', '--porcelain').includes(victim), 'git does list it');
  const ctx = w.ctx();
  const r = await cleanup.scan(ctx);
  assert.equal(r.items.filter((i) => i.kind === 'worktree').length, 0, JSON.stringify(r.items.filter((i) => i.kind === 'worktree')));
  // The report itself forged (it is root-only, but the delete must not trust it either).
  r.items.push({ id: cleanup.itemId('worktree', victim), kind: 'worktree', title: 'x', path: victim, repo: attacker, bytes: 10 ** 9, ageDays: 9, detail: '', canCompress: false });
  cleanup.writeReport(r, ctx);
  const { results } = await cleanup.deleteItems([cleanup.itemId('worktree', victim)], ctx);
  assert.equal(results[0].ok, false);
  assert.match(results[0].error, /not a linked worktree/);
  assert.equal(fs.readFileSync(path.join(victim, 'data.db'), 'utf8'), 'precious');
  assert.ok(fs.existsSync(path.join(victim, '.git', 'HEAD')));
});

test("another repository's REAL linked worktree, named by a forged entry, is refused", async (t) => {
  const w = world('wt-forge2'); t.after(w.cleanup);
  const attacker = repoWithCommit(path.join(w.home, 'src', 'mine'));
  const vrepo = repoWithCommit(path.join(w.home, 'src', 'theirs'));
  const vwt = path.join(w.home, 'src', 'theirs-wt');
  git(vrepo, 'worktree', 'add', '-q', '-b', 'side', vwt);
  // Unmerged work on its branch: its own repository would never list it.
  mkfile(path.join(vwt, 'b.txt'), 'b'); git(vwt, 'add', 'b.txt'); git(vwt, 'commit', '-qm', 'unpushed');
  forgeEntry(attacker, vwt);
  const ctx = w.ctx();
  const r = await cleanup.scan(ctx);
  const listed = r.items.filter((i) => i.kind === 'worktree' && i.repo === attacker);
  assert.equal(listed.length, 0, JSON.stringify(listed));
  r.items.push({ id: cleanup.itemId('worktree', vwt), kind: 'worktree', title: 'x', path: vwt, repo: attacker, bytes: 10 ** 9, ageDays: 9, detail: '', canCompress: false });
  cleanup.writeReport(r, ctx);
  const { results } = await cleanup.deleteItems([cleanup.itemId('worktree', vwt)], ctx);
  assert.equal(results[0].ok, false);
  assert.match(results[0].error, /not the one that lists it|not a linked worktree/);
  assert.ok(fs.existsSync(path.join(vwt, 'b.txt')), 'the unmerged work is untouched');
});

test('a nested repository inside a worktree keeps its .git; the worktree is reported as partly kept', async (t) => {
  const w = world('wt-nested'); t.after(w.cleanup);
  const repo = repoWithCommit(path.join(w.home, 'src', 'app'), { 'a.txt': 'a', '.gitignore': 'vendor/\n' });
  const wt = path.join(w.home, 'src', 'app-wt');
  git(repo, 'worktree', 'add', '-q', '-b', 'merged', wt);
  const nested = repoWithCommit(path.join(wt, 'vendor', 'lib'));
  const ctx = w.ctx();
  const r = await cleanup.scan(ctx);
  cleanup.writeReport(r, ctx);
  const it = r.items.find((i) => i.kind === 'worktree' && i.path === wt);
  assert.ok(it, 'the clean merged worktree is listed');
  const { results } = await cleanup.deleteItems([it.id], ctx);
  assert.equal(results[0].ok, false, JSON.stringify(results[0]));
  assert.match(results[0].error, /part was kept/);
  assert.ok(fs.existsSync(path.join(nested, '.git', 'HEAD')), 'the nested history is untouched');
  assert.equal(fs.existsSync(path.join(wt, 'a.txt')), false, 'the rest of the worktree went');
});

test('a worktree with submodules is not listed', async (t) => {
  const w = world('wt-submod'); t.after(w.cleanup);
  const repo = repoWithCommit(path.join(w.home, 'src', 'app'), { 'a.txt': 'a', '.gitmodules': '[submodule "x"]\n\tpath = x\n\turl = ./x\n' });
  const wt = path.join(w.home, 'src', 'app-wt');
  git(repo, 'worktree', 'add', '-q', '-b', 'merged', wt);
  const r = await cleanup.scan(w.ctx());
  assert.equal(r.items.filter((i) => i.kind === 'worktree').length, 0);
});

test("a .git another account owns BELOW a root keeps the tree (it may be that account's work)", { skip: !isRoot && 'needs root to chown' }, (t) => {
  const w = world('git-other'); t.after(w.cleanup);
  const proj = path.join(w.tmp, 'build');
  repoWithCommit(proj);
  const big = mkfile(path.join(proj, 'src', 'big.bin'), 80 * 1024, 10, w.now);
  require('node:child_process').spawnSync('chown', ['-R', '12345:12345', path.join(proj, '.git')]);
  const why = cleanup.isProtected(big, w.ctx());
  assert.match(String(why), /belongs to another account/);
});

test("another account's files inside an item are left whole: root deletes no more than the item's owner could", { skip: !isRoot && 'needs root to chown' }, (t) => {
  const w = world('owner-rule'); t.after(w.cleanup);
  const cache = path.join(w.home, '.cache', 'tool');
  mkfile(path.join(cache, 'mine.bin'), 2048);
  const theirs = mkfile(path.join(cache, 'shared', 'vdata', 'precious.txt'), 'keep');
  require('node:child_process').spawnSync('chown', ['-R', '12345:12345', path.join(cache, 'shared', 'vdata')]);
  const acc = cleanup._removeTree(cache, cleanup.prepare(w.ctx()));
  assert.equal(fs.readFileSync(theirs, 'utf8'), 'keep');
  assert.equal(fs.existsSync(path.join(cache, 'mine.bin')), false, 'the owner\'s own files went');
  assert.ok(acc.kept >= 1);
});

test("a repo's own status.showUntrackedFiles=no does not make a worktree with untracked work look clean", async (t) => {
  const w = world('wt-untracked'); t.after(w.cleanup);
  const repo = repoWithCommit(path.join(w.home, 'src', 'app'));
  const wt = path.join(w.home, 'src', 'app-wt');
  git(repo, 'worktree', 'add', '-q', '-b', 'merged', wt);
  git(repo, 'config', 'status.showUntrackedFiles', 'no');
  mkfile(path.join(wt, 'new-work.txt'), 'unsaved');
  const r = await cleanup.scan(w.ctx());
  assert.equal(r.items.filter((i) => i.kind === 'worktree').length, 0);
});

test('a forged worktree entry does not hide a folder from the large-file scan', async (t) => {
  const w = world('wt-hide'); t.after(w.cleanup);
  const attacker = repoWithCommit(path.join(w.home, 'src', 'mine'));
  const hidden = path.join(w.tmp, 'x');
  const big = mkfile(path.join(hidden, 'huge.bin'), 80 * 1024, 10, w.now);
  repoWithCommit(hidden);
  require('node:child_process').spawnSync('touch', ['-d', '@' + Math.floor((w.now - 10 * 86400000) / 1000), big]);
  forgeEntry(attacker, hidden);
  const r = await cleanup.scan(w.ctx());
  assert.ok(r.items.some((i) => i.kind === 'big_file' && i.path === big), JSON.stringify(r.items.map((i) => [i.kind, i.path])));
});

test('a forged report item whose listing repo is reached through a link is refused', async (t) => {
  const w = world('wt-repolink'); t.after(w.cleanup);
  const repo = repoWithCommit(path.join(w.root, 'elsewhere', 'theirs'));
  const wt = path.join(w.tmp, 'theirs-wt');
  git(repo, 'worktree', 'add', '-q', '-b', 'merged', wt);
  fs.mkdirSync(path.join(w.home, 'src'), { recursive: true });
  fs.symlinkSync(repo, path.join(w.home, 'src', 'B2'));
  const ctx = w.ctx();
  const r = await cleanup.scan(ctx);
  r.items.push({ id: cleanup.itemId('worktree', wt), kind: 'worktree', title: 'x', path: wt, repo: path.join(w.home, 'src', 'B2'), bytes: 10 ** 9, ageDays: 9, detail: '', canCompress: false });
  cleanup.writeReport(r, ctx);
  const { results } = await cleanup.deleteItems([cleanup.itemId('worktree', wt)], ctx);
  assert.equal(results[0].ok, false);
  assert.match(results[0].error, /not a folder in the home/);
  assert.ok(fs.existsSync(path.join(wt, 'a.txt')));
});

test('a git directory under another name inside a worktree keeps its history', async (t) => {
  const w = world('wt-bare'); t.after(w.cleanup);
  const repo = repoWithCommit(path.join(w.home, 'src', 'app'), { 'a.txt': 'a', '.gitignore': 'vendor/\n' });
  const wt = path.join(w.home, 'src', 'app-wt');
  git(repo, 'worktree', 'add', '-q', '-b', 'merged', wt);
  fs.mkdirSync(path.join(wt, 'vendor'), { recursive: true });
  git(path.join(wt, 'vendor'), 'init', '-q', '--bare', 'foo.git');
  const ctx = w.ctx();
  const r = await cleanup.scan(ctx);
  cleanup.writeReport(r, ctx);
  const it = r.items.find((i) => i.kind === 'worktree' && i.path === wt);
  assert.ok(it);
  await cleanup.deleteItems([it.id], ctx);
  assert.ok(fs.existsSync(path.join(wt, 'vendor', 'foo.git', 'HEAD')), 'the bare repository is untouched');
});
