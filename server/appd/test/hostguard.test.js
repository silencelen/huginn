'use strict';
// lib/hostguard: the two limits added after 2026-11-29, when eight orphaned
// ccusage runs from test daemons (reading the REAL ~/.claude) plus gradle filled
// the container, and one OOM kill stopped huginn-tmux.service with every session.
//
// SAFETY: no daemon, no real ccusage. The flock tests put a ccusage STUB first on
// PATH in a scratch dir, and use a scratch lock file, never the host's.

const { test } = require('node:test');
const assert = require('node:assert');
const { execFile, execFileSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const G = require('../lib/hostguard');

const has = (cmd) => { try { execFileSync('sh', ['-c', `command -v ${cmd}`], { stdio: 'ignore' }); return true; } catch { return false; } };
const HOST_TOOLS = has('flock') && has('nice') && has('ionice');

test('ccusage reads the daemon\'s Claude folder, not HOME\'s', () => {
  const inv = G.ccusageInvocation({ claudeDir: '/scratch/claude', since: '20261123', until: '20261129', env: { HOME: '/root', PATH: '/bin' } });
  assert.strictEqual(inv.env.CLAUDE_CONFIG_DIR, '/scratch/claude');
  assert.strictEqual(inv.env.HOME, '/root');
  assert.strictEqual(inv.env.PATH, '/bin');
});

test('ccusage runs under a non-blocking host-wide flock, at the lowest priority', () => {
  const inv = G.ccusageInvocation({ claudeDir: '/c', since: 'S', until: 'U', lockFile: '/l' });
  assert.strictEqual(inv.cmd, 'flock');
  assert.deepStrictEqual(inv.args, ['-n', '-E', String(G.CCUSAGE_BUSY_EXIT), '/l',
    'nice', '-n', '19', 'ionice', '-c', '3', 'ccusage', 'daily', '--json', '-s', 'S', '-u', 'U']);
});

test('the default lock is one path in the temp dir, shared by every daemon', () => {
  assert.strictEqual(G.ccusageLockFile('/tmp'), '/tmp/huginn-ccusage.lock');
  const saved = process.env.TMPDIR;
  process.env.TMPDIR = '/tmp/claude-0/some-session';
  try { assert.strictEqual(G.ccusageLockFile(), '/tmp/huginn-ccusage.lock', 'the same lock whatever TMPDIR says'); }
  finally { if (saved === undefined) delete process.env.TMPDIR; else process.env.TMPDIR = saved; }
});

test('ccusageInvocation refuses to run without a Claude folder', () => {
  assert.throws(() => G.ccusageInvocation({ since: 'S', until: 'U' }), /claudeDir/);
});

test('a second ccusage on the host exits BUSY at once while the first runs, even after the first one\'s parent is gone', { skip: !HOST_TOOLS && 'flock/nice/ionice not installed' }, async () => {
  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'hg-hostguard-'));
  try {
    const bin = path.join(tmp, 'bin');
    fs.mkdirSync(bin);
    // The stub forks a CHILD that holds the work, like the real wrapper does with
    // its native binary, then the wrapper exits: the lock must outlive it. The
    // child's output goes to /dev/null, or execFile would wait for it to finish.
    fs.writeFileSync(path.join(bin, 'ccusage'), `#!/bin/sh
echo "$CLAUDE_CONFIG_DIR" > "${tmp}/seen-dir"
( sleep 3 ) >/dev/null 2>&1 &
echo '{"daily":[],"totals":{}}'
`, { mode: 0o755 });
    const lockFile = path.join(tmp, 'lock');
    const env = { ...process.env, PATH: `${bin}:${process.env.PATH}` };
    const go = () => {
      const inv = G.ccusageInvocation({ claudeDir: path.join(tmp, 'claude'), since: 'S', until: 'U', env, lockFile });
      return new Promise((resolve) => execFile(inv.cmd, inv.args, { env: inv.env, timeout: 20_000 },
        (err, stdout) => resolve({ code: err ? err.code : 0, stdout })));
    };
    const first = await go();
    assert.strictEqual(first.code, 0);
    assert.match(first.stdout, /"daily"/);
    assert.strictEqual(fs.readFileSync(path.join(tmp, 'seen-dir'), 'utf8').trim(), path.join(tmp, 'claude'));
    // The wrapper is gone; its background child still holds the inherited lock.
    const second = await go();
    assert.strictEqual(second.code, G.CCUSAGE_BUSY_EXIT, 'a second run started while the first one\'s child still held the lock');
    // Once the child exits the lock is free again.
    await new Promise((r) => setTimeout(r, 3500));
    const third = await go();
    assert.strictEqual(third.code, 0);
  } finally {
    fs.rmSync(tmp, { recursive: true, force: true });
  }
});

test('the tmux unit survives an OOM kill: OOMPolicy=continue, always', () => {
  assert.strictEqual(G.tmuxUnitProperties({ memoryMax: 'off' })[0], '--property=OOMPolicy=continue');
  assert.deepStrictEqual(G.tmuxUnitProperties({ memoryMax: 'off' }), ['--property=OOMPolicy=continue']);
});

test('the default memory cap is 90% of THIS machine\'s memory, as an absolute MiB value', () => {
  const GiB = 1024 ** 3;
  assert.strictEqual(G.tmuxMemoryMax(undefined, 48 * GiB), `${Math.floor(48 * 1024 * 0.9)}M`);
  assert.strictEqual(G.tmuxMemoryMax('', 48 * GiB), '44236M');
  assert.deepStrictEqual(G.tmuxUnitProperties({ totalBytes: 48 * GiB }),
    ['--property=OOMPolicy=continue', '--property=MemoryMax=44236M']);
});

test('HUGINN_TMUX_MEMORY_MAX: off-words mean no cap; anything else goes to systemd as written', () => {
  for (const off of ['0', 'off', 'OFF', 'none', 'infinity']) assert.strictEqual(G.tmuxMemoryMax(off, 1024 ** 3), null, off);
  assert.strictEqual(G.tmuxMemoryMax('43G', 1024 ** 3), '43G');
  assert.strictEqual(G.tmuxMemoryMax(' 80% ', 1024 ** 3), '80%');
});

// ---- ccusageEnabled: the weekly correlation is ON by default only for the installed daemon.

test('ccusageEnabled: the installed DATA_DIR is on, any other is off', () => {
  const D = '/var/lib/huginn-appd';
  assert.strictEqual(G.ccusageEnabled({ setting: null, dataDir: D, defaultDataDir: D }), true);
  assert.strictEqual(G.ccusageEnabled({ setting: '', dataDir: D, defaultDataDir: D }), true);
  assert.strictEqual(G.ccusageEnabled({ setting: null, dataDir: '/tmp/scratch/data', defaultDataDir: D }), false);
  assert.strictEqual(G.ccusageEnabled({ setting: null, dataDir: '/var/lib/huginn-appd2', defaultDataDir: D }), false);
});

test('ccusageEnabled: 1 turns it on anywhere, 0 off anywhere', () => {
  const D = '/var/lib/huginn-appd';
  assert.strictEqual(G.ccusageEnabled({ setting: '1', dataDir: '/tmp/x', defaultDataDir: D }), true);
  assert.strictEqual(G.ccusageEnabled({ setting: '0', dataDir: D, defaultDataDir: D }), false);
});

test('ccusageEnabled: a trailing slash or a symlink to the default is judged by the resolved path', () => {
  const D = '/var/lib/huginn-appd';
  assert.strictEqual(G.ccusageEnabled({ setting: null, dataDir: D + '/', defaultDataDir: D }), true);
  assert.strictEqual(G.ccusageEnabled({ setting: null, dataDir: '/var/lib/../lib/huginn-appd//', defaultDataDir: D }), true);
  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'hg-ccu-'));
  try {
    const real = path.join(tmp, 'real'); fs.mkdirSync(real);
    const link = path.join(tmp, 'link'); fs.symlinkSync(real, link);
    assert.strictEqual(G.ccusageEnabled({ setting: null, dataDir: link, defaultDataDir: real }), true);
    assert.strictEqual(G.ccusageEnabled({ setting: null, dataDir: link + '/', defaultDataDir: real }), true);
    assert.strictEqual(G.ccusageEnabled({ setting: null, dataDir: path.join(tmp, 'other'), defaultDataDir: real }), false);
  } finally { fs.rmSync(tmp, { recursive: true, force: true }); }
});
