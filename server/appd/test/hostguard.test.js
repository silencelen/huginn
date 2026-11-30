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

test('HUGINN_TMUX_MEMORY_MAX: off-words mean no cap; anything else goes to systemd as written', () => {
  for (const off of ['0', 'off', 'OFF', 'none', 'infinity']) assert.strictEqual(G.tmuxMemoryMax(off, 1024 ** 3), null, off);
  assert.strictEqual(G.tmuxMemoryMax('43G', 1024 ** 3), '43G');
  assert.strictEqual(G.tmuxMemoryMax(' 80% ', 1024 ** 3), '80%');
});

const GiB = 1024 ** 3;

test('tmux cap default: total minus a reserve of 15% clamped to [1, 8] GiB, whole MiB, never non-positive', () => {
  const want = { 48: '41779M', 16: '13926M', 8: '6963M', 4: '3072M', 2: '1024M', 1: null, 0: null };
  for (const [g, w] of Object.entries(want)) {
    assert.strictEqual(G.tmuxMemoryMax(undefined, Number(g) * GiB), w, `${g} GiB`);
  }
  assert.strictEqual(G.tmuxMemoryMax('', 48 * GiB), '41779M');
  // 1.6 GiB leaves 0.6 GiB: above the 512 MiB floor.
  assert.strictEqual(G.tmuxMemoryMax(undefined, 1.6 * GiB), '614M');
  for (const bad of [-5, NaN, undefined, null]) {
    const v = G.tmuxMemoryMax(undefined, bad === undefined ? 0 : bad);
    assert.ok(v === null || /^[1-9]\d*M$/.test(v), `total ${bad} gave ${v}`);
  }
  assert.deepStrictEqual(G.tmuxUnitProperties({ totalBytes: 1 * GiB }), ['--property=OOMPolicy=continue']);
  assert.deepStrictEqual(G.tmuxUnitProperties({ totalBytes: 48 * GiB }),
    ['--property=OOMPolicy=continue', '--property=MemoryMax=41779M']);
});

test('tmux cap explicit settings keep their grammar', () => {
  assert.strictEqual(G.tmuxMemoryMax('43G', 48 * GiB), '43G');
  assert.strictEqual(G.tmuxMemoryMax('  80%  ', 48 * GiB), '80%');
  for (const off of ['off', '0', 'infinity', ' None ']) assert.strictEqual(G.tmuxMemoryMax(off, 48 * GiB), null, off);
});

test('ccusage cap default is min(6 GiB, 20% of RAM); the off-words and bad values are told apart', () => {
  assert.deepStrictEqual(G.ccusageMemoryCap(undefined, 48 * GiB), { memoryMax: '6144M' });
  assert.deepStrictEqual(G.ccusageMemoryCap('', 16 * GiB), { memoryMax: '3276M' });
  assert.deepStrictEqual(G.ccusageMemoryCap(undefined, 4 * GiB), { memoryMax: '819M' });
  assert.deepStrictEqual(G.ccusageMemoryCap(undefined, 0.5 * GiB), { none: true });
  assert.deepStrictEqual(G.ccusageMemoryCap(undefined, 0), { none: true });
  for (const off of ['off', '0', 'none', 'Infinity', ' OFF ']) assert.deepStrictEqual(G.ccusageMemoryCap(off, 48 * GiB), { none: true }, off);
  assert.deepStrictEqual(G.ccusageMemoryCap(' 4G ', 48 * GiB), { memoryMax: '4G' });
  assert.deepStrictEqual(G.ccusageMemoryCap('2048M', 48 * GiB), { memoryMax: '2048M' });
  for (const bad of ['4G; rm -rf /', '4G\n-p Evil=1', '4 G', '-1G', '4G --x', '$(id)', 'abc', '1e9', '4GB']) {
    const r = G.ccusageMemoryCap(bad, 48 * GiB);
    assert.ok(r.refused && !r.memoryMax, `${JSON.stringify(bad)} was not refused`);
    assert.match(r.refused, /HUGINN_CCUSAGE_MEMORY_MAX/);
  }
});

test('ccusageInvocation with a scope: systemd-run ... -- then the unchanged flock argv', () => {
  const base = G.ccusageInvocation({ claudeDir: '/c', since: 'S', until: 'U', lockFile: '/l' });
  const sc = G.ccusageInvocation({ claudeDir: '/c', since: 'S', until: 'U', lockFile: '/l', scope: { memoryMax: '6144M' } });
  assert.strictEqual(sc.cmd, 'systemd-run');
  assert.deepStrictEqual(sc.args.slice(0, 10), ['--scope', '--quiet', '--collect', '-p', 'MemoryMax=6144M', '-p', 'MemorySwapMax=0', '-p', 'OOMPolicy=continue', '--']);
  assert.deepStrictEqual(sc.args.slice(10), [base.cmd, ...base.args]);
  assert.deepStrictEqual(sc.env, base.env);
  assert.strictEqual(sc.memoryMax, '6144M');
  // Without a scope: today's argv exactly.
  assert.strictEqual(base.cmd, 'flock');
  assert.deepStrictEqual(base.args, ['-n', '-E', '75', '/l', 'nice', '-n', '19', 'ionice', '-c', '3', 'ccusage', 'daily', '--json', '-s', 'S', '-u', 'U']);
  for (const none of [undefined, null, {}, { none: true }]) {
    assert.strictEqual(G.ccusageInvocation({ claudeDir: '/c', since: 'S', until: 'U', scope: none }).cmd, 'flock');
  }
});

test('a hostile cap never reaches an argv', () => {
  for (const bad of ['6G; reboot', '6G\n', '6 G', '', '$(id)', '--', '6G -p Delegate=yes', 'x'.repeat(40)]) {
    const inv = G.ccusageInvocation({ claudeDir: '/c', since: 'S', until: 'U', lockFile: '/l', scope: { memoryMax: bad } });
    assert.strictEqual(inv.cmd, 'flock', JSON.stringify(bad));
    assert.ok(inv.scopeRefused, JSON.stringify(bad));
    assert.ok(!inv.args.some((a) => /reboot|Delegate|\$\(/.test(a)));
  }
});

test('classifier: an out-of-memory kill, a busy lock and a plain failure are told apart', () => {
  const cap = '6144M';
  const oomMsg = G.classifyCcusageFailure({ code: 137 }, cap);
  assert.strictEqual(oomMsg.kind, 'oom');
  assert.strictEqual(oomMsg.message, 'usage: weekly ccusage correlation skipped: ccusage needed more than 6.0 GiB');
  assert.strictEqual(G.classifyCcusageFailure({ code: null, signal: 'SIGKILL' }, cap).kind, 'oom');
  assert.strictEqual(G.classifyCcusageFailure({ code: 137 }, '512M').message.endsWith('more than 512 MiB'), true);
  assert.strictEqual(G.classifyCcusageFailure({ code: G.CCUSAGE_BUSY_EXIT }, cap).kind, 'busy');
  const plain = G.classifyCcusageFailure({ code: 1 }, cap);
  assert.strictEqual(plain.kind, 'other');
  assert.strictEqual(plain.message, null);
  assert.strictEqual(G.classifyCcusageFailure({ code: null, signal: 'SIGTERM' }, cap).kind, 'other');
  assert.strictEqual(G.classifyCcusageFailure(null, cap).kind, 'ok');
  // No cap: a SIGKILL is still a kill, but is not blamed on a cap that did not exist.
  const nocap = G.classifyCcusageFailure({ code: 137 }, null);
  assert.strictEqual(nocap.kind, 'killed');
  assert.ok(!/more than/.test(nocap.message));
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
