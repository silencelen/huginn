'use strict';
// lib/cleanup when the home, or a folder it works in, belongs to ANOTHER account
// (HUGINN_HOME set to a person's own home while appd runs as root), and when a
// folder it walks is reached through a symlink. Root must never run a tool with
// that account's HOME or environment (their config would run their code as
// root), and must never delete anything a link leads it to.
//
// SAFETY: every mutation goes through the world's guard fs; exec is the world's
// stub (git passes through to the real binary on the world's own repos).

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const zlib = require('node:zlib');
const { world, mkfile, ageTree, age, git, UID } = require('./cleanup-world');
const cleanup = require('../lib/cleanup');

const DEAD = 'aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee';
const isRoot = typeof process.getuid === 'function' && process.getuid() === 0;
const OTHER = 12345;
const OTHER_GID = 777;       // the account's own group, from its passwd entry
const FOLDER_GID = 4;        // a group the account is NOT in (adm on Debian)
/** The passwd answer for OTHER only: any other uid has no account. */
const lookupUser = (uid) => (uid === OTHER ? { uid, gid: OTHER_GID, home: '/home/other' } : null);

function recording(w) {
  const seen = [];
  const exec = (cmd, args = [], opts = {}) => {
    seen.push({ cmd, args, opts });
    return w.exec(cmd, cmd === 'git' ? ['-c', 'safe.directory=*', ...args] : args, opts);
  };
  return { seen, exec };
}

test('root runs no tool with appd\'s environment, and root\'s git reads no user config', () => {
  const saved = { ...process.env };
  process.env.XDG_CONFIG_HOME = '/home/user/.config';
  process.env.GOFLAGS = '-toolexec=/home/user/evil';
  process.env.PYTHONPATH = '/home/user/py';
  process.env.GIT_CONFIG_GLOBAL = '/home/user/.gitconfig';
  try {
    const asRoot = cleanup._execEnv({});
    for (const k of ['XDG_CONFIG_HOME', 'GOFLAGS', 'PYTHONPATH']) assert.equal(asRoot[k], undefined, k);
    assert.equal(asRoot.GIT_CONFIG_GLOBAL, '/dev/null');
    assert.equal(asRoot.GOTOOLCHAIN, 'local');
    assert.equal(asRoot.PYTHONNOUSERSITE, '1');
    assert.notEqual(asRoot.HOME, '/home/user');
    const asUser = cleanup._execEnv({ uid: OTHER, gid: OTHER, home: '/home/user' });
    assert.equal(asUser.HOME, '/home/user');
    assert.equal(asUser.GIT_CONFIG_GLOBAL, undefined, 'as the user, git may read the user\'s own config');
  } finally {
    for (const k of Object.keys(process.env)) if (!(k in saved)) delete process.env[k];
    Object.assign(process.env, saved);
  }
});

test('a home another account owns: its go, npm and pip run as that account; apt stays root with root\'s home', { skip: !isRoot && 'needs root to chown' }, async (t) => {
  const w = world('id-tools'); t.after(w.cleanup);
  for (const d of [path.join(w.home, '.cache', 'go-build'), path.join(w.home, '.npm', '_cacache'), path.join(w.home, '.cache', 'pip')]) mkfile(path.join(d, 'f'), 8192);
  fs.chownSync(w.home, OTHER, FOLDER_GID);
  for (const tool of ['go', 'npm', 'pip', 'apt-get']) w.installed.add(tool);
  const { seen, exec } = recording(w);
  await cleanup.applySafeRules(null, w.ctx({ exec, lookupUser, settings: { caps: { go: 1, npm: 1, pip: 1, apt: 0 } } }));
  const by = (cmd) => seen.filter((s) => s.cmd === cmd);
  for (const cmd of ['go', 'npm', 'pip']) {
    assert.ok(by(cmd).length >= 1, `${cmd} ran`);
    for (const s of by(cmd)) {
      assert.equal(s.opts.uid, OTHER, `${cmd} ${s.args.join(' ')} as the home's owner`);
      assert.equal(s.opts.gid, OTHER_GID, 'the account\'s own group, never the folder\'s');
      assert.equal(s.opts.home, w.home);
    }
  }
  for (const s of by('apt-get')) {
    assert.equal(s.opts.uid, undefined, 'apt-get stays root');
    assert.notEqual(s.opts.home, w.home, 'with root\'s own home');
  }
});

test('git over a repo another account owns runs as that account, never as root', { skip: !isRoot && 'needs root to chown' }, async (t) => {
  const w = world('id-git'); t.after(w.cleanup);
  const repo = path.join(w.tmp, 'theirs');
  fs.mkdirSync(repo, { recursive: true });
  git(repo, 'init', '-q', '-b', 'main');
  mkfile(path.join(repo, 'big.bin'), 80 * 1024, 10, w.now);
  git(repo, 'add', 'big.bin'); git(repo, 'commit', '-qm', 'a');
  age(path.join(repo, 'big.bin'), 10, w.now);
  require('node:child_process').spawnSync('chown', ['-R', `${OTHER}:${FOLDER_GID}`, repo]);
  const { seen, exec } = recording(w);
  await cleanup.scan(w.ctx({ exec, lookupUser }));
  const gits = seen.filter((s) => s.cmd === 'git' && s.args.includes(repo));
  assert.ok(gits.length >= 1, 'git looked at the repo');
  for (const s of gits) {
    assert.equal(s.opts.uid, OTHER, s.args.join(' '));
    assert.equal(s.opts.gid, OTHER_GID, 'never the folder\'s group');
  }
});

test('an owner with no account: git and the home\'s tools do not run at all, and nothing below is deleted on a guess', { skip: !isRoot && 'needs root to chown' }, async (t) => {
  const w = world('id-noacct'); t.after(w.cleanup);
  const repo = path.join(w.tmp, 'ghost');
  fs.mkdirSync(repo, { recursive: true });
  git(repo, 'init', '-q', '-b', 'main');
  const pad = mkfile(path.join(repo, 'old.log.1'), 'x', 60, w.now);
  fs.chownSync(repo, 54321, 54321);
  fs.chownSync(path.join(repo, '.git'), 54321, 54321);
  fs.chownSync(w.home, 54321, 54321);
  w.installed.add('go');
  mkfile(path.join(w.home, '.cache', 'go-build', 'f'), 8192);
  const { seen, exec } = recording(w);
  const auto = await cleanup.applySafeRules(null, w.ctx({ exec, lookupUser, settings: { caps: { go: 1 } } }));
  assert.equal(seen.filter((s) => s.cmd === 'git' && s.args.includes(repo)).length, 0, 'git never ran there');
  assert.equal(seen.filter((s) => s.cmd === 'go').length, 0, 'go never ran');
  assert.ok(auto.errors.some((e) => /go was not run/.test(e)), JSON.stringify(auto.errors));
  assert.ok(cleanup.isProtected(pad, w.ctx({ exec, lookupUser })), 'a tree whose state cannot be checked stays protected');
});

test('a link in ~/.claude/debug to another folder: the folder behind it stays', async (t) => {
  const w = world('id-debug'); t.after(w.cleanup);
  const victim = path.join(w.log, 'audit');
  mkfile(path.join(victim, 'audit.log'), 'keep');
  ageTree(victim, 60, w.now);
  const dbg = path.join(w.home, '.claude', 'debug');
  fs.mkdirSync(dbg, { recursive: true });
  fs.symlinkSync(victim, path.join(dbg, 'a'));
  const t2 = new Date(w.now - 60 * 86400000); fs.lutimesSync(path.join(dbg, 'a'), t2, t2);
  await cleanup.applySafeRules(null, w.ctx());
  assert.equal(fs.readFileSync(path.join(victim, 'audit.log'), 'utf8'), 'keep');
});

test('~/.gradle/daemon as a link to /var/log: no log behind it goes', async (t) => {
  const w = world('id-gradle'); t.after(w.cleanup);
  const logs = path.join(w.log, 'svc');
  mkfile(path.join(logs, 'old.log'), 'keep', 60, w.now);
  fs.mkdirSync(path.join(w.home, '.gradle'), { recursive: true });
  fs.symlinkSync(w.log, path.join(w.home, '.gradle', 'daemon'));
  await cleanup.applySafeRules(null, w.ctx());
  assert.equal(fs.readFileSync(path.join(logs, 'old.log'), 'utf8'), 'keep');
});

test('a /var/log subfolder swapped for a link as the walk reaches it: the old rotated files behind it stay', async (t) => {
  const w = world('id-varlog'); t.after(w.cleanup);
  const backup = mkfile(path.join(w.home, 'backups', 'db.sql.gz'), 'keep', 60, w.now);
  const svc = path.join(w.log, 'svc');
  mkfile(path.join(svc, 'cur.log'), 'current');
  const own = mkfile(path.join(w.log, 'real', 'x.log.1'), 'old', 60, w.now);
  // The walk saw svc as a folder; when it lists it, svc has become a link to the backups.
  const rf = Object.create(w.fs);
  let fired = false;
  rf.readdirSync = (...args) => {
    if (!fired && String(args[0]) === svc) {
      fired = true;
      fs.renameSync(svc, `${svc}.moved`);
      fs.symlinkSync(path.join(w.home, 'backups'), svc);
    }
    return w.fs.readdirSync(...args);
  };
  await cleanup.applySafeRules(null, w.ctx({ fs: rf }));
  assert.ok(fired, 'the swap happened during the walk');
  assert.equal(fs.readFileSync(backup, 'utf8'), 'keep');
  assert.equal(fs.existsSync(own), false, 'an ordinary old rotation still goes');
});

test('~/.claude/projects as a link to /tmp: deleting old transcripts touches nothing behind it', async (t) => {
  const w = world('id-projects'); t.after(w.cleanup);
  const other = path.join(w.tmp, 'otheruser');
  const v1 = mkfile(path.join(other, `${DEAD}.jsonl`), '{"a":1}\n', 60, w.now);
  mkfile(path.join(other, DEAD, 'x'), 'keep', 60, w.now);
  ageTree(other, 60, w.now);
  fs.mkdirSync(path.join(w.home, '.claude'), { recursive: true });
  fs.symlinkSync(w.tmp, path.join(w.home, '.claude', 'projects'));
  await cleanup.transcripts(30, 'delete', w.ctx());
  assert.ok(fs.existsSync(v1));
  assert.ok(fs.existsSync(path.join(other, DEAD, 'x')));
});

test('a gzip bomb is refused on restore, sync and async, and leaves no file', async (t) => {
  const w = world('id-bomb'); t.after(w.cleanup);
  const proj = path.join(w.home, '.claude', 'projects', '-home-user-p');
  fs.mkdirSync(proj, { recursive: true });
  const gz = path.join(proj, `${DEAD}.jsonl.gz`);
  fs.writeFileSync(gz, zlib.gzipSync(Buffer.alloc(4 * 1024 * 1024)));
  const ctx = w.ctx({ settings: { restoreMaxBytes: 1024 * 1024 } });
  const a = cleanup.restoreSync(gz, ctx);
  assert.equal(a.ok, false, JSON.stringify(a));
  const b = await cleanup.restore(gz, ctx);
  assert.equal(b.ok, false, JSON.stringify(b));
  assert.match(b.error, /larger than/);
  assert.deepEqual(fs.readdirSync(proj), [`${DEAD}.jsonl.gz`], 'no partial or temp file left');
});

test("Claude Code's settings as a FIFO or a link: the scan does not hang and reads nothing through it", async (t) => {
  const w = world('id-settings'); t.after(w.cleanup);
  const cd = path.join(w.home, '.claude');
  fs.mkdirSync(cd, { recursive: true });
  const secret = mkfile(path.join(w.root, 'secret.json'), '{"cleanupPeriodDays": 99}');
  fs.symlinkSync(secret, path.join(cd, 'settings.json'));
  let r = await cleanup.scan(w.ctx());
  assert.equal(r.host.claudeCleanupPeriodDays, null, 'a link is not read');
  fs.unlinkSync(path.join(cd, 'settings.json'));
  require('node:child_process').spawnSync('mkfifo', [path.join(cd, 'settings.json')]);
  r = await cleanup.scan(w.ctx());
  assert.equal(r.host.claudeCleanupPeriodDays, null);
});
