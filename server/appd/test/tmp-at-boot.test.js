'use strict';
// A boot that has to empty a /tmp on disk first (#89): server/lib/tmp-at-boot.sh
// turns the system's own rule into one by age, and test/own-tmp.sh keeps the test
// suite from filling the folder.
//
// SAFETY: HUGINN_ETC_ROOT points the script at a made-up root; nothing here reads or
// writes /etc, and no systemd program is run.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { spawn, spawnSync } = require('node:child_process');
const { budget } = require('./load-budget');

const SCRIPT = path.join(__dirname, '..', '..', 'lib', 'tmp-at-boot.sh');
const OWN = path.join(__dirname, 'own-tmp.sh');
const REPO = path.join(__dirname, '..', '..', '..');
const UBUNTU = '#  This file is part of systemd.\n\n# Clear tmp directories separately\nD /tmp 1777 root root 30d\n#q /var/tmp 1777 root root 30d\n';

function made(t, vendor, { mine, tmpfs = false } = {}) {
  const r = fs.mkdtempSync(path.join(os.tmpdir(), 'tmpboot-'));
  t.after(() => fs.rmSync(r, { recursive: true, force: true }));
  for (const d of ['usr/lib/tmpfiles.d', 'tmp', 'bin']) fs.mkdirSync(path.join(r, d), { recursive: true });
  if (vendor !== null) fs.writeFileSync(path.join(r, 'usr/lib/tmpfiles.d/tmp.conf'), vendor);
  const ours = path.join(r, 'etc/tmpfiles.d/tmp.conf');
  if (mine !== undefined) { fs.mkdirSync(path.dirname(ours), { recursive: true }); fs.writeFileSync(ours, mine); }
  fs.writeFileSync(path.join(r, 'bin/stat'), `#!/bin/sh\necho ${tmpfs ? 'tmpfs' : 'ext2/ext3'}\n`, { mode: 0o755 });
  return {
    r, ours, read: () => { try { return fs.readFileSync(ours, 'utf8'); } catch { return null; } },
    run: (verb) => {
      const o = spawnSync('bash', [SCRIPT, verb], { encoding: 'utf8', env: { PATH: `${r}/bin:${process.env.PATH}`, HUGINN_ETC_ROOT: r } });
      assert.equal(o.status, 0, o.stderr);
      return o.stdout + o.stderr;
    },
  };
}

test('/tmp on disk: by age, everything else of the system\'s file as it was; said once, and taken back', (t) => {
  const m = made(t, UBUNTU);
  assert.match(m.run('install'), /no longer emptied at every boot/);
  assert.equal(m.read().split('\n').slice(1).join('\n'), UBUNTU.replace('D /tmp', 'd /tmp'));
  assert.equal(fs.statSync(m.ours).mode & 0o777, 0o644);
  assert.deepEqual(fs.readdirSync(path.dirname(m.ours)), ['tmp.conf']);
  assert.equal(m.run('install'), '', 'a second setup has nothing to say');
  fs.writeFileSync(path.join(m.r, 'usr/lib/tmpfiles.d/tmp.conf'), UBUNTU.replace('30d', '10d'));
  m.run('install');
  assert.match(m.read(), /^d \/tmp 1777 root root 10d$/m, 'an update of the system is followed');
  assert.match(m.run('remove'), /removed/);
  assert.equal(m.read(), null);
  assert.equal(m.run('remove'), '');
});

test('a system that names no age gets thirty days, or nothing would ever go', (t) => {
  for (const line of ['D /tmp 1777 root root -', 'D /tmp 1777 root root', 'D /tmp', '  D\t/tmp/\t1777 root root -']) {
    const m = made(t, `${line}\n`);
    m.run('install');
    assert.equal(m.read().split('\n')[1], 'd /tmp 1777 root root 30d', line);
  }
  const bang = made(t, 'D! /tmp 1777 root root 5d\n');
  bang.run('install');
  assert.equal(bang.read().split('\n')[1], 'd! /tmp 1777 root root 5d');
});

test('nothing to do: a tmpfs, a system that does not empty it, no such file', (t) => {
  for (const [v, o] of [[UBUNTU, { tmpfs: true }], [UBUNTU.replace('D /tmp', 'd /tmp'), {}], ['q /tmp 1777 root root 10d\nD /tmp/x 1777\n#D /tmp\n', {}], ['', {}], [null, {}]]) {
    const m = made(t, v, o);
    assert.equal(m.run('install'), '');
    assert.equal(m.read(), null, String(v));
  }
  const m = made(t, UBUNTU);
  m.run('install');
  fs.writeFileSync(path.join(m.r, 'usr/lib/tmpfiles.d/tmp.conf'), 'q /tmp 1777 root root 10d\n');
  assert.match(m.run('install'), /removed/, 'and ours goes when it is no longer needed');
  assert.equal(m.read(), null);
});

test('a file of the person\'s own is neither written nor removed, nor is ours once it was changed', (t) => {
  for (const mine of ['', 'd /tmp 1777 root root 3d\n', UBUNTU]) {
    const m = made(t, UBUNTU, { mine });
    const said = m.run('install');
    assert.equal(/it is your own; it empties \/tmp at every boot/.test(said), mine === UBUNTU, said);
    m.run('remove');
    assert.equal(m.read(), mine);
  }
  const m = made(t, UBUNTU);
  m.run('install');
  const changed = m.read().replace('30d', '2d');
  fs.writeFileSync(m.ours, changed);
  m.run('install');
  assert.equal(m.read(), changed);
  assert.match(m.run('remove'), /kept .*it was changed/);
  assert.equal(m.read(), changed);
  const l = made(t, UBUNTU, { mine: '' });
  fs.rmSync(l.ours); fs.symlinkSync('/dev/null', l.ours);
  l.run('install'); l.run('remove');
  assert.equal(fs.readlinkSync(l.ours), '/dev/null');
});

test('setup and uninstall call it', () => {
  assert.match(fs.readFileSync(path.join(REPO, 'server/setup.sh'), 'utf8'), /^bash "\$HERE\/lib\/tmp-at-boot\.sh" install$/m);
  assert.match(fs.readFileSync(path.join(REPO, 'server/uninstall.sh'), 'utf8'), /bash "\$HERE\/lib\/tmp-at-boot\.sh" remove$/m);
});

// ---- the test suite's own folder ---------------------------------------------

function parent(t) {
  const p = fs.mkdtempSync(path.join(os.tmpdir(), 'owntmp-'));
  t.after(() => fs.rmSync(p, { recursive: true, force: true }));
  return p;
}
const aged = (d, h) => { const s = new Date(Date.now() - h * 3_600_000); fs.utimesSync(d, s, s); };
const roots = (p) => fs.readdirSync(p).filter((n) => n.startsWith('huginn-test.'));

test('a run has a folder of its own, gone at its end, and its exit code is the command\'s', (t) => {
  const p = parent(t);
  const o = spawnSync('bash', [OWN, process.execPath, '-e', 'const fs=require("fs"),d=require("os").tmpdir();fs.mkdirSync(d+"/a/b",{recursive:true});fs.writeFileSync(d+"/a/b/c","x");console.log(d,(fs.statSync(d).mode&0o777).toString(8),fs.readFileSync(0,"utf8"));process.exit(7)'],
    { encoding: 'utf8', env: { ...process.env, TMPDIR: p }, input: 'typed' });
  assert.equal(o.status, 7, o.stderr);
  assert.match(o.stdout, new RegExp(`^${p}/huginn-test\\.\\w{6} 711 typed`));
  assert.deepEqual(roots(p), []);
});

test('what a killed run left goes a day later, and nothing else does', (t) => {
  const p = parent(t);
  // Each folder holds the script's mark, so that only its name, its age or what it is keeps it; the last one is without.
  const mk = (n, h, mark = true) => {
    const d = path.join(p, n); fs.mkdirSync(path.join(d, 'in'), { recursive: true });
    if (mark) fs.writeFileSync(path.join(d, '.made-by-own-tmp'), '');
    aged(d, h); return n;
  };
  mk('huginn-test.oldone', 25);
  const keep = [mk('huginn-test.newone', 23), mk('huginn-test', 99), mk('huginn-test.other-name', 99), mk('acct-123456', 99),
    mk('huginn-test.nomark', 99, false)];
  fs.symlinkSync(path.join(p, 'acct-123456'), path.join(p, 'huginn-test.linked'));
  spawnSync('bash', [OWN, 'true'], { env: { ...process.env, TMPDIR: p } });
  assert.deepEqual(fs.readdirSync(p).sort(), [...keep, 'huginn-test.linked'].sort());
  assert.ok(fs.existsSync(path.join(p, 'acct-123456', 'in')), 'what a link points to is not touched');
});

test('the folder of a run that was really killed goes a day later, not before', async (t) => {
  const p = parent(t);
  const c = spawn('bash', [OWN, process.execPath, '-e', 'console.log(process.pid);setInterval(()=>{},1000)'], { env: { ...process.env, TMPDIR: p }, stdio: ['ignore', 'pipe', 'inherit'] });
  const pid = await new Promise((r) => c.stdout.once('data', (b) => r(Number(b))));
  const closed = new Promise((r) => c.once('close', r));
  c.kill('SIGKILL'); process.kill(pid, 'SIGKILL');
  await closed;
  const [left] = roots(p);
  const again = () => spawnSync('bash', [OWN, 'true'], { env: { ...process.env, TMPDIR: p } });
  aged(path.join(p, left), 23); again();
  assert.deepEqual(roots(p), [left]);
  aged(path.join(p, left), 25); again();
  assert.deepEqual(roots(p), []);
});

test('stopped in the middle: the command is stopped with it, and the folder goes', async (t) => {
  const p = parent(t);
  const c = spawn('bash', [OWN, process.execPath, '-e', 'console.log(process.pid);setInterval(()=>{},1000)'], { env: { ...process.env, TMPDIR: p }, stdio: ['ignore', 'pipe', 'inherit'] });
  const pid = await new Promise((r) => c.stdout.once('data', (b) => r(Number(b))));
  assert.equal(roots(p).length, 1);
  c.kill('SIGTERM');
  const code = await Promise.race([new Promise((r) => c.once('close', (n, s) => r(n ?? s))), new Promise((r) => { setTimeout(r, budget(10_000), 'still running').unref(); })]);
  assert.equal(code, 143);
  assert.throws(() => process.kill(pid, 0));
  assert.deepEqual(roots(p), []);
});

test('every gate that runs the suite gives it such a folder', () => {
  for (const f of ['server/appd/deploy.sh', 'mobile/scripts/build.sh', 'mobile/scripts/release-desktop.sh']) {
    const runs = fs.readFileSync(path.join(REPO, f), 'utf8').split('\n').filter((l) => !/^\s*#/.test(l) && /node --test( |$)/.test(l));
    assert.equal(runs.length, 2, f);
    for (const l of runs) assert.match(l, /\$\{OWN_TMP:\+bash "\$OWN_TMP"\} node --test /, `${f}: ${l.trim()}`);
  }
});
